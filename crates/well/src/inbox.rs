use serde::Serialize;
use serde_json::Value;
use std::{
    fs, io,
    path::{Path, PathBuf},
    process,
    sync::atomic::{AtomicUsize, Ordering},
    time::{SystemTime, UNIX_EPOCH},
};

#[derive(Serialize, Clone, PartialEq, Debug)]
#[serde(untagged)]
pub enum Entry {
    Message {
        text: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        from: Option<String>,
    },
    Line {
        line: Value,
    },
}

impl Entry {
    pub fn text(text: impl Into<String>) -> Entry {
        Entry::Message { text: text.into(), from: None }
    }

    pub fn parse(text: &str) -> Option<Entry> {
        let item = crate::session::parse(text)?;
        if matches!(crate::session::kind(&item), "well.set" | "well.seen" | "well.compact") {
            return (!text.trim().contains('\n')).then_some(Entry::Line { line: item });
        }
        let from = match &item["from"] {
            Value::Null => None,
            from => Some(from.as_str()?.into()),
        };
        Some(Entry::Message { text: item["text"].as_str()?.into(), from })
    }

    pub fn parse_lines(text: &str) -> crate::Result<Vec<Entry>> {
        text.lines()
            .enumerate()
            .map(|(i, text)| {
                let entry = Entry::parse(text).ok_or_else(|| format!("invalid inbox entry on line {}", i + 1))?;
                if let Some(line) = entry.settings() {
                    crate::session::settings(std::slice::from_ref(line))?;
                }
                Ok(entry)
            })
            .collect()
    }

    pub(crate) fn settings(&self) -> Option<&Value> {
        match self {
            Entry::Line { line } if crate::session::kind(line) == "well.set" => Some(line),
            _ => None,
        }
    }

    pub fn into_json(self) -> Value {
        match self {
            Entry::Line { line } => line,
            message => serde_json::json!(message),
        }
    }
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

impl Inbox {
    pub fn of(session: &Path) -> Self {
        Inbox { dir: crate::state("well/inbox", session) }
    }

    pub fn create(&self) -> io::Result<()> {
        ["tmp", "new", "cur"].iter().try_for_each(|sub| fs::create_dir_all(self.dir.join(sub)))
    }

    pub fn send(&self, entry: &Entry, tag: Option<&str>) -> io::Result<String> {
        let (bytes, suffix) = match entry {
            Entry::Message { text, from: None } => (text.as_bytes().to_vec(), ""),
            Entry::Message { .. } => (serde_json::to_vec(entry)?, ".json"),
            Entry::Line { line } => (serde_json::to_vec(line)?, ".json"),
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
        match name.ends_with(".json") {
            true => Entry::parse(&text),
            false => Some(Entry::text(text)),
        }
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
}
