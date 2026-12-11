use crate::session::{self, State};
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
    pub rest: bool,
    pub files: Vec<PathBuf>,
    pub tips: Vec<PathBuf>,
}

pub fn tree(session: &Path) -> io::Result<Vec<Node>> {
    let first = fs::read(session)?;
    let Some(&root) = steps(&first).first() else { return Ok(vec![]) };
    let mut paths: Vec<_> = fs::read_dir(session.parent().unwrap())?
        .flatten()
        .map(|entry| entry.path())
        .filter(|path| path.extension().is_some_and(|ext| ext == "well") && path.is_file())
        .collect();
    paths.sort_by_key(|path| (path != session, path.clone()));
    let mut nodes: Vec<Node> = vec![];
    let mut known = HashMap::new();
    for path in paths {
        if !begins(&path, &first[..root]) {
            continue;
        }
        let Ok(bytes) = fs::read(&path) else { continue };
        let mut parent = None;
        let mut start = 0;
        for (step, end) in steps(&bytes).into_iter().enumerate() {
            let i = *known.entry((parent, hash(&bytes[start..end]))).or_insert_with(|| {
                nodes.push(node(parent, step + 1, end as u64, &bytes[start..end]));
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

fn node(parent: Option<usize>, step: usize, end: u64, bytes: &[u8]) -> Node {
    let lines: Vec<Value> = String::from_utf8_lossy(bytes).lines().filter_map(session::parse).collect();
    let (done, items): (Vec<_>, Vec<_>) = lines.iter().partition(|line| session::kind(line) == "well.step");
    let open = items.iter().any(|item| session::kind(item) == "function_call");
    let ended = done.last().and_then(|step| State::ended(step)).is_some();
    Node {
        parent,
        step,
        end,
        user: items.iter().any(|item| session::is_user(item)),
        text: items
            .iter()
            .rfind(|item| session::is_user(item) || session::is_agent(item))
            .map(|item| session::text(item))
            .unwrap_or_default(),
        rest: ended || !(open || items.last().is_some_and(|item| session::owes(item))),
        files: vec![],
        tips: vec![],
    }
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
