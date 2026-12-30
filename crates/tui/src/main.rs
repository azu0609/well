mod clipboard;
mod complete;
mod editor;
mod markdown;
mod picture;
mod screen;
mod term;
mod text;
mod transcript;
mod tui;
mod view;

use std::{env, path::Path, process::ExitCode};
use well::Session;

const USAGE: &str = "usage: well-tui [SESSION]

Opens SESSION on the terminal; without one, starts a new session in the
current directory once there is a message for it. See well-tui(1).";

fn main() -> ExitCode {
    let args: Vec<_> = env::args_os().skip(1).collect();
    if args.len() > 1 || args.first().is_some_and(|arg| arg == "-h" || arg == "--help") {
        println!("{USAGE}");
        return ExitCode::SUCCESS;
    }
    let session = args.first().map(|path| Session::create(Path::new(path))).transpose();
    session.map_err(Into::into).and_then(tui::run).unwrap_or_else(|error| {
        eprintln!("well-tui: {error}");
        ExitCode::FAILURE
    })
}
