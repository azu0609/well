use serde_json::Value;
use std::{
    env,
    ffi::OsString,
    io::{self, IsTerminal, Read, Write},
    path::Path,
    process::{Child, ExitCode, Stdio},
};
use well::{
    Entry, Event, Result, Session, process,
    session::{self, State},
};

fn usage() -> String {
    let Some(session) = env::var("WELL_SESSION").ok().filter(|session| !session.is_empty()) else {
        return "usage: well [SESSION [MESSAGE...]]

  well SESSION MESSAGE   send MESSAGE, wait for the turn to end, print the reply
  CMD | well SESSION     the same, with standard input as the message
  CMD | well             the same, in a new session under .well/
  well SESSION           run SESSION, unless somebody else is

SESSION is a session file; .well is added to its name if missing.
See well(1) for the command and well(5) for the files."
            .into();
    };
    format!(
        "usage: well [SESSION [MESSAGE...]]

You are the session {session}.
Other sessions are agents like you, each a file; well sends them messages:

  well SESSION MESSAGE   send MESSAGE to SESSION
  CMD | well SESSION     send standard input
  CMD | well             start a new session of your own on the task in
                         standard input; its path is printed

Sending does not wait. A reply, if any, comes later as a message from that
session, so end your turn when there is nothing to do until then. A message
from another session comes with a note naming it; answer it, if it needs an
answer, with well SESSION MESSAGE.

A new session works in your directory under the same AGENTS.md, but knows
nothing of your conversation: tell it everything it needs. @path in a
message brings it that file."
    )
}

fn report(lines: &[Value], from: usize, answers_from: usize) -> ExitCode {
    let step = lines[from.min(lines.len())..].iter().rfind(|line| session::kind(line) == "well.step");
    if let Some(failed) = step.and_then(|step| step["failed"].as_str()) {
        eprintln!("well: {failed}");
        return ExitCode::FAILURE;
    }
    if step.is_some_and(|step| step["stopped"] == true) {
        return ExitCode::from(130);
    }
    if let Some(answer) = lines[answers_from.min(lines.len())..].iter().rfind(|line| session::is_agent(line)) {
        let _ = writeln!(io::stdout(), "{}", session::text(answer).trim());
    }
    ExitCode::SUCCESS
}

fn run(session: &Session) -> Result<ExitCode> {
    let start = session.lines()?.len();
    if !session.run()? {
        return Ok(ExitCode::SUCCESS);
    }
    Ok(report(&session.lines()?, start, start))
}

#[derive(Default)]
struct Seen {
    lines: Vec<Value>,
    queued: Vec<String>,
    runner: Option<i32>,
}

impl Seen {
    fn apply(&mut self, events: Vec<Event>) {
        for event in events {
            match event {
                Event::Reset => self.lines.clear(),
                Event::Line(_, line) => self.lines.push(line),
                Event::Inbox(queued) => self.queued = queued.into_iter().map(|queued| queued.name).collect(),
                Event::Runner(pid) => self.runner = pid,
                Event::Live(_) => {}
            }
        }
    }
}

fn post(session: &Session, text: String, from: String) -> Result<ExitCode> {
    session.send(&Entry::Message { text, from: Some(from) }, None)?;
    session.wake()?;
    eprintln!("sent to {}; a reply, if any, comes as a message", session.path.display());
    Ok(ExitCode::SUCCESS)
}

fn send(session: &Session, text: &str) -> Result<ExitCode> {
    let mut follow = session.follow(0)?;
    process::ring_on_signal(&follow.bell());
    let mut seen = Seen::default();
    seen.apply(follow.poll()?);
    let start = seen.lines.len();
    let name = session.send(&Entry::text(text), None)?;
    let mut runner: Option<Child> = None;
    loop {
        seen.apply(follow.poll()?);
        if let Some(child) = &mut runner
            && let Some(status) = child.try_wait()?
        {
            let mut error = String::new();
            child.stderr.take().map(|mut stderr| stderr.read_to_string(&mut error));
            if !status.success() && seen.queued.contains(&name) {
                return Err(error.trim().trim_start_matches("well: ").into());
            }
            runner = None;
        }
        if process::stopped() {
            if let Some(mut child) = runner {
                process::signal(child.id() as i32);
                child.wait()?;
            }
            return Ok(ExitCode::from(130));
        }
        if !seen.queued.contains(&name) && session::state(&seen.lines) != State::Owed {
            break;
        }
        if seen.runner.is_none() && runner.is_none() {
            runner = Some(session.start(Stdio::piped())?);
        }
        follow.wait(None, &[])?;
    }
    if let Some(mut child) = runner {
        child.wait()?;
    }
    let lines = &seen.lines;
    let own = lines[start..].iter().position(|line| session::is_user(line) && session::text(line) == text);
    Ok(report(lines, start, start + own.unwrap_or(0)))
}

fn well(session: Option<OsString>, words: Vec<String>) -> Result<ExitCode> {
    process::trap();
    let mut piped = String::new();
    if !io::stdin().is_terminal() {
        io::stdin().read_to_string(&mut piped)?;
    }
    let words = words.join(" ");
    let parts: Vec<_> = [piped.trim_end(), words.trim()].into_iter().filter(|part| !part.is_empty()).collect();
    let message = parts.join("\n\n");
    let from = env::var("WELL_SESSION").ok().filter(|from| !from.is_empty());
    let session = match session {
        Some(path) => Session::create(Path::new(&path))?,
        None if message.is_empty() => return Err("nothing to start a session with".into()),
        None => {
            let folder = match &from {
                Some(from) => well::nest(Path::new(from)),
                None => env::current_dir()?.join(".well"),
            };
            let session = Session::begin(&folder, &message)?;
            if from.is_none() {
                eprintln!("{}", session.path.display());
            }
            session
        }
    };
    match (message.is_empty(), from) {
        (true, _) => run(&session),
        (false, None) => send(&session, &message),
        (false, Some(from)) => post(&session, message, from),
    }
}

fn main() -> ExitCode {
    let mut args = env::args_os().skip(1);
    let session = args.next();
    if session.as_ref().is_some_and(|arg| arg == "-h" || arg == "--help") {
        println!("{}", usage());
        return ExitCode::SUCCESS;
    }
    let words = args.map(|arg| arg.to_string_lossy().into_owned()).collect();
    well(session, words).unwrap_or_else(|error| {
        eprintln!("well: {error}");
        ExitCode::FAILURE
    })
}
