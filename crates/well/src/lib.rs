mod agent;
mod attach;
pub mod clock;
pub mod command;
mod follow;
mod icon;
mod inbox;
mod invocation;
mod listing;
mod live;
pub mod mention;
mod model;
pub mod process;
mod runner;
pub mod session;
mod tools;

pub use attach::{Brought, Kind, brought, image_file};
pub use follow::{Event, Follow};
pub use icon::{Icon, depict};
pub use inbox::{Entry, Queued};
pub use invocation::{Finished, Invocation};
pub use listing::{Listed, Listing};
pub use live::{Live, Stream};
pub use model::{Model, models};

use inbox::Inbox;
use rustix::process::{Signal, set_parent_process_death_signal, setsid};
use serde::Serialize;
use serde_json::Value;
use session::State;
use std::{
    collections::BTreeMap,
    env,
    fs::{self, File},
    io::{self, Read, Write},
    os::unix::{
        fs::{MetadataExt, PermissionsExt, symlink},
        process::CommandExt,
    },
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
};

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;

pub fn home() -> PathBuf {
    env::var_os("HOME").map(PathBuf::from).unwrap_or_default()
}

pub(crate) fn xdg(name: &str, fallback: &str) -> PathBuf {
    env::var_os(name).filter(|dir| !dir.is_empty()).map(PathBuf::from).unwrap_or_else(|| home().join(fallback))
}

fn dot_well(path: &Path) -> Option<&Path> {
    path.ancestors().find(|dir| dir.file_name().is_some_and(|name| name == ".well"))
}

pub fn dir(session: &Path) -> &Path {
    dot_well(session).unwrap_or(session).parent().unwrap()
}

fn dig(well: &Path) -> io::Result<()> {
    match fs::create_dir(well) {
        Ok(()) => fs::write(well.join(".gitignore"), "*\n"),
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => Ok(()),
        Err(e) => Err(e),
    }
}

pub(crate) fn absent(removed: io::Result<()>) -> io::Result<()> {
    removed.or_else(|e| if e.kind() == io::ErrorKind::NotFound { Ok(()) } else { Err(e) })
}

fn stem(session: &Path) -> String {
    let stem = session.file_stem().unwrap().to_string_lossy();
    stem.rsplit_once('-').filter(|(_, n)| n.parse::<u32>().is_ok()).map_or(&*stem, |(stem, _)| stem).into()
}

pub fn nest(session: &Path) -> PathBuf {
    match dot_well(session) {
        Some(_) => session.with_extension(""),
        None => session.parent().unwrap().join(".well").join(session.file_stem().unwrap()),
    }
}

fn under(root: PathBuf, path: &Path) -> PathBuf {
    root.join(path.strip_prefix("/").unwrap_or(path))
}

pub fn config(name: &str) -> PathBuf {
    xdg("XDG_CONFIG_HOME", ".config").join("well").join(name)
}

pub fn layers(name: &str) -> Vec<PathBuf> {
    let data = env::var("XDG_DATA_DIRS").ok().filter(|dirs| !dirs.is_empty());
    let data = data.unwrap_or_else(|| "/usr/local/share:/usr/share".into());
    [config(name)].into_iter().chain(data.split(':').map(|dir| Path::new(dir).join("well").join(name))).collect()
}

fn programs(layer: &str) -> BTreeMap<String, PathBuf> {
    let mut found = BTreeMap::new();
    for entry in layers(layer).into_iter().flat_map(fs::read_dir).flatten().flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        if !name.starts_with('.') {
            found.entry(name).or_insert(entry.path());
        }
    }
    found.retain(|_, path| {
        fs::metadata(path).is_ok_and(|meta| meta.is_file() && meta.permissions().mode() & 0o111 != 0)
    });
    found
}

pub fn state(tool: &str, session: &Path) -> PathBuf {
    under(xdg("XDG_STATE_HOME", ".local/state").join(tool), session)
}

fn links() -> PathBuf {
    xdg("XDG_STATE_HOME", ".local/state").join("well/sessions")
}

fn key(session: &Path) -> String {
    format!("{:016x}", session::fnv(session.as_os_str().as_encoded_bytes()))
}

pub(crate) fn cache(kind: &str, name: &str) -> io::Result<(PathBuf, File)> {
    let dir = xdg("XDG_CACHE_HOME", ".cache").join("well").join(kind);
    fs::create_dir_all(&dir)?;
    let name = format!("{}-{name}", clock::format(clock::now(), c"%F-%H%M%S"));
    let (stem, ext) = match name.rsplit_once('.') {
        Some((stem, ext)) if !stem.is_empty() => (stem, format!(".{ext}")),
        _ => (name.as_str(), String::new()),
    };
    for n in 0.. {
        let path = dir.join(if n == 0 { name.clone() } else { format!("{stem}-{n}{ext}") });
        match fs::OpenOptions::new().write(true).create_new(true).open(&path) {
            Ok(file) => return Ok((path, file)),
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => continue,
            Err(e) => return Err(e),
        }
    }
    unreachable!()
}

