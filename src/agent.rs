use crate::{
    Result, bash,
    model::{self, Live},
    process::{self, Exit},
    session::{self, Kind, Next},
};
use std::{
    fs,
    os::unix::fs::PermissionsExt,
    path::Path,
    process::Command,
    sync::atomic::{AtomicBool, Ordering},
    time::Duration,
};

pub enum Event {
    Live(Live),
    Saved,
    Failed(String),
    Busy,
    Done,
}

fn part(file: &Path, session: &Path, cancel: &AtomicBool) -> Result<String> {
    if fs::metadata(file)?.permissions().mode() & 0o111 == 0 {
        return Ok(fs::read_to_string(file)?);
    }
    let mut command = Command::new(file);
    command.current_dir(session.parent().unwrap()).env("WELL_SESSION", session);
    for name in ["MODEL", "EFFORT"] {
        if let Some(value) = model::var(name)? {
            command.env(format!("WELL_{name}"), value);
        }
    }
    let (mut stdout, mut stderr) = (vec![], vec![]);
    let exit = process::run(&mut command, None, Duration::from_secs(10), cancel, |error, bytes| {
        (if error { &mut stderr } else { &mut stdout }).extend_from_slice(bytes);
        Ok(())
    })?;
    match exit {
        Exit::Code(0) => Ok(String::from_utf8(stdout)?),
        _ => Err(format!("{} failed: {}", file.display(), String::from_utf8_lossy(&stderr).trim()).into()),
    }
}

fn instructions(path: &Path, cancel: &AtomicBool) -> Result<String> {
    let cwd = path.parent().unwrap();
    let mut parts = vec!["You are coding agent".to_owned()];
    if let Some(entries) = crate::config("agents.d").and_then(|dir| fs::read_dir(dir).ok()) {
        let mut files: Vec<_> = entries
            .filter_map(|entry| entry.ok())
            .filter(|entry| !entry.file_name().to_string_lossy().starts_with('.'))
            .map(|entry| entry.path())
            .collect();
        files.sort();
        for file in files {
            parts.push(part(&file, path, cancel)?);
        }
    }
    let mut project: Vec<_> =
        cwd.ancestors().filter_map(|dir| fs::read_to_string(dir.join("AGENTS.md")).ok()).collect();
    project.reverse();
    if !project.is_empty() {
        parts.push(format!("Project Instructions:\n{}", project.join("\n\n")));
    }
    let session = path.file_name().unwrap().to_string_lossy();
    parts.push(format!("cwd:{}\nsession:{session}", cwd.display()));
    let parts: Vec<_> = parts.iter().map(|part| part.trim()).filter(|part| !part.is_empty()).collect();
    Ok(parts.join("\n\n"))
}

fn settle(path: &Path, output: &str) -> Result<()> {
    for call in session::pending(&session::load(path)?) {
        session::append(path, &session::output(&call, output))?;
    }
    Ok(())
}

fn turn(path: &Path, cancel: &AtomicBool, emit: &impl Fn(Event)) -> Result<()> {
    settle(path, "[interrupted]")?;
    let instructions = instructions(path, cancel)?;
    while !cancel.load(Ordering::Relaxed) {
        let items = session::load(path)?;
        match session::next(&items) {
            Next::Idle => break,
            Next::Call(call) => {
                emit(Event::Live(Live::Start(Kind::Output)));
                let output = match call["name"].as_str() {
                    Some("bash") => bash::run(call["arguments"].as_str().unwrap_or(""), path, cancel, |text| {
                        emit(Event::Live(Live::Text(text.into())))
                    }),
                    _ => "[unknown tool; only bash exists]".into(),
                };
                session::append(path, &session::output(&call, &output))?;
            }
            Next::Reply => {
                for item in model::reply(&items, &instructions, cancel, |live| emit(Event::Live(live)))? {
                    session::append(path, &item)?;
                }
            }
        }
        emit(Event::Saved);
    }
    Ok(())
}

fn idle(path: &Path) -> bool {
    session::load(path).is_ok_and(|items| matches!(session::next(&items), Next::Idle))
}

pub fn run(path: &Path, cancel: &AtomicBool, emit: impl Fn(Event)) {
    let result = loop {
        let lock = match session::lock(path) {
            Ok(Some(lock)) => lock,
            Ok(None) => return emit(Event::Busy),
            Err(e) => break Err(e),
        };
        let result = turn(path, cancel, &emit);
        if cancel.load(Ordering::Relaxed) {
            let _ = settle(path, "[cancelled by user]");
            emit(Event::Saved);
            break Ok(());
        }
        drop(lock);
        if result.is_err() || idle(path) {
            break result;
        }
    };
    if let Err(e) = result {
        emit(Event::Failed(e.to_string()));
    }
    emit(Event::Done);
}
