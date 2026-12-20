use serde_json::json;
use std::{
    env,
    path::{Path, PathBuf},
    process::ExitCode,
};
use well::{Node, Result};

const USAGE: &str = "usage: well-tree [--tsv] SESSION [NAME:STEP]";

fn id(node: &Node) -> String {
    let file = node.tips.first().unwrap_or(&node.files[0]);
    format!("{}:{}", file.file_stem().unwrap().to_string_lossy(), node.step)
}

fn label(node: &Node) -> String {
    let text = node.text.lines().find(|line| !line.trim().is_empty());
    format!("{}{}", if node.user { "▌ " } else { "  " }, text.unwrap_or("").trim())
}

fn rows(nodes: &[Node], session: &Path) -> Vec<(String, String)> {
    let mut children = vec![vec![]; nodes.len() + 1];
    for (i, node) in nodes.iter().enumerate() {
        children[node.parent.map_or(0, |parent| parent + 1)].push(i);
    }
    let here = nodes.iter().position(|node| node.tips.iter().any(|tip| tip == session));
    let mut rows = vec![];
    let mut stack: Vec<_> = children[0].iter().rev().map(|&i| (i, String::new(), String::new())).collect();
    while let Some((i, branch, indent)) = stack.pop() {
        let mark = if here == Some(i) { "● " } else { "  " };
        rows.push((id(&nodes[i]), format!("{mark}{branch}{}", label(&nodes[i]))));
        let kids = &children[i + 1];
        for (k, &kid) in kids.iter().enumerate().rev() {
            let (branch, below) = match (kids.len(), k + 1 == kids.len()) {
                (1, _) => ("", ""),
                (_, true) => ("└─ ", "   "),
                (_, false) => ("├─ ", "│  "),
            };
            stack.push((kid, format!("{indent}{branch}"), format!("{indent}{below}")));
        }
    }
    rows
}

fn find<'a>(nodes: &'a [Node], session: &Path, id: &str) -> Result<&'a Node> {
    let (stem, step) =
        id.rsplit_once(':').and_then(|(stem, step)| Some((stem, step.parse::<usize>().ok()?))).ok_or(USAGE)?;
    let file = session.with_file_name(format!("{stem}.well"));
    let node = nodes.iter().find(|node| node.step == step && node.files.contains(&file));
    Ok(node.ok_or_else(|| format!("no step {id} in this tree"))?)
}

fn run() -> Result<()> {
    let mut args = env::args().skip(1).peekable();
    let tsv = args.next_if_eq("--tsv").is_some();
    let session = PathBuf::from(args.next().ok_or(USAGE)?).canonicalize()?;
    let nodes = well::tree(&session)?;
    if let Some(id) = args.next() {
        if tsv || args.next().is_some() {
            return Err(USAGE.into());
        }
        let node = find(&nodes, &session, &id)?;
        let mut step = json!(node);
        step["parent"] = json!(node.parent.map(|i| &nodes[i]));
        println!("{step}");
        return Ok(());
    }
    let rows = rows(&nodes, &session);
    let pad = rows.iter().map(|(id, _)| id.chars().count()).max().unwrap_or(0);
    for (id, desc) in rows {
        if tsv {
            println!("{id}\t{desc}");
        } else {
            println!("{id:pad$}  {desc}");
        }
    }
    Ok(())
}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("well-tree: {error}");
            ExitCode::FAILURE
        }
    }
}