pub fn upload(name: &str, bytes: &[u8]) -> io::Result<PathBuf> {
    let (path, mut file) = cache("files", name)?;
    file.write_all(bytes).map(|()| path)
}

pub fn var(name: &str) -> Result<Option<String>> {
    for name in [format!("WELL_{name}"), format!("OPENAI_{name}")] {
        if let Some(value) = env::var(&name).ok().filter(|value| !value.is_empty()) {
            return Ok(Some(value));
        }
        if let Some(file) = env::var_os(format!("{name}_FILE")) {
            let value = fs::read_to_string(&file).map_err(|e| format!("{name}_FILE={}: {e}", file.display()))?;
            return Ok(Some(value.trim().to_owned()));
        }
    }
    Ok(None)
}

const CLIP: usize = 500;

fn slug(message: &str) -> String {
    let words = message
        .split_whitespace()
        .filter(|word| !word.starts_with('@'))
        .map(|word| word.chars().filter(|c| c.is_alphanumeric() || *c == '-').collect::<String>().to_lowercase());
    let mut slug = String::new();
    for word in words.filter(|word| !word.is_empty()).take(6) {
        if slug.chars().count() + word.chars().count() > 40 {
            break;
        }
        slug += &format!("-{word}");
    }
    slug.trim_matches('-').into()
}

fn clip(text: &str) -> String {
    text.chars().take(CLIP).collect()
}

fn opening(session: &Path) -> Option<String> {
    let opening = session::opening(session)?;
    let slug = slug(&opening);
    let named = session.file_stem()? != &*slug && stem(session) != slug;
    (!named).then(|| clip(&opening))
}

pub struct Session {
    pub path: PathBuf,
    inbox: Inbox,
}

impl Session {
    fn at(path: PathBuf) -> Session {
        Session { inbox: Inbox::of(&path), path }
    }

    pub fn create(session: &Path) -> io::Result<Session> {
        let mut session = session.as_os_str().to_owned();
        if !session.as_encoded_bytes().ends_with(b".well") {
            session.push(".well");
        }
        let session = Path::new(&session);
        let path = match session.canonicalize() {
            Ok(path) => path,
            Err(_) => session
                .parent()
                .filter(|dir| !dir.as_os_str().is_empty())
                .unwrap_or(Path::new("."))
                .canonicalize()?
                .join(
                    session
                        .file_name()
                        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "not a file name"))?,
                ),
        };
        let session = Session::at(path);
        fs::OpenOptions::new().create(true).append(true).open(&session.path)?;
        session.link()?;
        Ok(session)
    }

    pub fn begin(folder: &Path, message: &str) -> io::Result<Session> {
        if let Some(well) = dot_well(folder) {
            dig(well)?;
        }
        fs::create_dir_all(folder)?;
        let stem = Some(slug(message))
            .filter(|slug| !slug.is_empty())
            .unwrap_or_else(|| clock::format(clock::now(), c"%F-%H%M%S"));
        Session::fresh(folder, &stem).map(|(session, _)| session)
    }

    pub fn fork(path: &Path, end: u64) -> io::Result<Session> {
        let source = File::open(path)?;
        if !session::ends_step(&source, end)? {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "end must be where one of the session's steps ends",
            ));
        }
        let (fork, mut file) = Session::fresh(path.parent().unwrap(), &stem(path))?;
        io::copy(&mut source.take(end), &mut file)?;
        Ok(fork)
    }

    fn fresh(folder: &Path, stem: &str) -> io::Result<(Session, File)> {
        for n in 1.. {
            let session =
                Session::at(folder.join(if n == 1 { format!("{stem}.well") } else { format!("{stem}-{n}.well") }));
            match fs::OpenOptions::new().write(true).create_new(true).open(&session.path) {
                Err(e) if e.kind() == io::ErrorKind::AlreadyExists => continue,
                file => {
                    let file = file?;
                    session.link()?;
                    return Ok((session, file));
                }
            }
        }
        unreachable!()
    }

    fn link(&self) -> io::Result<()> {
        fs::create_dir_all(links())?;
        match symlink(&self.path, links().join(key(&self.path))) {
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => Ok(()),
            result => result,
        }
    }

    pub fn existing(path: &Path) -> Option<Session> {
        path.is_file().then(|| Session::at(path.into()))
    }

    pub fn dir(&self) -> &Path {
        dir(&self.path)
    }

    pub fn lines(&self) -> io::Result<Vec<Value>> {
        session::load(&self.path)
    }

    pub fn follow(&self, from: u64) -> io::Result<Follow> {
        Follow::new(&self.path, from)
    }

    pub fn send(&self, entry: &Entry, tag: Option<&str>) -> io::Result<String> {
        self.inbox.send(entry, tag)
    }

    pub fn recall(&self, name: &str) -> io::Result<Option<Entry>> {
        self.inbox.recall(name)
    }

    pub fn runner(&self) -> Option<i32> {
        runner::find(&self.path)
    }

    pub fn stop(&self) -> io::Result<bool> {
        runner::stop(&self.path)
    }

    pub fn delete(self) -> io::Result<Vec<PathBuf>> {
        self.stop()?;
        let nest = nest(&self.path);
        let mut children = vec![];
        gather(&nest, true, &mut children);
        let mut doomed: Vec<_> = children.into_iter().map(|child| Session::at(child.path)).collect();
        for child in &doomed {
            child.stop()?;
        }
        doomed.push(self);
        for session in &doomed {
            session.erase()?;
        }
        absent(fs::remove_dir_all(nest))?;
        Ok(doomed.into_iter().map(|session| session.path).collect())
    }

    fn erase(&self) -> io::Result<()> {
        absent(fs::remove_file(&self.path))?;
        absent(fs::remove_file(links().join(key(&self.path))))?;
        absent(fs::remove_dir_all(&self.inbox.dir))
    }

    pub fn pending(&self) -> bool {
        self.inbox.pending()
    }

    pub fn run(&self) -> Result<bool> {
        agent::run(&self.path)
    }

    fn runner_command(&self) -> io::Result<Command> {
        let sibling = env::current_exe()?.with_file_name("well");
        let mut well = Command::new(if sibling.is_file() { sibling.into_os_string() } else { "well".into() });
        well.arg(&self.path).stdin(Stdio::null()).stdout(Stdio::null());
        Ok(well)
    }

    pub fn start(&self, stderr: Stdio) -> io::Result<Child> {
        let mut well = self.runner_command()?;
        unsafe {
            well.pre_exec(|| Ok(set_parent_process_death_signal(Some(Signal::TERM))?));
        }
        well.stderr(stderr).spawn()
    }

    pub fn wake(&self) -> io::Result<()> {
        let mut well = self.runner_command()?;
        unsafe {
            well.pre_exec(|| Ok(setsid().map(drop)?));
        }
        well.stderr(Stdio::null()).spawn().map(drop)
    }
}

