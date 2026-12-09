use crate::{
    complete::Completer,
    editor::Editor,
    screen::{self, Block, Kind, Screen, compact},
};
use crossterm::{
    cursor::{self, MoveTo},
    event::{
        self, DisableBracketedPaste, EnableBracketedPaste, KeyCode, KeyEvent, KeyEventKind, KeyModifiers,
        KeyboardEnhancementFlags, PopKeyboardEnhancementFlags, PushKeyboardEnhancementFlags,
    },
    execute,
    style::Stylize,
    terminal::{self, Clear, ClearType},
};
use serde_json::Value;
use std::{
    env, fs,
    io::{self, Write},
    mem,
    os::unix::process::CommandExt,
    panic,
    path::{Path, PathBuf},
    process::{Command, ExitCode, Stdio},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use unicode_width::UnicodeWidthStr;
use well::{
    Entry, Event, Follow, Queued, Result, Session, process,
    session::{self, Settings, State, Usage},
};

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

struct Tui {
    dir: PathBuf,
    session: Option<Session>,
    lines: Vec<Value>,
    settings: Settings,
    usage: Option<Usage>,
    fresh: Vec<Block>,
    live: Option<Block>,
    queued: Vec<Queued>,
    runner: Option<i32>,
    stopping: Option<i32>,
    held: Vec<String>,
    children: Vec<i32>,
    open: Option<String>,
    editor: Editor,
    completer: Completer,
    follow: Follow,
    screen: Screen,
    kitty: bool,
}

pub fn run(session: Option<Session>) -> Result<ExitCode> {
    process::trap();
    let follow = Follow::new()?;
    process::ring_on_signal(&follow.bell());
    let kitty = terminal::supports_keyboard_enhancement().unwrap_or(false);
    let hook = panic::take_hook();
    panic::set_hook(Box::new(move |info| {
        let _ = raw(false, kitty);
        hook(info);
    }));
    let dir = match &session {
        Some(session) => session.dir().into(),
        None => env::current_dir()?,
    };
    let mut tui = Tui {
        session: None,
        lines: vec![],
        settings: session::settings(&[]).unwrap_or_default(),
        usage: None,
        fresh: vec![],
        live: None,
        queued: vec![],
        runner: None,
        stopping: None,
        held: vec![],
        children: children(),
        open: None,
        editor: Editor::default(),
        completer: Completer::new(&dir, follow.bell()),
        follow,
        screen: Screen::default(),
        kitty,
        dir,
    };
    if let Some(session) = session {
        tui.bind(session);
    }
    raw(true, kitty)?;
    let result = tui.run();
    let open = tui.open.take();
    if open.is_none() {
        tui.stop_children();
    }
    tui.leave();
    raw(false, kitty)?;
    result?;
    let Some(session) = open else { return Ok(ExitCode::SUCCESS) };
    let mut well = Command::new(env::current_exe()?);
    well.current_dir(&tui.dir).args(Some(session.trim()).filter(|session| !session.is_empty()));
    Err(well.exec().into())
}

fn children() -> Vec<i32> {
    let me = std::process::id().to_string();
    let entries = fs::read_dir("/proc").into_iter().flatten().flatten();
    let parent = |stat: String| Some(stat.rsplit_once(')')?.1.split_whitespace().nth(1)? == me);
    let children = entries.filter_map(|entry| {
        let pid = entry.file_name().to_str()?.parse().ok()?;
        parent(fs::read_to_string(entry.path().join("stat")).ok()?)?.then_some(pid)
    });
    children.collect()
}

impl Tui {
    fn bind(&mut self, session: Session) {
        self.follow.bind(&session.path, 0);
        self.completer.session = Some(session.path.clone());
        self.session = Some(session);
    }

    fn run(&mut self) -> Result<()> {
        while !process::stopped() && self.open.is_none() {
            self.poll();
            self.draw()?;
            self.follow.wait(self.timeout(), &[libc::STDIN_FILENO])?;
            while event::poll(Duration::ZERO)? {
                match event::read()? {
                    event::Event::Key(key) if key.kind != KeyEventKind::Release => {
                        if self.key(key)? {
                            return Ok(());
                        }
                    }
                    event::Event::Paste(text) => self.editor.insert(&screen::clean(&text.replace('\r', "\n"))),
                    _ => {}
                }
            }
        }
        Ok(())
    }

    fn here(&self) -> bool {
        self.runner.is_some_and(|runner| self.children.contains(&runner))
    }

    fn timeout(&self) -> Option<Duration> {
        let spinner = self.here().then_some(Duration::from_millis(80));
        let job = self.completer.deadline().map(|deadline| deadline.saturating_duration_since(Instant::now()));
        spinner.into_iter().chain(job).min()
    }

    fn stop_children(&mut self) {
        for &pid in &self.children {
            process::signal(pid);
        }
        for pid in mem::take(&mut self.children) {
            unsafe { libc::waitpid(pid, std::ptr::null_mut(), 0) };
        }
    }

    fn leave(&mut self) {
        if let Some(session) = &self.session {
            for text in mem::take(&mut self.held) {
                let _ = session.send(&Entry::Text(text), None);
            }
        }
        self.completer.give_up();
        self.poll();
        let fresh = screen::render(&mem::take(&mut self.fresh), screen::width(), false);
        let _ = self.screen.draw(&fresh, vec![], None);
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
            KeyCode::Char('c') if ctrl && self.runner.is_some() => self.stop(),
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
            KeyCode::Up if ctrl && e.text.is_empty() => self.unqueue(),
            KeyCode::Up if !e.vertical(true) => e.recall(true),
            KeyCode::Down if !e.vertical(false) => e.recall(false),
            KeyCode::Tab => {
                if let Some(offer) = self.completer.offers.first() {
                    e.replace(offer.range.clone(), &offer.text);
                }
            }
            KeyCode::Esc if self.completer.running() => self.completer.give_up(),
            KeyCode::Esc => self.stop(),
            KeyCode::Char(c) if !ctrl => e.insert(c.encode_utf8(&mut [0; 4])),
            _ => {}
        }
        Ok(false)
    }

    fn submit(&mut self) -> io::Result<()> {
        let text = self.editor.text.trim().to_owned();
        if text.is_empty() {
            return Ok(());
        }
        self.editor.take();
        match self.completer.alias(&text) {
            Some(command) => self.shell(&text, &command),
            None => {
                self.held.push(text);
                self.deliver();
                Ok(())
            }
        }
    }

    fn deliver(&mut self) {
        if self.stopping.is_some() || self.held.is_empty() {
            return;
        }
        if self.session.is_none() {
            match Session::begin(&self.dir, &self.held[0]) {
                Ok(session) => self.bind(session),
                Err(error) => return self.fresh.push((Kind::Error, error.to_string())),
            }
        }
        let session = self.session.as_ref().unwrap();
        for text in mem::take(&mut self.held) {
            if let Err(error) = session.send(&Entry::Text(text), None) {
                self.fresh.push((Kind::Error, error.to_string()));
            }
        }
        match session.start(Stdio::null()) {
            Ok(child) => self.children.push(child.id() as i32),
            Err(error) => self.fresh.push((Kind::Error, error.to_string())),
        }
    }

    fn stop(&mut self) {
        if let Some(pid) = self.runner {
            process::signal(pid);
            self.stopping = Some(pid);
        }
    }

    fn texts(&self) -> impl Iterator<Item = (&str, &str)> {
        self.queued.iter().filter_map(|queued| match &queued.entry {
            Entry::Text(text) => Some((queued.name.as_str(), text.as_str())),
            Entry::Set(_) => None,
        })
    }

    fn unqueue(&mut self) {
        if let Some(text) = self.held.pop() {
            return self.editor.set(text);
        }
        let (Some(session), Some((name, _))) = (&self.session, self.texts().last()) else { return };
        match session.recall(name) {
            Ok(Some(Entry::Text(text))) => self.editor.set(text),
            Ok(_) => {}
            Err(error) => self.fresh.push((Kind::Error, error.to_string())),
        }
    }

    fn shell(&mut self, typed: &str, command: &str) -> io::Result<()> {
        self.fresh.push((Kind::Note, typed.into()));
        let open = env::temp_dir().join(format!("well-open.{}", std::process::id()));
        let _ = fs::remove_file(&open);
        let mut bash = Command::new("bash");
        bash.args(["-c", command]).current_dir(&self.dir).env("WELL_OPEN", &open);
        bash.envs(self.session.iter().map(|session| ("WELL_SESSION", &session.path)));
        match self.away(|| bash.status())? {
            Ok(status) if status.success() => {}
            Ok(status) => self.fresh.push((Kind::Error, status.to_string())),
            Err(error) => self.fresh.push((Kind::Error, error.to_string())),
        }
        self.open = fs::read_to_string(&open).ok();
        let _ = fs::remove_file(open);
        self.completer.reload();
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

    fn poll(&mut self) {
        let events = self.follow.poll().unwrap_or_else(|error| {
            self.fresh.push((Kind::Error, error.to_string()));
            vec![]
        });
        for event in events {
            match event {
                Event::Reset => {
                    let _ = execute!(io::stdout(), Clear(ClearType::All), Clear(ClearType::Purge), MoveTo(0, 0));
                    self.screen = Screen::default();
                    self.editor.history.clear();
                    self.lines.clear();
                    self.fresh.clear();
                }
                Event::Line(_, line) => {
                    self.fresh.extend(screen::blocks(&line));
                    if session::is_user(&line) {
                        self.editor.history.push(session::text(&line));
                    }
                    self.lines.push(line);
                    self.settings = session::settings(&self.lines).unwrap_or_default();
                    self.usage = session::usage(&self.lines);
                }
                Event::Live(live) => self.live = live.map(|live| (Kind::live(live.kind), live.text)),
                Event::Inbox(queued) => self.queued = queued,
                Event::Runner(runner) => self.runner = runner,
            }
        }
        self.children.retain(|&pid| unsafe { libc::waitpid(pid, std::ptr::null_mut(), libc::WNOHANG) } == 0);
        if self.stopping.is_some() && self.stopping != self.runner {
            self.stopping = None;
            self.deliver();
        }
        self.completer.update(&self.editor.text, self.editor.at);
    }

    fn tokens(&self) -> Option<String> {
        let Usage { input, output, cached, context } = self.usage?;
        let percent = |part: u64| format!("{:.1}%", 100.0 * part as f64 / input.max(1) as f64);
        let (cache, read) = cached.map_or(("?".into(), "?".into()), |cached| (compact(cached), percent(cached)));
        let window = self.settings.context.map_or("?".into(), compact);
        let fresh = compact(input - cached.unwrap_or(0));
        Some(format!("↑{fresh} ↓{} · cache {cache} read {read} · ctx {}/{window}", compact(output), compact(context)))
    }

    fn place(&self) -> String {
        let home = well::home();
        let tilde = |path: &Path| match path.strip_prefix(&home) {
            Ok(rest) if home.parent().is_some() => format!("~/{}", rest.display()),
            _ => path.display().to_string(),
        };
        match &self.session {
            Some(session) => tilde(&session.path),
            None => format!("{}/", tilde(&self.dir).trim_end_matches('/')),
        }
    }

    fn status(&self) -> (String, String) {
        let sets = self.queued.iter().filter_map(|queued| match &queued.entry {
            Entry::Set(set) => Some(screen::describe(set)),
            Entry::Text(_) => None,
        });
        let sets: Vec<_> = sets.collect();
        let next = (!sets.is_empty()).then(|| format!("next: {}", sets.join(", ")));
        let left: Vec<_> = self.tokens().into_iter().chain(next).collect();
        let frame = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() / 80;
        let state = match (self.stopping, self.runner) {
            (Some(_), _) => "stopping…".into(),
            (None, Some(_)) if self.here() => {
                format!("{} running · esc to stop", SPINNER[frame as usize % SPINNER.len()])
            }
            (None, Some(_)) => "running elsewhere · esc to stop".into(),
            (None, None) if session::state(&self.lines) == State::Open => "interrupted".into(),
            (None, None) => String::new(),
        };
        (left.join(" · "), state)
    }

    fn model(&self) -> String {
        let model = [&self.settings.model, &self.settings.effort].into_iter().flatten().map(String::as_str);
        model.collect::<Vec<_>>().join(" ")
    }

    fn draw(&mut self) -> io::Result<()> {
        let width = screen::width();
        let fresh = screen::render(&mem::take(&mut self.fresh), width, false);
        let live = self.live.iter().filter(|_| self.runner.is_some()).cloned();
        let queued = self.texts().map(|(_, text)| text).chain(self.held.iter().map(String::as_str));
        let queued = queued.map(|text| (Kind::Queued, text.to_owned()));
        let mut rows = screen::render(&live.chain(queued).collect::<Vec<_>>(), width, true);
        rows.push(String::new());
        let bar = "▌ ".cyan();
        let (lines, (row, col)) = self.editor.layout(width - 2);
        let cursor = (rows.len() + row, 2 + col);
        if self.editor.text.is_empty() {
            rows.push(format!("{bar}{}", "message".dim()));
        } else {
            rows.extend(lines.iter().map(|line| format!("{bar}{line}")));
        }
        let offers = &self.completer.offers[..self.completer.offers.len().min(8)];
        let pad = offers.iter().map(|offer| offer.label.width()).max().unwrap_or(0);
        for offer in offers {
            let label = format!("{}{}", offer.label, " ".repeat(pad - offer.label.width()));
            let room = width.saturating_sub(pad + 4);
            rows.push(format!(
                "  {}  {}",
                screen::clip(&label, width - 2).cyan(),
                screen::clip(&offer.desc, room).dim()
            ));
        }
        let (tokens, state) = self.status();
        rows.push(format!("  {}", screen::spread(&tokens, &state, width - 2).dim()));
        rows.push(format!("  {}", screen::spread(&self.place(), &self.model(), width - 2).dim()));
        self.screen.draw(&fresh, rows, Some(cursor))
    }
}
