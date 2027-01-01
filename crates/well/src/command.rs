use crate::{
    Entry, Result, Session, mention,
    process::{self, Exit},
};
use serde::Serialize;
use std::{
    fs::{OpenOptions, Permissions},
    io::{self, Read},
    mem,
    os::unix::fs::{OpenOptionsExt, PermissionsExt},
    path::{Path, PathBuf},
    process::Command,
    sync::atomic::AtomicBool,
    time::Duration,
};

pub const TIMEOUT: Duration = Duration::from_secs(10);

#[derive(Clone)]
pub struct Effect {
    pub open: Option<String>,
    pub inbox: Vec<Entry>,
    pub input: Option<String>,
    pub clipboard: Option<String>,
    pub quit: bool,
}

#[derive(Serialize)]
pub struct Offer {
    pub text: String,
    pub label: String,
    pub desc: String,
}

#[derive(Serialize)]
pub struct Completion<'a> {
    pub typed: &'a str,
    pub offers: Vec<Offer>,
}

pub fn split(text: &str) -> Option<(&str, &str)> {
    let typed = text.strip_prefix('/')?;
    let (name, rest) = typed.split_at(typed.find(char::is_whitespace).unwrap_or(typed.len()));
    (!name.contains('/')).then_some((name, rest))
}

fn find(name: &str) -> Result<(String, PathBuf)> {
    let mut programs = crate::programs("commands.d");
    if let Some(program) = programs.remove_entry(name) {
        return Ok(program);
    }
    let mut started = programs.into_iter().filter(|(known, _)| known.starts_with(name));
    match (started.next(), started.next()) {
        (Some(program), None) => Ok(program),
        (Some(_), Some(_)) => Err(format!("/{name} is ambiguous").into()),
        (None, _) => Err(format!("no command /{name}").into()),
    }
}

fn words(rest: &str) -> (Vec<String>, &str, bool) {
    let (mut words, mut word, mut start, mut quoted) = (vec![], String::new(), 0, false);
    let mut chars = rest.char_indices().peekable();
    while let Some((i, c)) = chars.next() {
        match c {
            '"' => quoted = !quoted,
            '\\' if quoted && chars.peek().is_some_and(|&(_, next)| matches!(next, '"' | '\\')) => {
                word.push(chars.next().unwrap().1)
            }
            c if c.is_whitespace() && !quoted => {
                if start < i {
                    words.push(mem::take(&mut word));
                }
                start = i + c.len_utf8();
            }
            c => word.push(c),
        }
    }
    words.push(word);
    (words, &rest[start..], quoted)
}

fn program(path: &Path, dir: &Path, session: Option<&Path>, args: &[String]) -> Command {
    let mut command = Command::new(path);
    command.args(args).current_dir(dir).env_remove("WELL_SESSION").env_remove("WELL_CLIENT");
    command.envs(session.map(|session| ("WELL_SESSION", session)));
    command
}

pub fn output(command: Command) -> Result<String> {
    let mut output = String::new();
    stream(command, None, TIMEOUT, &process::STOP, |text| output.push_str(text))?;
    Ok(output)
}

fn stream(
    mut command: Command,
    input: Option<Vec<u8>>,
    timeout: Duration,
    stop: &AtomicBool,
    mut append: impl FnMut(&str),
) -> Result<u64> {
    let (mut pending, mut err) = (vec![], vec![]);
    let mut left = mention::INDEX;
    let exit = process::run(&mut command, input, timeout, stop, |stderr, bytes| {
        if (err.len() + bytes.len()) as u64 > left {
            return Err("too much output".into());
        }
        if stderr {
            err.extend_from_slice(bytes);
        } else {
            left -= bytes.len() as u64;
            pending.extend_from_slice(bytes);
            let text = match str::from_utf8(&pending) {
                Ok(text) => text,
                Err(e) if e.error_len().is_none() => str::from_utf8(&pending[..e.valid_up_to()])?,
                Err(e) => return Err(e.into()),
            };
            append(text);
            pending.drain(..text.len());
        }
        Ok(())
    })?;
    match exit {
        Exit::Code(0) => {
            str::from_utf8(&pending)?;
            Ok(left)
        }
        Exit::Code(code) => match String::from_utf8_lossy(&err).trim() {
            "" => Err(format!("exited {code}").into()),
            said => Err(said.into()),
        },
        Exit::Stopped => Err("stopped".into()),
        Exit::TimedOut => Err("timed out".into()),
    }
}

