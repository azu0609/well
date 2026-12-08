use crate::{
    agent::Event,
    model::Live,
    session::{self, Kind},
};
use crossterm::{
    cursor::{MoveToColumn, MoveUp},
    queue,
    style::{ContentStyle, Stylize},
    terminal::{self, BeginSynchronizedUpdate, Clear, ClearType, EndSynchronizedUpdate},
};
use serde_json::Value;
use std::{
    fs,
    io::{self, Write},
    path::PathBuf,
    time::SystemTime,
};
use unicode_width::{UnicodeWidthChar, UnicodeWidthStr};

const PREVIEW: usize = 12;

pub fn width() -> usize {
    terminal::size().map_or(80, |(width, _)| width as usize).max(24) - 1
}

pub fn clean(text: &str) -> String {
    text.replace("\r\n", "\n").replace('\t', "    ").chars().filter(|&c| c == '\n' || !c.is_control()).collect()
}

pub fn clip(text: &str, width: usize) -> String {
    let fits = |col: &mut usize, c: char| {
        *col += c.width().unwrap_or(0);
        (*col <= width).then_some(c)
    };
    text.chars().scan(0, fits).collect()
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
        Kind::User => ("▌ ", "▌ ", plain),
        Kind::Agent => ("  ", "  ", plain),
        Kind::Thought => ("  ", "  ", plain.dim().italic()),
        Kind::Call => ("  $ ", "    ", plain.bold()),
        Kind::Output => ("    ", "    ", plain.dim()),
        Kind::Error => ("  ", "  ", plain.red()),
    };
    let bar = if kind == Kind::User { plain.cyan() } else { style };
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

fn blocks(blocks: &[(Kind, String)], width: usize, live: bool) -> Vec<String> {
    let mut out = vec![];
    for (kind, text) in blocks {
        let rows = rows(*kind, text, width, live);
        if !rows.is_empty() {
            out.push(String::new());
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

pub struct Transcript {
    pub path: PathBuf,
    pub live: Vec<(Kind, String)>,
    shown: usize,
    seen: Option<(u64, SystemTime)>,
    fresh: Vec<(Kind, String)>,
}

impl Transcript {
    pub fn new(path: PathBuf, shown: usize) -> Self {
        Transcript { path, live: vec![], shown, seen: None, fresh: vec![] }
    }

    pub fn note(&mut self, kind: Kind, text: impl ToString) {
        self.fresh.push((kind, text.to_string()));
    }

    pub fn event(&mut self, event: &Event) {
        match event {
            Event::Live(Live::Start(kind)) => self.live.push((*kind, String::new())),
            Event::Live(Live::Text(text)) => self.live.last_mut().into_iter().for_each(|(_, live)| live.push_str(text)),
            Event::Saved => {
                self.live.clear();
                self.seen = None;
            }
            Event::Failed(error) => self.note(Kind::Error, error),
            Event::Busy | Event::Done => {}
        }
    }

    pub fn sync(&mut self) -> Option<Vec<Value>> {
        let seen = fs::metadata(&self.path).ok().and_then(|meta| Some((meta.len(), meta.modified().ok()?)));
        if seen.is_some() && seen == self.seen {
            return None;
        }
        self.seen = seen;
        match session::load(&self.path) {
            Ok(items) => {
                self.fresh.extend(session::blocks(&items[self.shown.min(items.len())..]));
                self.shown = items.len();
                Some(items)
            }
            Err(error) => {
                self.note(Kind::Error, error);
                None
            }
        }
    }

    pub fn draw(
        &mut self,
        screen: &mut Screen,
        width: usize,
        prompt: Vec<String>,
        cursor: Option<(usize, usize)>,
    ) -> io::Result<()> {
        let fresh = blocks(&self.fresh, width, false);
        self.fresh.clear();
        let mut live = blocks(&self.live, width, true);
        let cursor = cursor.map(|(row, col)| (live.len() + row, col));
        live.extend(prompt);
        screen.draw(&fresh, live, cursor)
    }
}
