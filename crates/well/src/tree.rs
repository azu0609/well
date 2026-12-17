use crate::session;
use serde::Serialize;
use serde_json::Value;
use std::{
    collections::HashMap,
    fs::{self, File},
    hash::{DefaultHasher, Hash, Hasher},
    io,
    os::unix::fs::FileExt,
    path::{Path, PathBuf},
};

#[derive(Serialize)]
pub struct Node {
    pub parent: Option<usize>,
    pub step: usize,
    pub end: u64,
    pub user: bool,
    pub text: String,
    pub files: Vec<PathBuf>,
    pub tips: Vec<PathBuf>,
}

pub fn tree(session: &Path) -> io::Result<Vec<Node>> {
    let first = fs::read(session)?;
    let Some(&root) = steps(&first).first() else { return Ok(vec![]) };
    let stem = crate::stem(session);
    let mut paths: Vec<_> = fs::read_dir(session.parent().unwrap())?
        .flatten()
        .map(|entry| entry.path())
        .filter(|path| path.extension().is_some_and(|ext| ext == "well") && crate::stem(path) == stem && path.is_file())
        .collect();
    paths.sort_by_key(|path| (path != session, path.clone()));
    let mut nodes: Vec<Node> = vec![];
    let mut known = HashMap::new();
    let mut commands = HashMap::new();
    for path in paths {
        if !begins(&path, &first[..root]) {
            continue;
        }
        let Ok(bytes) = fs::read(&path) else { continue };
        let mut parent = None;
        let mut start = 0;
        for (step, end) in steps(&bytes).into_iter().enumerate() {
            let i = *known.entry((parent, hash(&bytes[start..end]))).or_insert_with(|| {
                nodes.push(node(parent, step + 1, end as u64, &bytes[start..end], &mut commands));
                nodes.len() - 1
            });
            nodes[i].files.push(path.clone());
            (parent, start) = (Some(i), end);
        }
        if let Some(last) = parent {
            nodes[last].tips.push(path);
        }
    }
    Ok(nodes)
}

pub fn ends(session: &Path) -> io::Result<Vec<u64>> {
    Ok(steps(&fs::read(session)?).into_iter().map(|end| end as u64).collect())
}

fn node(parent: Option<usize>, step: usize, end: u64, bytes: &[u8], commands: &mut HashMap<String, String>) -> Node {
    let mut lines: Vec<Value> = String::from_utf8_lossy(bytes).lines().filter_map(session::parse).collect();
    let done = lines.pop().unwrap_or_default();
    let said = lines.iter().rfind(|line| session::is_user(line) || session::is_agent(line)).map(session::text);
    let mut calls = vec![];
    for line in &lines {
        let id = line["call_id"].as_str().unwrap_or_default();
        match session::kind(line) {
            "function_call" => {
                let command = first(&session::command(line)).to_owned();
                calls.push(format!("$ {command}"));
                commands.insert(id.to_owned(), command);
            }
            "function_call_output" => {
                let mark = if done["code"] == 0 { '✓' } else { '✗' };
                calls.push(format!("{mark} {}", commands.get(id).map_or("", String::as_str)));
            }
            _ => {}
        }
    }
    let text = said
        .filter(|said| !said.trim().is_empty())
        .or_else(|| (!calls.is_empty()).then(|| calls.join("  ")))
        .or_else(|| done["failed"].as_str().map(|failed| format!("! {}", first(failed))))
        .or_else(|| (done["stopped"] == true).then(|| "stopped".into()))
        .unwrap_or_default();
    Node { parent, step, end, user: lines.iter().any(session::is_user), text, files: vec![], tips: vec![] }
}

fn first(text: &str) -> &str {
    text.lines().find(|line| !line.trim().is_empty()).unwrap_or_default().trim()
}

fn steps(bytes: &[u8]) -> Vec<usize> {
    let mut ends = vec![];
    let mut start = 0;
    for line in bytes.split_inclusive(|&b| b == b'\n').filter(|line| line.ends_with(b"\n")) {
        start += line.len();
        if serde_json::from_slice(line).ok().is_some_and(|line| session::kind(&line) == "well.step") {
            ends.push(start);
        }
    }
    ends
}

fn begins(path: &Path, prefix: &[u8]) -> bool {
    let mut start = vec![0; prefix.len()];
    File::open(path).and_then(|file| file.read_exact_at(&mut start, 0)).is_ok() && start == prefix
}

fn hash(bytes: &[u8]) -> u64 {
    let mut hasher = DefaultHasher::new();
    bytes.hash(&mut hasher);
    hasher.finish()
}
