use std::{mem, ops::Range};
use unicode_width::UnicodeWidthChar;

#[derive(Default)]
pub struct Editor {
    pub text: String,
    pub at: usize,
    pub history: Vec<String>,
    recall: Option<usize>,
    draft: String,
}

impl Editor {
    pub fn set(&mut self, text: String) {
        self.at = text.len();
        self.text = text;
    }

    pub fn take(&mut self) -> String {
        self.at = 0;
        self.recall = None;
        mem::take(&mut self.text)
    }

    pub fn insert(&mut self, text: &str) {
        self.text.insert_str(self.at, text);
        self.at += text.len();
    }

    pub fn replace(&mut self, range: Range<usize>, text: &str) {
        self.at = range.start;
        self.text.replace_range(range, "");
        self.insert(text);
    }

    pub fn delete(&mut self, range: Range<usize>) {
        self.replace(range, "");
    }

    pub fn left(&self) -> usize {
        self.text[..self.at].chars().next_back().map_or(0, |c| self.at - c.len_utf8())
    }

    pub fn right(&self) -> usize {
        self.text[self.at..].chars().next().map_or(self.at, |c| self.at + c.len_utf8())
    }

    pub fn home(&self) -> usize {
        self.text[..self.at].rfind('\n').map_or(0, |i| i + 1)
    }

    pub fn end(&self) -> usize {
        self.text[self.at..].find('\n').map_or(self.text.len(), |i| self.at + i)
    }

    pub fn word(&self) -> usize {
        self.text[..self.at].trim_end().rfind([' ', '\n']).map_or(0, |i| i + 1)
    }

    pub fn vertical(&mut self, up: bool) -> bool {
        let (home, end) = (self.home(), self.end());
        let column = self.text[home..self.at].chars().count();
        let line = match up {
            true if home == 0 => return false,
            true => self.text[..home - 1].rfind('\n').map_or(0, |i| i + 1)..home - 1,
            false if end == self.text.len() => return false,
            false => end + 1..self.text[end + 1..].find('\n').map_or(self.text.len(), |i| end + 1 + i),
        };
        self.at = self.text[line.clone()].char_indices().nth(column).map_or(line.end, |(i, _)| line.start + i);
        true
    }

    pub fn recall(&mut self, back: bool) {
        let index = match self.recall {
            None if back => self.history.len().checked_sub(1),
            None => None,
            Some(i) if back => Some(i.saturating_sub(1)),
            Some(i) => Some(i + 1),
        };
        if self.recall.is_none() && index.is_some() {
            self.draft = mem::take(&mut self.text);
        }
        let text = match index.and_then(|i| self.history.get(i)) {
            Some(text) => text.clone(),
            None if self.recall.is_some() => mem::take(&mut self.draft),
            None => return,
        };
        self.set(text);
        self.recall = index.filter(|&i| i < self.history.len());
    }

    pub fn layout(&self, width: usize) -> (Vec<String>, (usize, usize)) {
        let (mut rows, mut col, mut cursor) = (vec![String::new()], 0, None);
        for (i, c) in self.text.char_indices() {
            let w = if c == '\n' { 0 } else { c.width().unwrap_or(0) };
            if col + w > width {
                rows.push(String::new());
                col = 0;
            }
            if i == self.at {
                cursor = Some((rows.len() - 1, col));
            }
            if c == '\n' {
                rows.push(String::new());
                col = 0;
            } else {
                rows.last_mut().unwrap().push(c);
                col += w;
            }
        }
        let cursor = cursor.unwrap_or((rows.len() - 1, col));
        (rows, cursor)
    }
}
