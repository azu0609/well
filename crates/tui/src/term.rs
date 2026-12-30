use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    termios::{self, OptionalActions, Termios},
};
use std::{
    io::{self, Write},
    str,
    sync::OnceLock,
    time::{Duration, Instant},
};

static COOKED: OnceLock<Termios> = OnceLock::new();
static KITTY: OnceLock<Kitty> = OnceLock::new();

#[derive(Default)]
struct Kitty {
    keyboard: bool,
    graphics: bool,
}

pub fn graphics() -> bool {
    KITTY.get().is_some_and(|kitty| kitty.graphics)
}

pub fn cell() -> (usize, usize) {
    if let Ok(size) = termios::tcgetwinsize(io::stdout())
        && let Some(width) = size.ws_xpixel.checked_div(size.ws_col)
        && let Some(height) = size.ws_ypixel.checked_div(size.ws_row)
        && width > 0
        && height > 0
    {
        return (width as usize, height as usize);
    }
    (8, 16)
}

pub fn size() -> (usize, usize) {
    termios::tcgetwinsize(io::stdout()).map_or((80, 24), |size| (size.ws_col as usize, size.ws_row as usize))
}

pub fn enter() -> io::Result<()> {
    let mut raw = termios::tcgetattr(io::stdin())?;
    COOKED.get_or_init(|| raw.clone());
    raw.make_raw();
    termios::tcsetattr(io::stdin(), OptionalActions::Now, &raw)?;
    let kitty = KITTY.get_or_init(kitty);
    let mut out = io::stdout();
    write!(out, "\x1b[?2004h{}", if kitty.keyboard { "\x1b[>1u" } else { "" })?;
    out.flush()
}

pub fn leave() -> io::Result<()> {
    let Some(cooked) = COOKED.get() else { return Ok(()) };
    let mut out = io::stdout();
    write!(out, "{}\x1b[?2004l", if KITTY.get().is_some_and(|kitty| kitty.keyboard) { "\x1b[<u" } else { "" })?;
    out.flush()?;
    Ok(termios::tcsetattr(io::stdin(), OptionalActions::Now, cooked)?)
}

fn ready(timeout: Duration) -> bool {
    let timeout = Timespec { tv_sec: timeout.as_secs() as _, tv_nsec: timeout.subsec_nanos() as _ };
    let stdin = io::stdin();
    poll(&mut [PollFd::new(&stdin, PollFlags::IN)], Some(&timeout)).is_ok_and(|n| n > 0)
}

