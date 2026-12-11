use std::{
    env, fs,
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Command, ExitCode},
};
use well::{Node, Result, Session};

const USAGE: &str = "usage: well-tree [NAME:STEP | --complete]

Shows the messages of $WELL_SESSION and of the sessions beside it that share
its first message, as a tree, with the replies they settled on. With
NAME:STEP, opens the session as it was just before that message, putting the
message in $WELL_INPUT to send again or rewrite, or as it was right after that
reply: the session that ends there, or else a new one copied from NAME.well up
to there. See well-tui(1).";

fn shown(node: &Node) -> bool {
    node.user || (node.rest && !node.text.trim().is_empty())
}

fn above(nodes: &[Node], mut i: Option<usize>) -> Option<usize> {
    while let Some(at) = i {
        if shown(&nodes[at]) {
            return Some(at);
        }
        i = nodes[at].parent;
    }
    None
}

fn id(node: &Node) -> String {
    let file = node.tips.first().unwrap_or(&node.files[0]);
    format!("{}:{}", file.file_stem().unwrap().to_string_lossy(), node.step)
}

fn label(node: &Node) -> String {
    let text = node.text.lines().find(|line| !line.trim().is_empty() && !line.starts_with("[from "));
    format!("{}{}", if node.user { "▌ " } else { "  " }, text.unwrap_or("").trim())
}

fn rows(nodes: &[Node], session: &Path) -> Vec<(String, String)> {
    let mut children = vec![vec![]; nodes.len() + 1];
    for (i, node) in nodes.iter().enumerate().filter(|(_, node)| shown(node)) {
        children[above(nodes, node.parent).map_or(0, |parent| parent + 1)].push(i);
    }
    let ends = nodes.iter().enumerate().filter(|(_, node)| node.tips.iter().any(|tip| tip == session));
    let here = ends.map(|(i, _)| above(nodes, Some(i))).next().flatten();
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

fn reach(node: &Node) -> Result<PathBuf> {
    match node.tips.first() {
        Some(tip) => Ok(tip.clone()),
        None => Ok(Session::fork(&node.files[0], node.end)?.path),
    }
}

fn open(session: Option<PathBuf>) -> Result<()> {
    let error = Command::new("well-open").args(session).exec();
    Err(format!("well-open: {error}").into())
}

fn run() -> Result<()> {
    let session = PathBuf::from(env::var_os("WELL_SESSION").ok_or("no session yet")?);
    let nodes = well::tree(&session)?;
    let args: Vec<_> = env::args().skip(1).collect();
    match &args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["--complete"] => rows(&nodes, &session).iter().for_each(|(id, desc)| println!("{id}\t{desc}")),
        ["--complete", ..] => {}
        [] => {
            let rows = rows(&nodes, &session);
            let pad = rows.iter().map(|(id, _)| id.chars().count()).max().unwrap_or(0);
            rows.iter().for_each(|(id, desc)| eprintln!("{id:pad$}  {desc}"));
        }
        [id] if !id.starts_with('-') => {
            let node = find(&nodes, &session, id)?;
            if !node.user {
                return open(Some(reach(node)?));
            }
            fs::write(env::var_os("WELL_INPUT").ok_or("no WELL_INPUT to put the message in")?, &node.text)?;
            return open(node.parent.map(|parent| reach(&nodes[parent])).transpose()?);
        }
        _ => return Err(USAGE.into()),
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
