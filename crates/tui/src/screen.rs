use crossterm::{
    cursor::{MoveToColumn, MoveUp},
    queue,
    style::{ContentStyle, Stylize},
    terminal::{self, BeginSynchronizedUpdate, Clear, ClearType, EndSynchronizedUpdate},
};
use serde_json::Value;
use std::io::{self, Write};
use unicode_width::{UnicodeWidthChar, UnicodeWidthStr};
use well::{clock, session};

const PREVIEW: usize = 12;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind {
    User,
    Brought,
    Queued,
    Agent,
    Thought,
    Call,
    Output,
    Error,
    Note,
    Clock,
}

impl Kind {
    pub fn live(kind: well::Kind) -> Kind {
        match kind {
            well::Kind::Thought => Kind::Thought,
            well::Kind::Agent => Kind::Agent,
            well::Kind::Call => Kind::Call,
            well::Kind::Output => Kind::Output,
        }
    }
}

pub type Block = (Kind, String);

pub fn width() -> usize {
    terminal::size().map_or(80, |(width, _)| width as usize).max(24) - 1
}

pub fn clean(text: &str) -> String {
    text.replace("\r\n", "\n").replace('\t', "    ").chars().filter(|&c| c == '\n' || !c.is_control()).collect()
}

pub fn compact(n: u64) -> String {
    const UNITS: [(char, u64); 4] = [('k', 1_000), ('M', 1_000_000), ('B', 1_000_000_000), ('T', 1_000_000_000_000)];
    let Some(&(suffix, unit)) = UNITS.iter().rev().find(|&&(_, unit)| n >= unit - unit / 20_000) else {
        return n.to_string();
    };
    format!("{:.1}{suffix}", n as f64 / unit as f64)
}

pub fn spread(left: &str, right: &str, width: usize) -> String {
    let right = clip(right, width);
    let left = clip(left, width.saturating_sub(right.width() + 2));
    format!("{left}{}{right}", " ".repeat(width.saturating_sub(left.width() + right.width())))
}

pub fn clip(text: &str, width: usize) -> String {
    let fits = |col: &mut usize, c: char| {
        *col += c.width().unwrap_or(0);
        (*col <= width).then_some(c)
    };
    text.chars().scan(0, fits).collect()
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
    let lines = body.lines().count();
    Some(format!("{} · {lines} line{}", head.strip_prefix("File: ")?, if lines == 1 { "" } else { "s" }))
}

pub fn blocks(line: &Value) -> Vec<Block> {
    let text = |key: &str| line[key].as_str().unwrap_or("").to_owned();
    let block = match session::kind(line) {
        _ if session::is_user(line) => {
            let parts = line["content"].as_array().into_iter().flatten().skip(1);
            let brought: Vec<_> = parts.filter_map(brought).collect();
            let mut blocks = vec![(Kind::User, session::text(line))];
            if !brought.is_empty() {
                blocks.push((Kind::Brought, brought.join("\n")));
            }
            return blocks;
        }
        "message" => (Kind::Agent, session::text(line)),
        "reasoning" => (Kind::Thought, session::texts(&line["summary"], "summary_text")),
        "function_call" => (Kind::Call, session::command(line)),
        "function_call_output" => (Kind::Output, text("output")),
        "well.end" => {
            let outcome = match line["error"].as_str() {
                Some(error) => Some((Kind::Error, error.into())),
                None if line["stopped"] == true => Some((Kind::Note, "stopped".into())),
                None => None,
            };
            let time = line["time"].as_u64().map(|time| (Kind::Clock, clock::stamp(time)));
            return outcome.into_iter().chain(time).collect();
        }
        "well.set" => (Kind::Note, format!("set {}", describe(line))),
        _ => return vec![],
    };
    vec![block]
}