fn client_file(path: &Path, left: &mut u64) -> Result<Option<String>> {
    let file = OpenOptions::new().read(true).custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK).open(path);
    let file = match file {
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        file => file?,
    };
    if !file.metadata()?.is_file() {
        return Err(format!("{} is not a regular file", path.display()).into());
    }
    let mut text = String::new();
    file.take(*left + 1).read_to_string(&mut text)?;
    *left = left.checked_sub(text.len() as u64).ok_or("too much output")?;
    Ok(Some(text))
}

pub(crate) fn run(
    dir: &Path,
    session: Option<&Path>,
    text: &str,
    stop: &AtomicBool,
    append: impl FnMut(&str),
) -> Result<Effect> {
    let (name, rest) = split(text).ok_or("not a command")?;
    let (mut args, last, quoted) = words(rest);
    if quoted {
        return Err("unclosed quote".into());
    }
    if last.is_empty() {
        args.pop();
    }
    let (_, path) = find(name)?;
    let client = tempfile::Builder::new().permissions(Permissions::from_mode(0o700)).tempdir()?;
    let mut command = program(&path, dir, session, &args);
    command.env("WELL_CLIENT", client.path());
    let mut left = stream(command, Some(rest.trim().into()), Duration::MAX, stop, append)?;
    let mut read = |name: &str| client_file(&client.path().join(name), &mut left);
    let mut open = read("open")?.map(|path| path.trim_end_matches(['\r', '\n']).to_owned());
    let inbox = Entry::parse_lines(&read("inbox")?.unwrap_or_default())?;
    let input = read("input")?;
    let clipboard = read("clipboard")?;
    let quit = read("quit")?.is_some();
    let draft = open.as_ref().map_or(session.is_none(), String::is_empty);
    if draft && inbox.iter().any(|entry| entry.settings().is_none()) {
        return Err("no session yet".into());
    }
    if let Some(path) = open.as_mut().filter(|path| !path.is_empty()) {
        *path = Session::create(&mention::resolve(path, dir))?.path.to_string_lossy().into();
    }
    Ok(Effect { open, inbox, input, clipboard, quit })
}

fn completer(dir: &Path, session: Option<&Path>, name: &str, args: &[String]) -> Result<Option<(String, Command)>> {
    let (name, _) = find(name)?;
    let Some(path) = crate::programs("completions.d").remove(&name) else { return Ok(None) };
    Ok(Some((name, program(&path, dir, session, args))))
}

pub fn candidates(dir: &Path, session: Option<&Path>, prefix: &str) -> Result<String> {
    let (name, rest) = split(prefix).ok_or("not a command")?;
    if rest.is_empty() {
        return Ok(crate::programs("commands.d").into_keys().map(|name| format!("/{name}\n")).collect());
    }
    let (mut args, _, _) = words(rest);
    args.pop();
    match completer(dir, session, name, &args)? {
        Some((_, command)) => output(command),
        None => Ok(String::new()),
    }
}

pub fn complete<'a, L: AsRef<[String]>>(
    dir: &Path,
    session: Option<&Path>,
    text: &'a str,
    ask: impl FnOnce(String, Command) -> Result<L>,
) -> Result<Completion<'a>> {
    let (name, rest) = split(text).ok_or("not a command")?;
    if rest.is_empty() {
        let names = crate::programs("commands.d").into_keys().filter(|known| known.starts_with(name));
        let offers =
            names.map(|known| Offer { text: format!("/{known} "), label: format!("/{known}"), desc: "".into() });
        return Ok(Completion { typed: text, offers: offers.collect() });
    }
    let (mut args, typed, _) = words(rest);
    let query = args.pop().unwrap_or_default();
    let Some((name, command)) = completer(dir, session, name, &args)? else {
        return Ok(Completion { typed, offers: vec![] });
    };
    let lines = ask(format!("{name}\0{}", args.join("\0")), command)?;
    Ok(Completion { typed, offers: rank(&query, lines.as_ref()) })
}

fn rank(query: &str, lines: &[String]) -> Vec<Offer> {
    let rank = |text, desc| match mention::rank(query, text) {
        Some(rank) => Some((false, rank)),
        None => Some((true, mention::rank(query, desc)?)),
    };
    let lines = lines.iter().map(|line| line.split_once('\t').unwrap_or((line, "")));
    let mut ranked: Vec<_> = lines.filter_map(|(text, desc)| Some((rank(text, desc)?, text, desc))).collect();
    ranked.sort_by_key(|(rank, _, _)| *rank);
    let offers = ranked.into_iter().take(100);
    offers
        .map(|(_, text, desc)| Offer {
            text: format!("{} ", mention::quote(text)),
            label: text.into(),
            desc: desc.into(),
        })
        .collect()
}
