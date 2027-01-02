use std::{env, path::Path, process::ExitCode};
use well::{Result, Session};

fn run() -> Result<()> {
    let args: Vec<_> = env::args_os().skip(1).collect();
    let [session, end] = &args[..] else { return Err("usage: well-fork SESSION END".into()) };
    let path = Path::new(session).canonicalize()?;
    let end = end.to_string_lossy().parse()?;
    println!("{}", Session::fork(&path, end)?.path.display());
    Ok(())
}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("well-fork: {error}");
            ExitCode::FAILURE
        }
    }
}