#[derive(Serialize, Clone, PartialEq)]
pub struct Summary {
    pub path: PathBuf,
    pub size: u64,
    pub time: i64,
    pub state: State,
    pub running: bool,
    pub unread: bool,
    pub opening: Option<String>,
    pub last: Option<String>,
    pub icon: Option<Icon>,
}

pub fn sessions() -> Vec<Summary> {
    let links = fs::read_dir(links()).into_iter().flatten().flatten();
    recent(links.filter_map(|link| summary(fs::read_link(link.path()).ok()?, None)).collect())
}

pub fn sessions_in(dir: &Path) -> Vec<Summary> {
    let mut found = vec![];
    gather(dir, false, &mut found);
    gather(&dir.join(".well"), true, &mut found);
    recent(found)
}

fn gather(dir: &Path, deep: bool, found: &mut Vec<Summary>) {
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        if deep && entry.file_type().is_ok_and(|kind| kind.is_dir()) {
            gather(&entry.path(), deep, found);
        }
        found.extend(summary(entry.path(), None));
    }
}

fn recent(mut found: Vec<Summary>) -> Vec<Summary> {
    found.sort_by_key(|summary| std::cmp::Reverse(summary.time));
    found
}

fn summary(path: PathBuf, known: Option<&Summary>) -> Option<Summary> {
    let meta =
        fs::metadata(&path).ok().filter(|meta| meta.is_file() && path.extension().is_some_and(|ext| ext == "well"))?;
    let said = |line: &Value| session::kind(line) == "message";
    let mark = |line: &Value| matches!(session::kind(line), "well.step" | "well.seen");
    let lines = session::ending(&path, |lines| lines.iter().any(said) && lines.iter().any(mark)).unwrap_or_default();
    let stepped = lines.iter().rfind(|line| session::kind(line) == "well.step").and_then(|step| step["time"].as_i64());
    let last = lines.iter().rfind(|line| said(line)).map(|line| clip(&session::text(line)));
    Some(Summary {
        size: meta.len(),
        time: stepped.unwrap_or(meta.mtime()),
        state: session::state(&lines),
        running: runner::find(&path).is_some(),
        unread: session::unread(&lines),
        opening: known.and_then(|known| known.opening.clone()).or_else(|| opening(&path)),
        last,
        icon: icon::of(&path),
        path,
    })
}
