mod agent;
mod bash;
mod model;
mod process;
mod screen;
mod session;
mod tui;

use agent::Event;
use screen::{Screen, Transcript};
use session::Kind;
use std::{
    cell::{Cell, RefCell},
    env, fs,
    io::{self, IsTerminal, Read, Write},
    path::{Path, PathBuf},
    process::ExitCode,
    sync::atomic::Ordering,
};

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;

const USAGE: &str = "usage: well [SESSION [MESSAGE...]]

On a terminal with no message, opens SESSION interactively.
Otherwise appends MESSAGE and piped stdin to SESSION, runs the agent,
and prints its answer. SESSION defaults to a new file in the current directory.";

pub fn config(name: &str) -> Option<PathBuf> {
    let config = env::var_os("XDG_CONFIG_HOME")
        .filter(|dir| !dir.is_empty())
        .map(PathBuf::from)
        .or_else(|| Some(PathBuf::from(env::var_os("HOME")?).join(".config")))?;
    Some(config.join("well").join(name))
}

fn stamp() -> PathBuf {
    let mut name = [0u8; 32];
    let length = unsafe {
        let now = libc::time(std::ptr::null_mut());
        let mut local = std::mem::zeroed();
        libc::localtime_r(&now, &mut local);
        libc::strftime(name.as_mut_ptr().cast(), name.len(), c"%F-%H%M%S.well".as_ptr(), &local)
    };
    String::from_utf8_lossy(&name[..length]).into_owned().into()
}

fn touch(path: &Path) -> Result<PathBuf> {
    fs::OpenOptions::new().create(true).append(true).open(path)?;
    Ok(path.canonicalize()?)
}

fn send(path: &Path, message: &str) -> Result<ExitCode> {
    process::trap(&[libc::SIGINT, libc::SIGTERM, libc::SIGHUP], &[]);
    if !message.is_empty() {
        let text = match env::var("WELL_SESSION") {
            Ok(from) => format!("[from {from}]\n{message}"),
            Err(_) => message.into(),
        };
        session::append(path, &session::user(&text))?;
    }
    let start = session::load(path)?.len();
    let tty = io::stdout().is_terminal();
    let view = RefCell::new((Transcript::new(path.into(), start), Screen::default()));
    let (failed, busy) = (RefCell::new(None), Cell::new(false));
    agent::run(path, &process::SIGNALED, |event| {
        match &event {
            Event::Failed(error) => *failed.borrow_mut() = Some(error.clone()),
            Event::Busy => busy.set(true),
            _ => {}
        }
        if tty {
            let (transcript, screen) = &mut *view.borrow_mut();
            transcript.event(&event);
            if let Event::Saved = event {
                transcript.sync();
            }
            let _ = transcript.draw(screen, screen::width(), vec![], None);
        }
    });
    if busy.get() {
        eprintln!("well: {} is running elsewhere; it will see your message", path.display());
    }
    if process::SIGNALED.load(Ordering::Relaxed) {
        return Ok(ExitCode::from(130));
    }
    if let Some(error) = failed.take() {
        if !tty {
            eprintln!("well: {error}");
        }
        return Ok(ExitCode::FAILURE);
    }
    if !tty {
        let items = session::load(path)?;
        let blocks = session::blocks(&items[start.min(items.len())..]);
        if let Some((_, answer)) = blocks.iter().rfind(|(kind, _)| *kind == Kind::Agent) {
            let _ = writeln!(io::stdout(), "{}", answer.trim());
        }
    }
    Ok(ExitCode::SUCCESS)
}

fn run(path: Option<PathBuf>, words: &[String]) -> Result<ExitCode> {
    let (stdin, stdout) = (io::stdin().is_terminal(), io::stdout().is_terminal());
    let named = path.is_some();
    let path = touch(&path.unwrap_or_else(stamp))?;
    if words.is_empty() && stdin && stdout {
        return tui::run(path);
    }
    if !named {
        eprintln!("well: {}", path.display());
    }
    let mut piped = String::new();
    if !stdin {
        io::stdin().read_to_string(&mut piped)?;
    }
    let words = words.join(" ");
    let parts: Vec<_> = [piped.trim(), words.trim()].into_iter().filter(|part| !part.is_empty()).collect();
    send(&path, &parts.join("\n\n"))
}

fn main() -> ExitCode {
    let mut args = env::args_os().skip(1).map(|arg| arg.to_string_lossy().into_owned());
    let path = args.next();
    if matches!(path.as_deref(), Some("-h" | "--help")) {
        println!("{USAGE}");
        return ExitCode::SUCCESS;
    }
    let words: Vec<_> = args.collect();
    run(path.map(PathBuf::from), &words).unwrap_or_else(|error| {
        eprintln!("well: {error}");
        ExitCode::FAILURE
    })
}
