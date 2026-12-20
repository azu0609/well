use std::{
    env,
    fs::OpenOptions,
    io::{self, Write},
    path::Path,
    process::ExitCode,
};
use well::{Entry, Result, Session};

fn run() -> Result<()> {
    let mut args = env::args_os().skip(1);
    let path = args.next();
    if args.next().is_some() {
        return Err("usage: well-send [SESSION]".into());
    }
    let entries = Entry::parse_lines(&io::read_to_string(io::stdin())?)?;
    if entries.is_empty() {
        return Err("expected JSON inbox entries on standard input".into());
    }
    if path.is_none()
        && let Some(client) = env::var_os("WELL_CLIENT")
    {
        let mut file = OpenOptions::new().create(true).append(true).open(Path::new(&client).join("inbox"))?;
        for entry in entries {
            writeln!(file, "{}", entry.into_json())?;
        }
        return Ok(());
    }
    let path = path.or_else(|| env::var_os("WELL_SESSION")).ok_or("no session")?;
    let session = Session::create(Path::new(&path))?;
    for entry in entries {
        session.send(&entry, None)?;
    }
    Ok(session.wake()?)
}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("well-send: {error}");
            ExitCode::FAILURE
        }
    }
}
