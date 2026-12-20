use std::{
    env,
    io::{self, Write},
    path::PathBuf,
};
use well::Summary;

fn main() {
    if env::args().len() > 1 {
        return;
    }
    let current = env::var_os("WELL_SESSION").map(PathBuf::from);
    let others = |found: Vec<Summary>| -> Vec<Summary> {
        found.into_iter().filter(|summary| current.as_ref() != Some(&summary.path)).collect()
    };
    let here = env::current_dir().map(|dir| others(well::sessions_in(&dir))).unwrap_or_default();
    let mut out = io::stdout().lock();
    for summary in if here.is_empty() { others(well::sessions()) } else { here } {
        let last = summary.last.unwrap_or_default().replace(['\t', '\n'], " ");
        let last: String = last.chars().take(100).collect();
        if writeln!(out, "{}\t{last}", summary.path.display()).is_err() {
            return;
        }
    }
}
