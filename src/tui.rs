use crate::{
    Result,
    agent::{self, Event},
    process,
    screen::{self, Screen, Transcript},
    session::{self, Kind, Next},
};
use crossterm::{
    cursor::{self, MoveTo},
    event::{
        self, DisableBracketedPaste, EnableBracketedPaste, Event as Input, KeyCode, KeyEvent, KeyEventKind,
        KeyModifiers, KeyboardEnhancementFlags, PopKeyboardEnhancementFlags, PushKeyboardEnhancementFlags,
    },
    execute,
    style::Stylize,
    terminal::{self, Clear, ClearType},
};
use std::{
    fs,
    io::{self, Write},
    mem,
    ops::Range,
    panic,
    path::PathBuf,
    process::{Command, ExitCode},
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
        mpsc,
    },
    thread,
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use unicode_width::{UnicodeWidthChar, UnicodeWidthStr};

const SPINNER: [char; 10] = ['⠋', '⠙', '⠹', '⠸', '⠼', '⠴', '⠦', '⠧', '⠇', '⠏'];

fn raw(on: bool, kitty: bool) -> io::Result<()> {
    let mut out = io::stdout();
    let keys = KeyboardEnhancementFlags::DISAMBIGUATE_ESCAPE_CODES;
    if on {
        terminal::enable_raw_mode()?;
        execute!(out, EnableBracketedPaste)?;
        if kitty {
            execute!(out, PushKeyboardEnhancementFlags(keys))?;
        }
        return Ok(());
    }
    if kitty {
        execute!(out, PopKeyboardEnhancementFlags)?;
    }
    execute!(out, DisableBracketedPaste)?;
    terminal::disable_raw_mode()
}

fn aliases() -> Vec<(String, String)> {
    let text = crate::config("aliases").and_then(|path| fs::read_to_string(path).ok()).unwrap_or_default();
    let lines = text.lines().map(str::trim).filter(|line| !line.is_empty() && !line.starts_with('#'));
    let alias = |line: &str| {
        let (name, command) = line.split_once(char::is_whitespace)?;
        Some((name.trim_start_matches('/').to_owned(), command.trim().to_owned()))
    };
    lines.filter_map(alias).collect()
}

#[derive(Default)]
struct Editor {
    text: String,
    at: usize,
    history: Vec<String>,
    recall: Option<usize>,
    draft: String,
}

impl Editor {
    fn set(&mut self, text: String) {
        self.at = text.len();
        self.text = text;
    }

    fn take(&mut self) -> String {
        self.at = 0;
        self.recall = None;
        mem::take(&mut self.text)
    }

    fn insert(&mut self, text: &str) {
        self.text.insert_str(self.at, text);
        self.at += text.len();
    }

    fn delete(&mut self, range: Range<usize>) {
        self.at = range.start;
        self.text.replace_range(range, "");
    }

    fn left(&self) -> usize {
        self.text[..self.at].chars().next_back().map_or(0, |c| self.at - c.len_utf8())
    }

    fn right(&self) -> usize {
        self.text[self.at..].chars().next().map_or(self.at, |c| self.at + c.len_utf8())
    }

    fn home(&self) -> usize {
        self.text[..self.at].rfind('\n').map_or(0, |i| i + 1)
    }

    fn end(&self) -> usize {
        self.text[self.at..].find('\n').map_or(self.text.len(), |i| self.at + i)
    }

    fn word(&self) -> usize {
        self.text[..self.at].trim_end().rfind([' ', '\n']).map_or(0, |i| i + 1)
    }