fn wrap(line: &str, width: usize) -> Vec<String> {
    let (mut rows, mut col) = (vec![String::new()], 0);
    for word in line.split_inclusive(' ') {
        if col > 0 && col + word.trim_end().width() > width {
            rows.push(String::new());
            col = 0;
        }
        for c in word.chars() {
            let w = c.width().unwrap_or(0);
            if col + w > width {
                if c == ' ' {
                    continue;
                }
                rows.push(String::new());
                col = 0;
            }
            rows.last_mut().unwrap().push(c);
            col += w;
        }
    }
    rows
}

fn rows(kind: Kind, text: &str, width: usize, live: bool) -> Vec<String> {
    let plain = ContentStyle::new();
    let (first, rest, style) = match kind {
        Kind::User | Kind::Queued => ("▌ ", "▌ ", plain),
        Kind::Brought => ("▌ + ", "▌   ", plain.dim()),
        Kind::Agent => ("  ", "  ", plain),
        Kind::Thought => ("  ", "  ", plain.dim().italic()),
        Kind::Call => ("  $ ", "    ", plain.bold()),
        Kind::Output => ("    ", "    ", plain.dim()),
        Kind::Error => ("  ", "  ", plain.red()),
        Kind::Note => ("  · ", "    ", plain.dim()),
        Kind::Clock => ("  ", "  ", plain.dim()),
    };
    let (bar, style) = match kind {
        Kind::User | Kind::Brought => (plain.cyan(), style),
        Kind::Queued => (plain.dim(), plain.dim()),
        _ => (style, style),
    };
    let text = clean(text);
    let mut lines: Vec<_> =
        text.trim_matches('\n').trim_end().lines().flat_map(|line| wrap(line, width - first.width())).collect();
    if kind == Kind::Output && lines.len() > PREVIEW {
        let hidden = lines.len() - PREVIEW;
        if live {
            lines.drain(..hidden);
            lines.insert(0, format!("… {hidden} earlier lines"));
        } else {
            lines.truncate(PREVIEW);
            lines.push(format!("… {hidden} more lines"));
        }
    }
    let prefixes = [first].into_iter().chain(std::iter::repeat(rest));
    lines.iter().zip(prefixes).map(|(line, prefix)| format!("{}{}", bar.apply(prefix), style.apply(line))).collect()
}

pub fn render(blocks: &[Block], width: usize, live: bool) -> Vec<String> {
    let mut out = vec![];
    for (kind, text) in blocks {
        let rows = rows(*kind, text, width, live);
        if !rows.is_empty() {
            if *kind != Kind::Brought {
                out.push(String::new());
            }
            out.extend(rows);
        }
    }
    out
}

#[derive(Default)]
pub struct Screen {
    live: Vec<String>,
    cursor: Option<(usize, usize)>,
    row: usize,
}

impl Screen {
    pub fn draw(&mut self, fresh: &[String], mut live: Vec<String>, cursor: Option<(usize, usize)>) -> io::Result<()> {
        let height = terminal::size().map_or(24, |(_, height)| height as usize).max(2);
        let skip = live.len().saturating_sub(height - 1);
        live.drain(..skip);
        let cursor = cursor.map(|(row, col)| (row.saturating_sub(skip), col));
        if fresh.is_empty() && live == self.live && cursor == self.cursor {
            return Ok(());
        }
        let mut out = io::stdout().lock();
        queue!(out, BeginSynchronizedUpdate, MoveToColumn(0))?;
        if self.row > 0 {
            queue!(out, MoveUp(self.row as u16))?;
        }
        queue!(out, Clear(ClearType::FromCursorDown))?;
        for row in fresh {
            write!(out, "{row}\r\n")?;
        }
        write!(out, "{}", live.join("\r\n"))?;
        let last = live.len().saturating_sub(1);
        self.row = match cursor {
            Some((row, col)) => {
                let row = row.min(last);
                if last > row {
                    queue!(out, MoveUp((last - row) as u16))?;
                }
                queue!(out, MoveToColumn(col as u16))?;
                row
            }
            None => last,
        };
        queue!(out, EndSynchronizedUpdate)?;
        (self.live, self.cursor) = (live, cursor);
        out.flush()
    }

    pub fn clear(&mut self) -> io::Result<()> {
        self.draw(&[], vec![], None)
    }
}
