use crate::{
    Result, bash,
    model::{self, Live},
    session::{self, Kind, Next},
};
use std::{
    fs,
    path::Path,
    sync::atomic::{AtomicBool, Ordering},
};

pub enum Event {
    Live(Live),
    Saved,
    Failed(String),
    Done { finished: bool },
}

fn instructions(path: &Path) -> String {
    let cwd = path.parent().unwrap();
    let mut instructions = "You are coding agent".to_owned();
    let ancestors: Vec<_> = cwd.ancestors().collect();
    let project: Vec<_> =
        ancestors.iter().rev().filter_map(|dir| fs::read_to_string(dir.join("AGENTS.md")).ok()).collect();
    if !project.is_empty() {
        instructions.push_str("\n\nProject Instructions:\n");
        instructions.push_str(&project.join("\n\n"));
    }
    let session = path.file_name().unwrap().to_string_lossy();
    instructions.push_str(&format!("\n\ncwd:{}\nsession:{session}", cwd.display()));
    instructions
}

fn turn(path: &Path, cancel: &AtomicBool, emit: &impl Fn(Event)) -> Result<()> {
    while !cancel.load(Ordering::Relaxed) {
        let items = session::load(path)?;
        match session::next(&items) {
            Next::Idle => break,
            Next::Call(call) => {
                emit(Event::Live(Live::Start(Kind::Output)));
                let output = match call["name"].as_str() {
                    Some("bash") => {
                        bash::run(call["arguments"].as_str().unwrap_or(""), path.parent().unwrap(), cancel, |text| {
                            emit(Event::Live(Live::Text(text.into())))
                        })
                    }
                    _ => "[unknown tool; only bash exists]".into(),
                };
                session::append(path, &session::output(&call, &output))?;
            }
            Next::Reply => {
                for item in model::reply(&items, &instructions(path), cancel, |live| emit(Event::Live(live)))? {
                    session::append(path, &item)?;
                }
            }
        }
        emit(Event::Saved);
    }
    Ok(())
}

pub fn run(path: &Path, cancel: &AtomicBool, emit: impl Fn(Event)) {
    let result = turn(path, cancel, &emit);
    let cancelled = cancel.load(Ordering::Relaxed);
    if cancelled {
        while let Ok(Next::Call(call)) = session::load(path).map(|items| session::next(&items)) {
            if session::append(path, &session::output(&call, "[cancelled by user]")).is_err() {
                break;
            }
        }
        emit(Event::Saved);
    } else if let Err(e) = &result {
        emit(Event::Failed(e.to_string()));
    }
    emit(Event::Done { finished: result.is_ok() && !cancelled });
}
