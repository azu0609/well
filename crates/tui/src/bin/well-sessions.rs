use std::{
    env,
    io::{self, Write},
};

fn main() {
    if env::args().len() > 1 {
        return;
    }
    let mut out = io::stdout().lock();
    for summary in well::sessions() {
        let last = summary.last.unwrap_or_default().replace(['\t', '\n'], " ");
        let last: String = last.chars().take(100).collect();
        if writeln!(out, "{}\t{last}", summary.path.display()).is_err() {
            return;
        }
    }
}
