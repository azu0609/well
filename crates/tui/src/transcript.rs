use crate::{
    markdown, picture,
    text::{ACCENT, Color, GRAY, Line, clean, colored, plain, wrap},
    view::{Block, Kind, Status},
};
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};
use unicode_width::UnicodeWidthStr;
use well::clock;

const PREVIEW: usize = 12;
const SPINNER: [char; 10] = ['⠋', '⠙', '⠹', '⠸', '⠼', '⠴', '⠦', '⠧', '⠇', '⠏'];

pub fn spinner() -> char {
    let frame = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() / 80;
    SPINNER[frame as usize % SPINNER.len()]
}

fn color(status: Status) -> Color {
    match status {
        Status::Waiting => GRAY,
        Status::Running => ACCENT,
        Status::Passed => Color::Green,
        Status::Failed => Color::Red,
    }
}

fn glyph(status: Status) -> char {
    match status {
        Status::Waiting => '$',
        Status::Running => spinner(),
        Status::Passed => '✓',
        Status::Failed => '✗',
    }
}

fn rows(kind: Kind, text: &str, width: usize, full: bool, dir: Option<&Path>) -> Vec<Line> {
    let gray = colored(GRAY);
    let mark;
    let (first, rest, bar, style) = match kind {
        Kind::Image(w, h) => return picture::render(text, w, h, width.saturating_sub(4)),
        Kind::From(hue) => ("▌ ", "▌ ", colored(Color::Base(hue)), gray),
        Kind::User(hue) => ("▌ ", "▌ ", colored(hue.map_or(ACCENT, Color::Base)), plain()),
        Kind::Brought(hue) => ("▌ + ", "▌   ", colored(hue.map_or(ACCENT, Color::Base)), gray),
        Kind::Queued => ("▌ ", "▌ ", gray, gray),
        Kind::Agent => ("  ", "  ", plain(), plain()),
        Kind::Thought => ("  ", "  ", gray, gray.italic()),
        Kind::Command(status) => ("▌ ", "▌ ", colored(color(status)), plain()),
        Kind::Said(status) => ("▌ ", "▌ ", colored(color(status)), gray),
        Kind::Call(status) => {
            mark = format!("  {} ", glyph(status));
            (mark.as_str(), "    ", colored(color(status)), plain().bold())
        }
        Kind::Output(Status::Passed) => ("  │ ", "  │ ", gray, gray),
        Kind::Output(status) => ("  │ ", "  │ ", colored(color(status)), gray),
        Kind::Error => ("  ! ", "    ", colored(Color::Red), colored(Color::Red)),
        Kind::Note => ("  · ", "    ", gray, gray),
        Kind::Ended(_) => ("  ", "  ", gray, gray),
    };
    let text = match kind {
        Kind::Ended(time) => clock::stamp(time),
        _ => clean(text),
    };
    let text = text.trim_matches('\n').trim_end();
    if text.is_empty() {
        return vec![];
    }
    let room = width.saturating_sub(first.width());
    let mut lines = match kind {
        Kind::Agent | Kind::Thought => markdown::render(text, style, room, dir),
        Kind::Call(_) => {
            let split = text.find(char::is_whitespace).unwrap_or(text.len());
            let call = Line::new(&text[..split], gray.bold()).and(&text[split..], style);
            wrap(&call, room)
        }
        _ => wrap(&Line::new(text, style), room),
    };
    if matches!(kind, Kind::Output(_) | Kind::Said(Status::Running)) && !full && lines.len() > PREVIEW {
        let hidden = lines.len() - PREVIEW;
        lines.drain(..hidden);
        let note = format!("… {hidden} earlier line{} · ctrl+o expands", if hidden == 1 { "" } else { "s" });
        lines.insert(0, Line::new(note, gray.italic()));
    }
    if matches!(kind, Kind::From(_)) {
        lines.push(Line::default());
    }
    let prefixes = [first].into_iter().chain(std::iter::repeat(rest));
    lines.into_iter().zip(prefixes).map(|(line, prefix)| Line::new(prefix, bar).append(line)).collect()
}

pub fn render(blocks: &[Block], width: usize, full: bool, dir: Option<&Path>) -> Vec<Line> {
    let mut out = vec![];
    for (kind, text) in blocks {
        let rows = rows(*kind, text, width, full, dir);
        if !rows.is_empty()
            && !matches!(
                kind,
                Kind::User(Some(_)) | Kind::Brought(_) | Kind::Image(..) | Kind::Said(_) | Kind::Output(_)
            )
        {
            out.push(Line::default());
        }
        out.extend(rows);
    }
    out
}
