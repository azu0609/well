use serde::Serialize;
use serde_json::Value;
use std::{
    env,
    fs::{self, File},
    io::{self, Write},
    path::{Path, PathBuf},
    process,
    sync::atomic::{AtomicUsize, Ordering},
    time::{SystemTime, UNIX_EPOCH},
};

#[derive(Serialize, Clone, PartialEq, Debug)]
#[serde(rename_all = "lowercase")]
pub enum Entry {
    Text(String),
    Set(Value),
}

#[derive(Serialize, Clone, PartialEq, Debug)]
pub struct Queued {
    pub name: String,
    #[serde(flatten)]
    pub entry: Entry,
}

pub struct Inbox {
    pub dir: PathBuf,
}

fn now() -> u128 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos()
}

fn unique() -> String {
    static COUNT: AtomicUsize = AtomicUsize::new(0);
    format!("{}-{}", process::id(), COUNT.fetch_add(1, Ordering::Relaxed))
}

pub fn sign(text: &str) -> String {
    match env::var("WELL_SESSION") {
        Ok(from) if !from.is_empty() => format!("[from {from}]\n{text}"),
        _ => text.into(),
    }
}

fn is_settings(name: &str) -> bool {
    name.ends_with(".json")
}

pub fn settings(text: &str) -> Option<Value> {
    let set = crate::session::parse(text.trim())?;
    (crate::session::kind(&set) == "well.set" && !text.trim().contains('\n')).then_some(set)
}

impl Inbox {
    pub fn of(session: &Path) -> Self {
        Inbox { dir: crate::state("well", session) }
    }

    pub fn create(&self) -> io::Result<()> {
        ["tmp", "new", "cur", "files"].iter().try_for_each(|sub| fs::create_dir_all(self.dir.join(sub)))
    }

    pub fn exists(&self) -> bool {
        self.dir.is_dir()
    }

    pub fn send(&self, entry: &Entry, tag: Option<&str>) -> io::Result<String> {
        let (bytes, suffix) = match entry {
            Entry::Text(text) => (text.as_bytes().to_vec(), ""),
            Entry::Set(set) => (serde_json::to_vec(set)?, ".json"),
        };
        let name = format!("{}.{}{suffix}", now(), tag.map_or_else(unique, Into::into));
        if !self.dir.join("new").is_dir() {
            self.create()?;
        }
        let tmp = self.dir.join("tmp").join(&name);
        fs::write(&tmp, bytes)?;
        fs::rename(&tmp, self.dir.join("new").join(&name))?;
        Ok(name)
    }

    pub fn entries(&self, sub: &str) -> Vec<String> {
        let entries = fs::read_dir(self.dir.join(sub)).into_iter().flatten().flatten();
        let mut names: Vec<_> =
            entries.filter_map(|entry| entry.file_name().into_string().ok()).filter(|n| !n.starts_with('.')).collect();
        names.sort();
        names
    }

    pub fn read(&self, sub: &str, name: &str) -> Option<Entry> {
        let text = String::from_utf8_lossy(&fs::read(self.dir.join(sub).join(name)).ok()?).into_owned();
        Some(match is_settings(name) {
            true => Entry::Set(settings(&text)?),
            false => Entry::Text(text),
        })
    }

    pub fn queued(&self) -> Vec<Queued> {
        // new/ before cur/, both when listing and reading, so an entry being taken is never missed.
        let new = self.entries("new");
        let cur = self.entries("cur");
        let names = cur.iter().chain(new.iter().filter(|name| !cur.contains(name)));
        let entry = |name: &str| self.read("new", name).or_else(|| self.read("cur", name));
        names.filter_map(|name| Some(Queued { entry: entry(name)?, name: name.clone() })).collect()
    }

    pub fn pending(&self) -> bool {
        !self.entries("new").is_empty() || !self.entries("cur").is_empty()
    }

    pub fn recall(&self, name: &str) -> io::Result<Option<Entry>> {
        let held = format!("recalled-{name}");
        match fs::rename(self.dir.join("new").join(name), self.dir.join("tmp").join(&held)) {
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
            result => result?,
        }
        let entry = self.read("tmp", &held);
        fs::remove_file(self.dir.join("tmp").join(held))?;
        Ok(entry)
    }

    pub fn file(&self, name: &str, bytes: &[u8]) -> io::Result<PathBuf> {
        let (path, mut file) = self.new_file("files", name)?;
        file.write_all(bytes).map(|()| path)
    }

    pub fn new_file(&self, sub: &str, name: &str) -> io::Result<(PathBuf, File)> {
        let dir = self.dir.join(sub);
        fs::create_dir_all(&dir)?;
        let (stem, ext) = match name.rsplit_once('.') {
            Some((stem, ext)) if !stem.is_empty() => (stem, format!(".{ext}")),
            _ => (name, String::new()),
        };
        for n in 0.. {
            let path = dir.join(if n == 0 { name.into() } else { format!("{stem}-{n}{ext}") });
            match fs::OpenOptions::new().write(true).create_new(true).open(&path) {
                Ok(file) => return Ok((path, file)),
                Err(e) if e.kind() == io::ErrorKind::AlreadyExists => continue,
                Err(e) => return Err(e),
            }
        }
        unreachable!()
    }
}
