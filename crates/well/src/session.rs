pub use well_view::line::*;

use crate::var;
use serde::Serialize;
use serde_json::{Value, json};
use std::{
    fs::{self, File},
    io::{self, BufRead, BufReader, Read, Seek, SeekFrom},
    os::unix::fs::{FileExt, MetadataExt},
    path::{Path, PathBuf},
};

#[derive(Default, Debug, Serialize)]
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

fn setting<'a>(lines: &'a [Value], key: &str) -> Option<&'a Value> {
    lines.iter().rev().filter(|line| kind(line) == "well.set").find_map(|line| line.get(key))
}

impl Settings {
    pub(crate) fn defaults(&self, lines: &[Value]) -> Option<Value> {
        if lines.iter().any(is_user) {
            return None;
        }
        let mut line = json!(self);
        let fields = line.as_object_mut().unwrap();
        fields.retain(|key, _| setting(lines, key).is_none());
        if fields.is_empty() {
            return None;
        }
        line["type"] = "well.set".into();
        Some(line)
    }
}

pub fn settings(lines: &[Value]) -> crate::Result<Settings> {
    let pick = |key: &str, env: &str| -> crate::Result<Option<String>> {
        Ok(match setting(lines, key) {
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

pub fn load(path: &Path) -> io::Result<Vec<Value>> {
    let lines = Tail::new(path, 0).read()?.into_iter().filter_map(|change| match change {
        Change::Line(_, line) => parse(&line),
        Change::Reset => None,
    });
    Ok(lines.collect())
}

pub fn opening(path: &Path) -> Option<String> {
    let lines = BufReader::new(File::open(path).ok()?).split(b'\n').map_while(Result::ok);
    let mut lines = lines.filter_map(|line| serde_json::from_slice(&line).ok());
    lines.find(is_user).map(|line| text(&line))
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
