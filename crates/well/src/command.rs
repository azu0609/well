use crate::{
    Result, Session, mention,
    process::{self, Exit},
    session::settings,
};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use std::{
    env, mem,
    path::{Path, PathBuf},
    process::Command,
    time::Duration,
};

pub const TIMEOUT: Duration = Duration::from_secs(10);

#[derive(Serialize, Deserialize, Default)]
#[serde(default, deny_unknown_fields)]
pub struct Effect {
    pub open: Option<String>,
    pub set: Option<Map<String, Value>>,
    pub compact: bool,
    pub input: Option<String>,
    pub copy: Option<String>,
    pub note: Option<String>,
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

fn find(name: &str) -> Result<PathBuf> {
    let mut programs = crate::programs("commands.d");
    if let Some(program) = programs.remove(name) {
        return Ok(program);
    }
    let mut started = programs.into_iter().filter(|(known, _)| known.starts_with(name));
    match (started.next(), started.next()) {
        (Some((_, program)), None) => Ok(program),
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

fn helpers(command: &mut Command) -> &mut Command {
    let Some(bin) = env::current_exe().ok().and_then(|exe| Some(exe.parent()?.to_owned())) else { return command };
    let path = env::var_os("PATH").unwrap_or_default();
    let dirs = [bin.join("../libexec/well"), bin].into_iter().chain(env::split_paths(&path));
    if let Ok(path) = env::join_paths(dirs) {
        command.env("PATH", path);
    }
    command
}

fn program(dir: &Path, session: Option<&Path>, name: &str, mode: &str, args: &[String]) -> Result<Command> {
    let mut command = Command::new(find(name)?);
    helpers(&mut command).arg(mode).args(args).current_dir(dir).env_remove("WELL_SESSION");
    command.envs(session.map(|session| ("WELL_SESSION", session)));
    Ok(command)
}

pub fn output(mut command: Command) -> Result<String> {
    let (mut out, mut err) = (vec![], vec![]);
    let exit = process::run(&mut command, None, TIMEOUT, |stderr, bytes| {
        if out.len() + err.len() + bytes.len() > mention::INDEX as usize {
            return Err("too much output".into());
        }
        (if stderr { &mut err } else { &mut out }).extend_from_slice(bytes);
        Ok(())
    })?;
    match exit {
        Exit::Code(0) => Ok(String::from_utf8(out)?),
        Exit::Code(code) => match String::from_utf8_lossy(&err).trim() {
            "" => Err(format!("exited {code}").into()),
            said => Err(said.into()),
        },
        Exit::Stopped => Err("stopped".into()),
        Exit::TimedOut => Err("timed out".into()),
    }
}

pub fn run(dir: &Path, session: Option<&Path>, text: &str) -> Result<Effect> {
    let (name, rest) = split(text).ok_or("not a command")?;
    let (mut args, last, quoted) = words(rest);
    if quoted {
        return Err("unclosed quote".into());
    }
    if last.is_empty() {
        args.pop();
    }
    let mut effect: Effect = serde_json::from_str(&output(program(dir, session, name, "run", &args)?)?)?;
    if let Some(set) = &effect.set {
        let mut line = set.clone();
        line.insert("type".into(), "well.set".into());
        settings(&[Value::Object(line)])?;
    }
    if let Some(path) = effect.open.as_mut().filter(|path| !path.is_empty()) {
        *path = Session::create(&mention::resolve(path, dir))?.path.to_string_lossy().into();
    }
    Ok(effect)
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
    let lines = ask(format!("{name}\0{}", args.join("\0")), program(dir, session, name, "complete", &args)?)?;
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
