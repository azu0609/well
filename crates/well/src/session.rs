use crate::var;
use serde::Serialize;
use serde_json::Value;
use std::{
    collections::HashSet,
    fs::{self, File},
    io::{self, Read, Seek, SeekFrom},
    os::unix::fs::{FileExt, MetadataExt},
    path::{Path, PathBuf},
};

#[derive(Serialize, Clone, Copy, PartialEq, Eq, Debug)]
#[serde(rename_all = "lowercase")]
pub enum State {
    Open,
    Idle,
    Stopped,
    Failed,
}

pub fn kind(line: &Value) -> &str {
    line["type"].as_str().unwrap_or("")
}

pub fn is_well(line: &Value) -> bool {
    kind(line).starts_with("well.")
}

pub fn is_user(line: &Value) -> bool {
    line["role"] == "user"
}

pub fn is_agent(line: &Value) -> bool {
    line["role"] == "assistant"
}

pub fn id(line: &Value) -> Option<&str> {
    let key = if kind(line) == "function_call_output" { "call_id" } else { "id" };
    line[key].as_str()
}

pub fn open_calls(lines: &[Value]) -> Vec<&Value> {
    let answered: HashSet<_> =
        lines.iter().filter(|line| kind(line) == "function_call_output").map(|line| &line["call_id"]).collect();
    lines.iter().filter(|line| kind(line) == "function_call" && !answered.contains(&line["call_id"])).collect()
}

pub fn owed(lines: &[Value]) -> bool {
    let last = lines.iter().rfind(|line| !is_well(line));
    !open_calls(lines).is_empty() || last.is_some_and(|line| is_user(line) || kind(line) == "function_call_output")
}

pub fn state(lines: &[Value]) -> State {
    match lines.iter().rfind(|line| kind(line) != "well.set") {
        Some(line) if kind(line) != "well.end" => State::Open,
        Some(end) if end["stopped"] == true => State::Stopped,
        Some(end) if end.get("error").is_some() => State::Failed,
        _ => State::Idle,
    }
}

#[derive(Default, Debug)]
pub struct Settings {
    pub model: Option<String>,
    pub effort: Option<String>,
    pub context: Option<u64>,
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
    Ok(Settings {
        model: pick("model", "MODEL")?,
        effort: pick("effort", "EFFORT")?,
        context: context.map(|n| n.parse().map_err(|_| format!("context is not a number: {n}"))).transpose()?,
    })
}

#[derive(Clone, Copy)]
pub struct Usage {
    pub input: u64,
    pub output: u64,
    pub cached: Option<u64>,
    pub context: u64,
}

pub fn usage(lines: &[Value]) -> Option<Usage> {
    let replies: Vec<_> = lines.iter().filter(|line| kind(line) == "well.usage").collect();
    let count = |key: &str| replies.iter().filter_map(|reply| reply[key].as_u64()).sum();
    Some(Usage {
        input: count("input_tokens"),
        output: count("output_tokens"),
        cached: replies.iter().map(|reply| reply["cached_tokens"].as_u64()).sum(),
        context: replies.last()?["input_tokens"].as_u64().unwrap_or(0),
    })
}

pub fn texts(parts: &Value, kind: &str) -> String {
    let parts = parts.as_array().into_iter().flatten().filter(|part| part["type"] == kind);
    parts.filter_map(|part| part["text"].as_str()).collect::<Vec<_>>().join("\n\n")
}

pub fn text(line: &Value) -> String {
    match &line["content"] {
        Value::String(text) => text.clone(),
        parts if is_user(line) => parts[0]["text"].as_str().unwrap_or("").to_owned(),
        parts => texts(parts, "output_text"),
    }
}

pub fn output(line: &Value) -> String {
    match &line["output"] {
        Value::String(text) => text.clone(),
        parts => texts(parts, "input_text"),
    }
}

pub fn command(call: &Value) -> String {
    let arguments = call["arguments"].as_str().unwrap_or("");
    let parsed: Value = serde_json::from_str(arguments).unwrap_or_default();
    parsed["command"].as_str().unwrap_or(arguments).to_owned()
}

pub fn parse(line: &str) -> Option<Value> {
    serde_json::from_str(line).ok().filter(Value::is_object)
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
