use crate::{
    markdown,
    text::{ACCENT, Color, GRAY, Line, clean, colored, plain, wrap},
};
use serde_json::Value;
use std::time::{SystemTime, UNIX_EPOCH};
use unicode_width::UnicodeWidthStr;
use well::{Live, clock, session};

const PREVIEW: usize = 12;
const SPINNER: [char; 10] = ['⠋', '⠙', '⠹', '⠸', '⠼', '⠴', '⠦', '⠧', '⠇', '⠏'];

pub fn spinner() -> char {
    let frame = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() / 80;
    SPINNER[frame as usize % SPINNER.len()]
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Status {
    Waiting,
    Running,
    Passed,
    Failed,
}

impl Status {
    fn color(self) -> Color {
        match self {
            Status::Waiting => GRAY,
            Status::Running => ACCENT,
            Status::Passed => Color::Green,
            Status::Failed => Color::Red,
        }
    }

    fn glyph(self) -> char {
        match self {
            Status::Waiting => '$',
            Status::Running => spinner(),
            Status::Passed => '✓',
            Status::Failed => '✗',
        }
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind {
    User,
    Brought,
    Queued,
    Alias(Status),
    Said(Status),
    Agent,
    Thought,
    Call(Status),
    Output(Status),
    Error,
    Note,
    Clock,
}

pub type Block = (Kind, String);

pub fn live(live: &Live) -> Block {
    let kind = match live.kind {
        well::Kind::Thought => Kind::Thought,
        well::Kind::Agent => Kind::Agent,
        well::Kind::Call => Kind::Call(Status::Waiting),
        well::Kind::Output => Kind::Output(Status::Running),
    };
    (kind, live.text.clone())
}

pub fn call(call: &Value, status: Status) -> Block {
    (Kind::Call(status), session::command(call))
}

pub fn output(output: &Value, status: Status) -> Block {
    (Kind::Output(status), session::output(output))
}

pub fn describe(set: &Value) -> String {
    let keys = ["model", "effort", "context"].into_iter();
    let given = keys.filter_map(|key| match set.get(key)? {
        Value::Null => Some(format!("no {key}")),
        value => Some(format!("{key} {}", value.as_str().map_or_else(|| value.to_string(), Into::into))),
    });
    given.collect::<Vec<_>>().join(", ")
}

fn brought(part: &Value) -> Option<String> {
    let text = part["text"].as_str()?;
    if let Some(path) = text.strip_prefix("Image: ") {
        return Some(path.into());
    }
    let (head, body) = text.split_once('\n').unwrap_or((text, ""));
    Some(format!("{} · {}", head.strip_prefix("File: ")?, count(body.lines().count(), "line")))
}

fn count(n: usize, what: &str) -> String {
    format!("{n} {what}{}", if n == 1 { "" } else { "s" })
}

pub fn blocks(line: &Value) -> Vec<Block> {
    let block = match session::kind(line) {
        _ if session::is_user(line) => {
            let parts = line["content"].as_array().into_iter().flatten().skip(1);
            let brought: Vec<_> = parts.filter_map(brought).collect();
            let brought = (!brought.is_empty()).then(|| (Kind::Brought, brought.join("\n")));
            return [(Kind::User, session::text(line))].into_iter().chain(brought).collect();
        }
        "message" => (Kind::Agent, session::text(line)),
        "reasoning" => (Kind::Thought, session::texts(&line["summary"], "summary_text")),
        "well.end" => {
            let outcome = match line["error"].as_str() {
                Some(error) => Some((Kind::Error, error.into())),
                None if line["stopped"] == true => Some((Kind::Note, "stopped".into())),
                None => None,
            };
            let time = line["time"].as_u64().map(|time| (Kind::Clock, clock::stamp(time)));
            return outcome.into_iter().chain(time).collect();
        }
        _ => return vec![],
    };
    vec![block]
}

fn rows(kind: Kind, text: &str, width: usize, full: bool) -> Vec<Line> {
    let gray = colored(GRAY);
    let mark;
    let (first, rest, bar, style) = match kind {
        Kind::User => ("▌ ", "▌ ", colored(ACCENT), plain()),
        Kind::Brought => ("▌ + ", "▌   ", colored(ACCENT), gray),
        Kind::Queued => ("▌ ", "▌ ", gray, gray),
        Kind::Agent => ("  ", "  ", plain(), plain()),
        Kind::Thought => ("  ", "  ", gray, gray.italic()),
        Kind::Alias(status) => ("▌ ", "▌ ", colored(status.color()), plain()),
        Kind::Said(status) => ("▌ ", "▌ ", colored(status.color()), gray),
        Kind::Call(status) => {
            mark = format!("  {} ", status.glyph());
            (mark.as_str(), "    ", colored(status.color()), plain().bold())
        }
        Kind::Output(Status::Passed) => ("  │ ", "  │ ", gray, gray),
        Kind::Output(status) => ("  │ ", "  │ ", colored(status.color()), gray),
        Kind::Error => ("  ! ", "    ", colored(Color::Red), colored(Color::Red)),
        Kind::Note => ("  · ", "    ", gray, gray),
        Kind::Clock => ("  ", "  ", gray, gray),
    };
    let text = clean(text);
    let text = text.trim_matches('\n').trim_end();
    if text.is_empty() {
        return vec![];
    }
    let room = width.saturating_sub(first.width());
    let mut lines = match kind {
        Kind::Agent | Kind::Thought => markdown::render(text, style, room),
        _ => wrap(&Line::new(text, style), room),
    };
    if matches!(kind, Kind::Output(_)) && !full && lines.len() > PREVIEW {
        let hidden = lines.len() - PREVIEW;
        lines.drain(..hidden);
        let note = format!("… {} earlier · ctrl+o expands", count(hidden, "line"));
        lines.insert(0, Line::new(note, gray.italic()));
    }
    let prefixes = [first].into_iter().chain(std::iter::repeat(rest));
    lines.into_iter().zip(prefixes).map(|(line, prefix)| Line::new(prefix, bar).append(line)).collect()
}

pub fn render(blocks: &[Block], width: usize, full: bool) -> Vec<Line> {
    let mut out = vec![];
    for (kind, text) in blocks {
        let rows = rows(*kind, text, width, full);
        if !rows.is_empty() && !matches!(kind, Kind::Brought | Kind::Said(_) | Kind::Output(_)) {
            out.push(Line::default());
        }
        out.extend(rows);
    }
    out
}
