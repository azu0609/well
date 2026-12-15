mod agent;
pub mod clock;
mod follow;
mod inbox;
pub mod mention;
mod model;
pub mod process;
mod runner;
pub mod session;
mod tools;
mod tree;
mod watch;

pub use follow::{Event, Follow};
pub use inbox::{Entry, Queued, settings};
pub use tree::{Node, tree};
pub use watch::Bell;

use inbox::Inbox;
use rustix::process::{Signal, set_parent_process_death_signal, setsid};
use serde::Serialize;
use serde_json::Value;
use session::State;
use std::{
    env,
    fs::{self, File},
    io::{self, Read, Write},
    os::unix::{fs::MetadataExt, process::CommandExt},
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

pub fn state(tool: &str, session: &Path) -> PathBuf {
    under(xdg("XDG_STATE_HOME", ".local/state").join(tool), session)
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
        session.inbox.create()?;
        fs::OpenOptions::new().create(true).append(true).open(&session.path)?;
        Ok(session)
    }

    pub fn begin(folder: &Path, message: &str) -> io::Result<Session> {
        if let Some(well) = dot_well(folder)
            && fs::create_dir(well).is_ok()
        {
            fs::write(well.join(".gitignore"), "*\n")?;
        }
        fs::create_dir_all(folder)?;
        let stem = Some(slug(message))
            .filter(|slug| !slug.is_empty())
            .unwrap_or_else(|| clock::format(clock::now(), c"%F-%H%M%S"));
        Session::fresh(folder, &stem).map(|(session, _)| session)
    }

    pub fn fork(path: &Path, end: u64) -> io::Result<Session> {
        let stem = path.file_stem().unwrap().to_string_lossy();
        let stem = stem.rsplit_once('-').filter(|(_, n)| n.parse::<u32>().is_ok()).map_or(&*stem, |(stem, _)| stem);
        let (fork, mut file) = Session::fresh(path.parent().unwrap(), stem)?;
        io::copy(&mut File::open(path)?.take(end), &mut file)?;
        Ok(fork)
    }

    fn fresh(folder: &Path, stem: &str) -> io::Result<(Session, File)> {
        for n in 1.. {
            let session =
                Session::at(folder.join(if n == 1 { format!("{stem}.well") } else { format!("{stem}-{n}.well") }));
            if session.path.exists() {
                continue;
            }
            session.inbox.create()?;
            match fs::OpenOptions::new().append(true).create_new(true).open(&session.path) {
                Err(e) if e.kind() == io::ErrorKind::AlreadyExists => continue,
                result => return result.map(|file| (session, file)),
            }
        }
        unreachable!()
    }

    pub fn existing(path: &Path) -> Option<Session> {
        let session = Session::at(path.into());
        (session.inbox.exists() && path.is_file()).then_some(session)
    }

    pub fn dir(&self) -> &Path {
        dir(&self.path)
    }

    pub fn lines(&self) -> io::Result<Vec<Value>> {
        session::load(&self.path)
    }

    pub fn follow(&self, from: u64) -> io::Result<Follow> {
        Follow::of(&self.path, from)
    }

    pub fn send(&self, entry: &Entry, tag: Option<&str>) -> io::Result<String> {
        self.inbox.send(entry, tag)
    }

    pub fn recall(&self, name: &str) -> io::Result<Option<Entry>> {
        self.inbox.recall(name)
    }

    pub fn upload(&self, name: &str, bytes: &[u8]) -> io::Result<PathBuf> {
        let (path, mut file) = cache("files", name)?;
        file.write_all(bytes).map(|()| path)
    }

    pub fn mentions(&self, query: &str) -> io::Result<Vec<String>> {
        let query = mention::query(query);
        let files = match mention::pathlike(&query) {
            true => vec![],
            false => {
                let listed = mention::files(self.dir()).output()?.stdout;
                String::from_utf8_lossy(&listed).lines().map(Into::into).collect()
            }
        };
        let offers = mention::complete(&query, self.dir(), &files).into_iter().map(|offer| offer.text);
        Ok(offers.filter(|text| !text.contains('\n')).collect())
    }

    pub fn runner(&self) -> Option<i32> {
        runner::find(&self.path)
    }

    pub fn stop(&self) -> io::Result<bool> {
        runner::stop(&self.path)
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

#[derive(Serialize)]
pub struct Summary {
    pub path: PathBuf,
    pub size: u64,
    pub mtime: i64,
    pub state: State,
    pub running: bool,
    pub last: Option<String>,
}

pub fn sessions() -> Vec<Summary> {
    let root = state("well", Path::new("/"));
    let mut found = vec![];
    walk(&root, &root, &mut found);
    recent(found)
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
        found.extend(summary(entry.path()));
    }
}

fn recent(mut found: Vec<Summary>) -> Vec<Summary> {
    found.sort_by_key(|summary| std::cmp::Reverse(summary.mtime));
    found
}

fn walk(dir: &Path, root: &Path, found: &mut Vec<Summary>) {
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        if !entry.file_type().is_ok_and(|kind| kind.is_dir()) {
            continue;
        }
        let inbox = entry.path();
        match summary(Path::new("/").join(inbox.strip_prefix(root).unwrap())) {
            Some(summary) => found.push(summary),
            None => walk(&inbox, root, found),
        }
    }
}

fn summary(path: PathBuf) -> Option<Summary> {
    let meta =
        fs::metadata(&path).ok().filter(|meta| meta.is_file() && path.extension().is_some_and(|ext| ext == "well"))?;
    let said = |line: &Value| session::kind(line) == "message";
    let lines = session::ending(&path, |lines| lines.iter().any(said)).unwrap_or_default();
    let last = lines.iter().rfind(|line| said(line)).map(session::text);
    Some(Summary {
        size: meta.len(),
        mtime: meta.mtime(),
        state: session::state(&lines),
        running: runner::find(&path).is_some(),
        last,
        path,
    })
}
