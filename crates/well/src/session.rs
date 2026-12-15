pub use well_view::line::*;

use crate::var;
use serde_json::Value;
use std::{
    fs::{self, File},
    io::{self, Read, Seek, SeekFrom},
    os::unix::fs::{FileExt, MetadataExt},
    path::{Path, PathBuf},
};

#[derive(Default, Debug)]
pub struct Settings {
    pub model: Option<String>,
    pub effort: Option<String>,
    pub context: Option<u64>,
    pub exts: Option<String>,
}

const EXTENSIONS: &[&str] = &["png", "jpeg", "gif", "webp", "wav", "mp3", "ogg", "m4a", "webm"];

fn normalize_exts(value: &str) -> String {
    let mut exts: Vec<String> = vec![];
    for ext in value.split(',') {
        let ext = ext.trim().trim_start_matches('.').to_ascii_lowercase();
        let ext = match ext.as_str() {
            "jpg" => "jpeg".to_owned(),
            ext if EXTENSIONS.contains(&ext) => ext.to_owned(),
            _ => continue,
        };
        if !exts.contains(&ext) {
            exts.push(ext);
        }
    }
    exts.join(",")
}

pub fn settings(lines: &[Value]) -> crate::Result<Settings> {
    let pick = |key: &str, env: &str| -> crate::Result<Option<String>> {
        let set = lines.iter().rev().filter(|line| kind(line) == "well.set").find_map(|line| line.get(key));
        Ok(match set {
            Some(Value::Null) => None,
            Some(Value::String(value)) => Some(value.clone()),
            Some(value) => Some(value.to_string()),
            None => var(env)?,
        })
    };
    let context = pick("context", "CONTEXT")?;
    let exts = pick("exts", "EXTS")?.map(|value| normalize_exts(&value)).filter(|exts| !exts.is_empty());
    Ok(Settings {
        model: pick("model", "MODEL")?,
        effort: pick("effort", "EFFORT")?,
        context: context.map(|n| n.parse().map_err(|_| format!("context is not a number: {n}"))).transpose()?,
        exts,
    })
}

pub enum Change {
    Reset,
    Line(u64, String),
}

pub struct Tail {
    path: PathBuf,
    seen: Option<(u64, u64, u64)>,
    pub offset: u64,
}

impl Tail {
    pub fn new(path: &Path, offset: u64) -> Self {
        Tail { path: path.into(), seen: None, offset }
    }

    pub fn read(&mut self) -> io::Result<Vec<Change>> {
        let meta = fs::metadata(&self.path)?;
        if self.seen == Some((meta.dev(), meta.ino(), meta.len())) {
            return Ok(vec![]);
        }
        let mut file = File::open(&self.path)?;
        let meta = file.metadata()?;
        let reset = match self.seen {
            Some((dev, ino, _)) => (dev, ino) != (meta.dev(), meta.ino()) || meta.len() < self.offset,
            None => self.offset > 0 && !ends_line(&file, self.offset, meta.len()),
        };
        self.seen = Some((meta.dev(), meta.ino(), meta.len()));
        let mut changes = vec![];
        if reset {
            self.offset = 0;
            changes.push(Change::Reset);
        }
        if meta.len() > self.offset {
            let mut bytes = vec![];
            file.seek(SeekFrom::Start(self.offset))?;
            file.take(meta.len() - self.offset).read_to_end(&mut bytes)?;
            for line in bytes.split_inclusive(|&b| b == b'\n').filter(|line| line.ends_with(b"\n")) {
                self.offset += line.len() as u64;
                changes.push(Change::Line(self.offset, String::from_utf8_lossy(&line[..line.len() - 1]).into()));
            }
        }
        Ok(changes)
    }
}

fn ends_line(file: &File, offset: u64, len: u64) -> bool {
    let mut byte = [0];
    offset <= len && file.read_exact_at(&mut byte, offset - 1).is_ok() && byte == *b"\n"
}

pub struct Reader {
    tail: Tail,
    pub lines: Vec<Value>,
}

impl Reader {
    pub fn new(path: &Path) -> Self {
        Reader { tail: Tail::new(path, 0), lines: vec![] }
    }

    pub fn update(&mut self) -> io::Result<Option<usize>> {
        let mut from = None;
        for change in self.tail.read()? {
            match change {
                Change::Reset => {
                    self.lines.clear();
                    from = Some(0);
                }
                Change::Line(_, line) => {
                    if let Some(line) = parse(&line) {
                        from.get_or_insert(self.lines.len());
                        self.lines.push(line);
                    }
                }
            }
        }
        Ok(from)
    }
}

pub fn load(path: &Path) -> io::Result<Vec<Value>> {
    let mut reader = Reader::new(path);
    reader.update()?;
    Ok(reader.lines)
}

pub fn ending(path: &Path, enough: impl Fn(&[Value]) -> bool) -> io::Result<Vec<Value>> {
    let file = File::open(path)?;
    let len = file.metadata()?.len();
    let mut size = 1 << 16;
    loop {
        let start = len.saturating_sub(size);
        let mut bytes = vec![0; (len - start) as usize];
        file.read_exact_at(&mut bytes, start)?;
        let cut = match start {
            0 => 0,
            _ => bytes.iter().position(|&b| b == b'\n').map_or(bytes.len(), |end| end + 1),
        };
        let lines = bytes[cut..].split_inclusive(|&b| b == b'\n').filter(|line| line.ends_with(b"\n"));
        let lines: Vec<_> =
            lines.filter_map(|line| serde_json::from_slice(line).ok()).filter(Value::is_object).collect();
        if start == 0 || enough(&lines) {
            return Ok(lines);
        }
        size *= 4;
    }
}
