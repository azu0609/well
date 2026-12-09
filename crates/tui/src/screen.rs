use crate::{term, text::Line};
use std::{
    cmp::Ordering,
    io::{self, Write},
};

pub fn width() -> usize {
    term::size().0.max(24) - 1
}

#[derive(Default)]
pub struct Screen {
    live: Vec<Line>,
    cursor: Option<(usize, usize)>,
    row: usize,
}

impl Screen {
    pub fn draw(&mut self, fresh: &[Line], mut live: Vec<Line>, cursor: Option<(usize, usize)>) -> io::Result<()> {
        let height = term::size().1.max(2);
        let skip = live.len().saturating_sub(height - 1);
        live.drain(..skip);
        let cursor = cursor.map(|(row, col)| (row.saturating_sub(skip), col));
        if fresh.is_empty() && live == self.live && cursor == self.cursor {
            return Ok(());
        }
        let kept = match fresh {
            [] => self.live.iter().zip(&live).take_while(|(old, new)| old == new).count(),
            _ => 0,
        };
        let kept = kept.min(live.len().saturating_sub(1));
        let mut out = io::stdout().lock();
        write!(out, "\x1b[?2026h\r")?;
        match kept.cmp(&self.row) {
            Ordering::Less => write!(out, "\x1b[{}A", self.row - kept)?,
            Ordering::Greater => write!(out, "\x1b[{}B", kept - self.row)?,
            Ordering::Equal => {}
        }
        write!(out, "\x1b[J")?;
        for row in fresh {
            write!(out, "{row}\r\n")?;
        }
        for (i, row) in live.iter().enumerate().skip(kept) {
            write!(out, "{}{row}", if i > kept { "\r\n" } else { "" })?;
        }
        let last = live.len().saturating_sub(1);
        self.row = match cursor {
            Some((row, col)) => {
                let row = row.min(last);
                if last > row {
                    write!(out, "\x1b[{}A", last - row)?;
                }
                write!(out, "\x1b[{}G", col + 1)?;
                row
            }
            None => last,
        };
        write!(out, "\x1b[?2026l")?;
        (self.live, self.cursor) = (live, cursor);
        out.flush()
    }

    pub fn clear(&mut self) -> io::Result<()> {
        self.draw(&[], vec![], None)
    }
}
