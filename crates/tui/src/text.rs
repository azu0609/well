use std::fmt;
use unicode_width::{UnicodeWidthChar, UnicodeWidthStr};

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Color {
    Gray,
    Red,
    Green,
    Yellow,
    Cyan,
    Base(u8),
}

impl Color {
    fn code(self) -> u8 {
        match self {
            Color::Gray => 90,
            Color::Red => 91,
            Color::Green => 92,
            Color::Yellow => 93,
            Color::Cyan => 96,
            Color::Base(n) if n < 8 => 30 + n,
            Color::Base(n) => 82 + n,
        }
    }
}

pub const GRAY: Color = Color::Gray;
pub const ACCENT: Color = Color::Cyan;

#[derive(Clone, Copy, Default, PartialEq, Debug)]
pub struct Style {
    color: Option<Color>,
    bold: bool,
    italic: bool,
    underlined: bool,
}

impl Style {
    pub fn with(self, color: Color) -> Style {
        Style { color: Some(color), ..self }
    }

    pub fn bold(self) -> Style {
        Style { bold: true, ..self }
    }

    pub fn italic(self) -> Style {
        Style { italic: true, ..self }
    }

    pub fn underlined(self) -> Style {
        Style { underlined: true, ..self }
    }

    fn sgr(self) -> String {
        let flags = [(self.bold, 1), (self.italic, 3), (self.underlined, 4)];
        let codes = flags.into_iter().filter_map(|(on, code)| on.then_some(code)).chain(self.color.map(Color::code));
        codes.map(|code| code.to_string()).collect::<Vec<_>>().join(";")
    }
}

pub fn plain() -> Style {
    Style::default()
}

pub fn colored(color: Color) -> Style {
    plain().with(color)
}

pub fn clean(text: &str) -> String {
    let mut out = String::new();
    let mut chars = text.chars();
    while let Some(c) = chars.next() {
        match c {
            '\x1b' => match chars.next() {
                Some('[') => _ = chars.by_ref().find(|c| ('@'..='~').contains(c)),
                Some(']' | 'P' | '_' | '^') => {
                    let mut escaped = false;
                    for c in chars.by_ref() {
                        if c == '\x07' || (escaped && c == '\\') {
                            break;
                        }
                        escaped = c == '\x1b';
                    }
                }
                _ => {}
            },
            '\t' => out.push_str("    "),
            c if c == '\n' || !c.is_control() => out.push(c),
            _ => {}
        }
    }
    out
}

#[derive(Clone, PartialEq, Debug)]
pub struct Span {
    pub text: String,
    pub style: Style,
}

#[derive(Clone, Default, PartialEq, Debug)]
pub struct Line {
    pub spans: Vec<Span>,
}

impl Line {
    pub fn new(text: impl Into<String>, style: Style) -> Line {
        Line::default().and(text, style)
    }

    pub fn and(mut self, text: impl Into<String>, style: Style) -> Line {
        self.push(&text.into(), style);
        self
    }

    pub fn append(mut self, line: Line) -> Line {
        line.spans.iter().for_each(|span| self.push(&span.text, span.style));
        self
    }

    pub fn push(&mut self, text: &str, style: Style) {
        match self.spans.last_mut() {
            _ if text.is_empty() => {}
            Some(last) if last.style == style => last.text.push_str(text),
            _ => self.spans.push(Span { text: text.into(), style }),
        }
    }

    pub fn width(&self) -> usize {
        self.spans.iter().map(|span| span.text.width()).sum()
    }

    pub fn clip(&self, width: usize) -> Line {
        let mut line = Line::default();
        let mut room = width;
        for span in &self.spans {
            let fits = |c: &char| match c.width().unwrap_or(0) {
                w if w <= room => {
                    room -= w;
                    true
                }
                _ => false,
            };
            let text: String = span.text.chars().take_while(fits).collect();
            let whole = text.len() == span.text.len();
            line.push(&text, span.style);
            if !whole {
                break;
            }
        }
        line
    }

    pub fn spread(left: Line, right: Line, width: usize) -> Line {
        let right = right.clip(width);
        let left = left.clip(width.saturating_sub(right.width() + 2));
        let gap = width.saturating_sub(left.width() + right.width());
        left.and(" ".repeat(gap), plain()).append(right)
    }
}

impl fmt::Display for Line {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        for Span { text, style } in &self.spans {
            match style.sgr() {
                sgr if sgr.is_empty() => f.write_str(text)?,
                sgr => write!(f, "\x1b[{sgr}m{text}\x1b[0m")?,
            }
        }
        Ok(())
    }
}

pub fn wrap(line: &Line, width: usize) -> Vec<Line> {
    let chars: Vec<_> = line.spans.iter().flat_map(|span| span.text.chars().map(|c| (c, span.style))).collect();
    chars.split(|&(c, _)| c == '\n').flat_map(|row| fold(row, width.max(1))).collect()
}

fn fold(chars: &[(char, Style)], width: usize) -> Vec<Line> {
    let (mut rows, mut col) = (vec![Line::default()], 0);
    let wide = |c: char| c.width().unwrap_or(0);
    for word in chars.split_inclusive(|&(c, _)| c == ' ') {
        let visible =
            word.iter().map(|&(c, _)| wide(c)).sum::<usize>() - matches!(word.last(), Some((' ', _))) as usize;
        if col > 0 && col + visible > width {
            rows.push(Line::default());
            col = 0;
        }
        for &(c, style) in word {
            if col + wide(c) > width {
                if c == ' ' {
                    continue;
                }
                rows.push(Line::default());
                col = 0;
            }
            rows.last_mut().unwrap().push(c.encode_utf8(&mut [0; 4]), style);
            col += wide(c);
        }
    }
    rows
}