fn kitty() -> Kitty {
    let mut out = io::stdout();
    if write!(out, "\x1b[?u\x1b_Gi=31,s=1,v=1,a=q,t=d,f=24;AAAA\x1b\\\x1b[c").and_then(|()| out.flush()).is_err() {
        return Kitty::default();
    }
    let replied = |got: &[u8], last: u8| {
        let mut replies = got.split(|&b| b == 0x1b).filter_map(|reply| reply.strip_prefix(b"[?"));
        replies.any(|reply| reply.iter().find(|b| (0x40..=0x7e).contains(*b)) == Some(&last))
    };
    let (deadline, mut got, mut buf) = (Instant::now() + Duration::from_secs(1), vec![], [0; 256]);
    while !replied(&got, b'c') && ready(deadline.saturating_duration_since(Instant::now())) {
        match rustix::io::read(io::stdin(), &mut buf) {
            Ok(0) | Err(_) => break,
            Ok(n) => got.extend_from_slice(&buf[..n]),
        }
    }
    let graphics = got.split(|&b| b == 0x1b).any(|reply| reply == b"_Gi=31;OK");
    Kitty { keyboard: replied(&got, b'u'), graphics }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Key {
    Char(char),
    Enter,
    Tab,
    Backspace,
    Delete,
    Left,
    Right,
    Up,
    Down,
    Home,
    End,
    Esc,
}

#[derive(Clone, Copy, Default, Debug)]
pub struct Mods {
    pub ctrl: bool,
    pub alt: bool,
    pub shift: bool,
}

pub enum Input {
    Key(Key, Mods),
    Paste(String),
}

#[derive(Default)]
pub struct Keyboard {
    pending: Vec<u8>,
}

impl Keyboard {
    pub fn read(&mut self) -> io::Result<Vec<Input>> {
        let mut buf = [0; 4096];
        while ready(Duration::ZERO) {
            match rustix::io::read(io::stdin(), &mut buf) {
                Ok(0) => return Err(io::ErrorKind::UnexpectedEof.into()),
                Ok(n) => self.pending.extend_from_slice(&buf[..n]),
                Err(rustix::io::Errno::INTR) => {}
                Err(error) => return Err(error.into()),
            }
        }
        let (mut inputs, mut at) = (vec![], 0);
        while let Some((input, used)) = next(&self.pending[at..]) {
            inputs.extend(input);
            at += used;
        }
        self.pending.drain(..at);
        Ok(inputs)
    }
}

fn press(key: Key) -> Option<Input> {
    Some(Input::Key(key, Mods::default()))
}

fn next(bytes: &[u8]) -> Option<(Option<Input>, usize)> {
    const PASTE: &[u8] = b"\x1b[200~";
    const PASTED: &[u8] = b"\x1b[201~";
    if let Some(rest) = bytes.strip_prefix(PASTE) {
        let end = rest.windows(PASTED.len()).position(|window| window == PASTED)?;
        let text = String::from_utf8_lossy(&rest[..end]).into_owned();
        return Some((Some(Input::Paste(text)), PASTE.len() + end + PASTED.len()));
    }
    match *bytes {
        [] => None,
        [0x1b, b'[', ref rest @ ..] => {
            let end = rest.iter().position(|b| (0x40..=0x7e).contains(b))?;
            Some((csi(&rest[..end], rest[end]), end + 3))
        }
        [0x1b, b'O', last, ..] => Some((csi(b"", last), 3)),
        [0x1b] => Some((press(Key::Esc), 1)),
        [0x1b, ..] => {
            let (input, used) = next(&bytes[1..])?;
            let alt = |input| match input {
                Input::Key(key, mods) => Input::Key(key, Mods { alt: true, ..mods }),
                paste => paste,
            };
            Some((input.map(alt), used + 1))
        }
        [b'\r', ..] => Some((press(Key::Enter), 1)),
        [b'\t', ..] => Some((press(Key::Tab), 1)),
        [0x7f | 0x08, ..] => Some((press(Key::Backspace), 1)),
        [0, ..] => Some((Some(Input::Key(Key::Char(' '), Mods { ctrl: true, ..Mods::default() })), 1)),
        [b @ 1..=0x1a, ..] => {
            let key = Key::Char((b'a' + b - 1) as char);
            Some((Some(Input::Key(key, Mods { ctrl: true, ..Mods::default() })), 1))
        }
        [first, ..] => {
            let len = match first {
                0xc0..=0xdf => 2,
                0xe0..=0xef => 3,
                0xf0..=0xf7 => 4,
                _ => 1,
            };
            let char = str::from_utf8(bytes.get(..len)?).ok().and_then(|text| text.chars().next());
            Some((char.filter(|c| !c.is_control()).and_then(|c| press(Key::Char(c))), len))
        }
    }
}

fn csi(params: &[u8], last: u8) -> Option<Input> {
    let mut fields = str::from_utf8(params).ok()?.split(';').map(|field| field.split(':').next().unwrap_or(""));
    let code = fields.next().filter(|code| !code.is_empty()).map_or(Some(1), |code| code.parse().ok())?;
    let bits = fields.next().map_or(Some(1), |mods| mods.parse::<u8>().ok())?.saturating_sub(1);
    let mods = Mods { shift: bits & 1 != 0, alt: bits & 2 != 0, ctrl: bits & 4 != 0 };
    let key = match (last, code) {
        (b'A', _) => Key::Up,
        (b'B', _) => Key::Down,
        (b'C', _) => Key::Right,
        (b'D', _) => Key::Left,
        (b'H', _) | (b'~', 1 | 7) => Key::Home,
        (b'F', _) | (b'~', 4 | 8) => Key::End,
        (b'~', 3) => Key::Delete,
        (b'Z', _) => return Some(Input::Key(Key::Tab, Mods { shift: true, ..mods })),
        (b'u', 13) => Key::Enter,
        (b'u', 9) => Key::Tab,
        (b'u', 127) => Key::Backspace,
        (b'u', 27) => Key::Esc,
        (b'u', code) => Key::Char(char::from_u32(code)?),
        _ => return None,
    };
    Some(Input::Key(key, mods))
}