    fn vertical(&mut self, up: bool) -> bool {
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

    fn recall(&mut self, back: bool) {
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

    fn layout(&self, width: usize) -> (Vec<String>, (usize, usize)) {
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

struct Tui {
    transcript: Transcript,
    screen: Screen,
    editor: Editor,
    aliases: Vec<(String, String)>,
    agent: Option<(Arc<AtomicBool>, thread::JoinHandle<()>)>,
    elsewhere: bool,
    kitty: bool,
    tx: mpsc::Sender<Event>,
}

pub fn run(path: PathBuf) -> Result<ExitCode> {
    process::trap(&[libc::SIGTERM, libc::SIGHUP], &[libc::SIGINT, libc::SIGQUIT]);
    let kitty = terminal::supports_keyboard_enhancement().unwrap_or(false);
    let hook = panic::take_hook();
    panic::set_hook(Box::new(move |info| {
        let _ = raw(false, kitty);
        hook(info);
    }));
    let (tx, rx) = mpsc::channel();
    let mut tui = Tui {
        transcript: Transcript::new(path, 0),
        screen: Screen::default(),
        editor: Editor::default(),
        aliases: aliases(),
        agent: None,
        elsewhere: false,
        kitty,
        tx,
    };
    raw(true, kitty)?;
    let result = tui.run(&rx);
    tui.stop();
    tui.join();
    process::kill_all();
    tui.transcript.live.clear();
    tui.transcript.sync();
    let _ = tui.transcript.draw(&mut tui.screen, screen::width(), vec![], None);
    raw(false, kitty)?;
    result.map(|()| ExitCode::SUCCESS)
}

impl Tui {
    fn run(&mut self, rx: &mpsc::Receiver<Event>) -> Result<()> {
        self.sync();
        let mut tick = Instant::now();
        while !process::SIGNALED.load(Ordering::Relaxed) {
            self.draw()?;
            if event::poll(Duration::from_millis(40))? {
                match event::read()? {
                    Input::Key(key) if key.kind != KeyEventKind::Release => {
                        if self.key(key)? {
                            break;
                        }
                    }
                    Input::Paste(text) => self.editor.insert(&screen::clean(&text.replace('\r', "\n"))),
                    _ => {}
                }
            }
            while let Ok(event) = rx.try_recv() {
                self.event(event);
            }
            if tick.elapsed() >= Duration::from_secs(1) {
                tick = Instant::now();
                self.tick();
            }
        }
        Ok(())
    }

    fn key(&mut self, key: KeyEvent) -> io::Result<bool> {
        let [ctrl, alt, shift] =
            [KeyModifiers::CONTROL, KeyModifiers::ALT, KeyModifiers::SHIFT].map(|m| key.modifiers.contains(m));
        let e = &mut self.editor;
        match key.code {
            KeyCode::Enter if alt || shift => e.insert("\n"),
            KeyCode::Char('j') if ctrl => e.insert("\n"),
            KeyCode::Enter => self.submit()?,
            KeyCode::Char('c') if ctrl && !e.text.is_empty() => _ = e.take(),
            KeyCode::Char('c') if ctrl && self.agent.is_some() => self.stop(),
            KeyCode::Char('c') if ctrl => return Ok(true),
            KeyCode::Char('d') if ctrl && e.text.is_empty() => return Ok(true),
            KeyCode::Char('d') if ctrl => e.delete(e.at..e.right()),
            KeyCode::Char('z') if ctrl => self.away(|| unsafe { _ = libc::raise(libc::SIGTSTP) })?,
            KeyCode::Char('l') if ctrl => {
                execute!(io::stdout(), Clear(ClearType::All), MoveTo(0, 0))?;
                self.screen = Screen::default();
            }
            KeyCode::Char('a') if ctrl => e.at = e.home(),
            KeyCode::Char('e') if ctrl => e.at = e.end(),
            KeyCode::Char('u') if ctrl => e.delete(e.home()..e.at),
            KeyCode::Char('k') if ctrl => e.delete(e.at..e.end()),
            KeyCode::Char('w') if ctrl => e.delete(e.word()..e.at),
            KeyCode::Backspace if ctrl || alt => e.delete(e.word()..e.at),
            KeyCode::Backspace => e.delete(e.left()..e.at),
            KeyCode::Delete => e.delete(e.at..e.right()),
            KeyCode::Left => e.at = e.left(),
            KeyCode::Right => e.at = e.right(),
            KeyCode::Home => e.at = e.home(),
            KeyCode::End => e.at = e.end(),
            KeyCode::Up if !e.vertical(true) => e.recall(true),
            KeyCode::Down if !e.vertical(false) => e.recall(false),
            KeyCode::Tab => self.complete(),
            KeyCode::Esc => self.stop(),
            KeyCode::Char(c) if !ctrl => e.insert(c.encode_utf8(&mut [0; 4])),
            _ => {}
        }
        Ok(false)
    }

    fn submit(&mut self) -> io::Result<()> {
        let text = self.editor.text.trim().to_owned();
        if text.is_empty() {
            self.resume();
            return Ok(());
        }
        self.editor.take();
        if let Some(command) = self.alias(&text) {
            return self.shell(&text, &command);
        }
        if let Err(error) = session::append(&self.transcript.path, &session::user(&text)) {
            self.transcript.note(Kind::Error, error);
        }
        self.sync();
        Ok(())
    }

    fn alias(&self, text: &str) -> Option<String> {
        let typed = text.strip_prefix('/')?;
        let (name, rest) = typed.split_once(char::is_whitespace).unwrap_or((typed, ""));
        let (_, command) = self.aliases.iter().find(|(alias, _)| alias == name)?;
        Some(format!("{command} {rest}").trim_end().to_owned())
    }

    fn matches(&self) -> Vec<&(String, String)> {
        match self.editor.text.strip_prefix('/') {
            Some(typed) if !typed.contains(char::is_whitespace) => {
                self.aliases.iter().filter(|(name, _)| name.starts_with(typed)).collect()
            }
            _ => vec![],
        }
    }

    fn complete(&mut self) {
        if let Some((name, _)) = self.matches().first() {
            let text = format!("/{name} ");
            self.editor.set(text);
        }
    }

    fn shell(&mut self, typed: &str, command: &str) -> io::Result<()> {
        self.transcript.note(Kind::User, typed);
        let path = self.transcript.path.clone();
        let mut bash = Command::new("bash");
        bash.args(["-c", command]).current_dir(path.parent().unwrap()).env("WELL_SESSION", &path);
        match self.away(|| bash.status())? {
            Ok(status) if status.success() => {}
            Ok(status) => self.transcript.note(Kind::Error, status),
            Err(error) => self.transcript.note(Kind::Error, error),
        }
        self.aliases = aliases();
        self.sync();
        Ok(())
    }

    fn away<T>(&mut self, f: impl FnOnce() -> T) -> io::Result<T> {
        self.draw()?;
        self.screen.clear()?;
        raw(false, self.kitty)?;
        let result = f();
        raw(true, self.kitty)?;
        if cursor::position()?.0 > 0 {
            io::stdout().write_all(b"\r\n")?;
        }
        self.screen = Screen::default();
        Ok(result)
    }

    fn event(&mut self, event: Event) {
        self.transcript.event(&event);
        match event {
            Event::Saved => self.sync(),
            Event::Busy => {
                self.elsewhere = true;
                self.join();
            }
            Event::Done => {
                let stopped = self.join();
                if !stopped {
                    self.resume();
                }
            }
            _ => {}
        }
    }

    fn sync(&mut self) {
        let Some(items) = self.transcript.sync() else { return };
        let users = session::blocks(&items).into_iter().filter(|(kind, _)| *kind == Kind::User);
        self.editor.history = users.map(|(_, text)| text).collect();
        if matches!(session::next(&items), Next::Idle) {
            self.elsewhere = false;
        } else if self.agent.is_none() {
            self.start();
        }
    }

    fn tick(&mut self) {
        if self.agent.is_none() {
            self.sync();
        }
        if self.elsewhere {
            self.resume();
        }
    }

    fn resume(&mut self) {
        let path = &self.transcript.path;
        if self.agent.is_none() && session::load(path).is_ok_and(|items| !matches!(session::next(&items), Next::Idle)) {
            self.start();
        }
    }

    fn start(&mut self) {
        let cancel = Arc::new(AtomicBool::new(false));
        let (path, tx, stop) = (self.transcript.path.clone(), self.tx.clone(), cancel.clone());
        let thread = thread::spawn(move || agent::run(&path, &stop, |event| _ = tx.send(event)));
        self.agent = Some((cancel, thread));
        self.elsewhere = false;
    }

    fn stop(&self) {
        if let Some((cancel, _)) = &self.agent {
            cancel.store(true, Ordering::Relaxed);
        }
    }

    fn join(&mut self) -> bool {
        let Some((cancel, thread)) = self.agent.take() else { return false };
        let _ = thread.join();
        cancel.load(Ordering::Relaxed)
    }

    fn status(&self) -> String {
        let name = self.transcript.path.file_name().unwrap_or_default().to_string_lossy();
        let frame = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() / 80;
        match (&self.agent, self.elsewhere) {
            (Some(_), _) => format!("{name} · {} running · esc to stop", SPINNER[frame as usize % SPINNER.len()]),
            (None, true) => format!("{name} · running elsewhere"),
            (None, false) => name.into_owned(),
        }
    }

    fn draw(&mut self) -> io::Result<()> {
        let width = screen::width();
        let bar = "▌ ".cyan();
        let (lines, (row, col)) = self.editor.layout(width - 2);
        let mut prompt = vec![String::new()];
        if self.editor.text.is_empty() {
            prompt.push(format!("{bar}{}", "message".dim()));
        } else {
            prompt.extend(lines.iter().map(|line| format!("{bar}{line}")));
        }
        let matches = self.matches();
        let pad = matches.iter().map(|(name, _)| name.width()).max().unwrap_or(0);
        for (name, command) in matches.into_iter().take(8) {
            let name = format!("/{name}{}", " ".repeat(pad - name.width()));
            let room = width.saturating_sub(pad + 5);
            prompt.push(format!("  {}  {}", name.cyan(), screen::clip(command, room).dim()));
        }
        prompt.push(format!("  {}", screen::clip(&self.status(), width - 2).dim()));
        self.transcript.draw(&mut self.screen, width, prompt, Some((1 + row, 2 + col)))
    }
}
