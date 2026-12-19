use crate::{
    complete::{self, Completer, Offer},
    editor::Editor,
    screen::{self, Screen},
    term::{self, Input, Key, Keyboard, Mods},
    text::{ACCENT, Color, GRAY, Line, clean, colored},
    transcript,
};
use rustix::process::{Pid, Signal, WaitOptions, getpid, kill_process, waitpid};
use serde_json::Value;
use std::{
    env,
    fs::{self, File},
    io::{self, Write},
    mem,
    os::{fd::AsFd, unix::process::CommandExt},
    panic,
    path::{Path, PathBuf},
    process::{Command, ExitCode, Stdio},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use unicode_width::UnicodeWidthStr;
use well::{
    Entry, Event, Follow, Queued, Result, Session, process,
    session::{self, Settings, State},
};
use well_view::{Block, Kind, Live, Status, Stream, Usage, View, describe};

const OFFERS: usize = 8;

const GREETINGS: [&str; 6] = [
    "drop a message down the well",
    "the well is listening",
    "what shall we fish up today?",
    "echo… echo… echo…",
    "well, well, well",
    "deep breath, then ask",
];

struct Tui {
    dir: PathBuf,
    session: Option<Session>,
    view: View,
    settings: Settings,
    blocks: Vec<Block>,
    printed: usize,
    live: Vec<Live>,
    queued: Vec<Queued>,
    runner: Option<i32>,
    stopping: Option<i32>,
    marking: bool,
    held: Vec<String>,
    draft: Vec<Value>,
    children: Vec<i32>,
    open: Option<String>,
    editor: Editor,
    completer: Completer,
    follow: Follow,
    screen: Screen,
    width: usize,
    keyboard: Keyboard,
    greeting: Option<&'static str>,
    greet: bool,
    full: bool,
}

pub fn run(session: Option<Session>) -> Result<ExitCode> {
    process::trap();
    let follow = Follow::new()?;
    process::ring_on_signal(&follow.bell());
    let hook = panic::take_hook();
    panic::set_hook(Box::new(move |info| {
        let _ = term::leave();
        hook(info);
    }));
    let dir = match &session {
        Some(session) => session.dir().into(),
        None => env::current_dir()?,
    };
    let mut tui = Tui {
        session: None,
        view: View::default(),
        settings: session::settings(&[]).unwrap_or_default(),
        blocks: vec![],
        printed: 0,
        live: vec![],
        queued: vec![],
        runner: None,
        stopping: None,
        marking: false,
        held: vec![],
        draft: vec![],
        children: children(),
        open: None,
        editor: Editor::default(),
        completer: Completer::new(&dir, follow.bell()),
        follow,
        screen: Screen::default(),
        width: screen::width(),
        keyboard: Keyboard::default(),
        greeting: None,
        greet: false,
        full: false,
        dir,
    };
    if let Some(session) = session {
        tui.bind(session);
    }
    tui.take_input();
    term::enter()?;
    let result = tui.run();
    let open = tui.open.take();
    if open.is_none() {
        tui.stop_children();
    }
    tui.leave();
    term::leave()?;
    result?;
    let Some(session) = open else { return Ok(ExitCode::SUCCESS) };
    let mut well = Command::new(env::current_exe()?);
    well.current_dir(&tui.dir).args(Some(session.trim()).filter(|session| !session.is_empty()));
    Err(well.exec().into())
}

fn scratch(name: &str) -> PathBuf {
    env::temp_dir().join(format!("well-{name}.{}", std::process::id()))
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
        self.poll();
        if self.blocks.is_empty() {
            let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().subsec_nanos();
            self.greeting = Some(GREETINGS[nanos as usize % GREETINGS.len()]);
            self.greet = true;
        }
        while !process::stopped() && self.open.is_none() {
            self.poll();
            self.draw()?;
            self.follow.wait(self.timeout(), &[io::stdin().as_fd()])?;
            for input in self.keyboard.read()? {
                match input {
                    Input::Key(key, mods) if self.key(key, mods)? => return Ok(()),
                    Input::Key(..) => {}
                    Input::Paste(text) => self.editor.insert(&clean(&text.replace('\r', "\n"))),
                }
            }
        }
        Ok(())
    }

    fn here(&self) -> bool {
        self.runner.is_some_and(|runner| self.children.contains(&runner))
    }

    fn timeout(&self) -> Option<Duration> {
        let spinner = self.runner.is_some().then_some(Duration::from_millis(80));
        let job = self.completer.deadline().map(|deadline| deadline.saturating_duration_since(Instant::now()));
        spinner.into_iter().chain(job).min()
    }

    fn stop_children(&mut self) {
        for &pid in &self.children {
            process::signal(pid);
        }
        for pid in mem::take(&mut self.children) {
            let _ = waitpid(Pid::from_raw(pid), WaitOptions::empty());
        }
    }

    fn leave(&mut self) {
        if let Some(session) = &self.session {
            for text in mem::take(&mut self.held) {
                let _ = session.send(&Entry::text(text), None);
            }
        }
        self.completer.give_up();
        self.poll();
        let held = self.view.finish();
        self.blocks.extend(held);
        let rest = transcript::render(&self.blocks[self.printed..], screen::width(), self.full);
        let _ = self.screen.draw(&rest, vec![], None);
    }

    fn key(&mut self, key: Key, Mods { ctrl, alt, shift }: Mods) -> io::Result<bool> {
        let e = &mut self.editor;
        match key {
            Key::Enter if alt || shift => e.insert("\n"),
            Key::Char('j') if ctrl => e.insert("\n"),
            Key::Enter if self.completer.chosen.is_some() => self.accept()?,
            Key::Enter => self.submit()?,
            Key::Char('c') if ctrl && !e.text.is_empty() => _ = e.take(),
            Key::Char('c') if ctrl && self.runner.is_some() => self.stop(),
            Key::Char('c') if ctrl => return Ok(true),
            Key::Char('d') if ctrl && e.text.is_empty() => return Ok(true),
            Key::Char('d') if ctrl => e.delete(e.at..e.right()),
            Key::Char('z') if ctrl => self.away(|| kill_process(getpid(), Signal::TSTP))??,
            Key::Char('l') if ctrl => self.repaint(),
            Key::Char('o') if ctrl => {
                self.full = !self.full;
                self.repaint();
            }
            Key::Char('a') if ctrl => e.at = e.home(),
            Key::Char('e') if ctrl => e.at = e.end(),
            Key::Char('u') if ctrl => e.delete(e.home()..e.at),
            Key::Char('k') if ctrl => e.delete(e.at..e.end()),
            Key::Char('w') if ctrl => e.delete(e.word()..e.at),
            Key::Backspace if ctrl || alt => e.delete(e.word()..e.at),
            Key::Backspace => e.delete(e.left()..e.at),
            Key::Delete => e.delete(e.at..e.right()),
            Key::Left => e.at = e.left(),
            Key::Right => e.at = e.right(),
            Key::Home => e.at = e.home(),
            Key::End => e.at = e.end(),
            Key::Up if ctrl && e.text.is_empty() => self.unqueue(),
            Key::Up | Key::Down if self.completer.chosen.is_some() => self.completer.choose(key == Key::Up),
            Key::Up if !e.vertical(true) => e.recall(true),
            Key::Down if !e.vertical(false) => e.recall(false),
            Key::Tab => {
                if let Some(offer) = self.completer.chosen() {
                    e.replace(offer.range.clone(), &offer.text);
                }
            }
            Key::Esc if self.completer.chosen.is_some() => self.completer.chosen = None,
            Key::Esc if self.completer.running() => self.completer.give_up(),
            Key::Esc => self.stop(),
            Key::Char(c) if !ctrl => e.insert(c.encode_utf8(&mut [0; 4])),
            _ => {}
        }
        Ok(false)
    }

    fn submit(&mut self) -> io::Result<()> {
        let text = self.editor.text.trim().to_owned();
        if text.is_empty() {
            return Ok(());
        }
        match self.completer.alias(&text) {
            Some(Err(error)) => self.blocks.push((Kind::Error, error)),
            Some(Ok(command)) => {
                self.editor.take();
                self.shell(&text, &command)?;
            }
            None => {
                self.editor.take();
                self.held.push(text);
                self.deliver();
            }
        }
        Ok(())
    }

    fn accept(&mut self) -> io::Result<()> {
        if let Some(offer) = self.completer.chosen() {
            self.editor.replace(offer.range.clone(), &offer.text);
        }
        match self.editor.text.starts_with('/') {
            true => self.submit(),
            false => Ok(()),
        }
    }

    fn deliver(&mut self) {
        if self.stopping.is_some() || self.held.is_empty() {
            return;
        }
        if self.session.is_none() {
            match Session::begin(&self.dir.join(".well"), &self.held[0]) {
                Ok(session) => self.bind(session),
                Err(error) => return self.blocks.push((Kind::Error, error.to_string())),
            }
        }
        let session = self.session.as_ref().unwrap();
        for set in mem::take(&mut self.draft) {
            if let Err(error) = session.send(&Entry::Line { line: set }, None) {
                self.blocks.push((Kind::Error, error.to_string()));
            }
        }
        for text in mem::take(&mut self.held) {
            if let Err(error) = session.send(&Entry::text(text), None) {
                self.blocks.push((Kind::Error, error.to_string()));
            }
        }
        match session.start(Stdio::null()) {
            Ok(child) => self.children.push(child.id() as i32),
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
        }
    }

    fn mark(&mut self) {
        self.marking &= self.view.unread;
        let Some(session) = &self.session else { return };
        if self.marking || !self.view.unread || self.runner.is_some() || self.view.state == State::Owed {
            return;
        }
        self.marking = true;
        let seen = Entry::Line { line: serde_json::json!({"type": "well.seen"}) };
        if let Err(error) = session.send(&seen, None).and_then(|_| session.wake()) {
            self.blocks.push((Kind::Error, error.to_string()));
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
            Entry::Message { text, .. } => Some((queued.name.as_str(), text.as_str())),
            Entry::Line { .. } => None,
        })
    }

    fn unqueue(&mut self) {
        if let Some(text) = self.held.pop() {
            return self.editor.set(text);
        }
        let (Some(session), Some((name, _))) = (&self.session, self.texts().last()) else { return };
        match session.recall(name) {
            Ok(Some(Entry::Message { text, .. })) => self.editor.set(text),
            Ok(_) => {}
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
        }
    }

    fn shell(&mut self, typed: &str, command: &str) -> io::Result<()> {
        let [open, draft, said, input] = ["open", "draft", "said", "input"].map(scratch);
        let _ = [&open, &draft, &input].map(fs::remove_file);
        let mut bash = Command::new("bash");
        complete::helpers(&mut bash).args(["-c", command]).current_dir(&self.dir);
        bash.env("WELL_OPEN", &open).env("WELL_INPUT", &input);
        match &self.session {
            Some(session) => bash.env("WELL_SESSION", &session.path),
            None => bash.env("WELL_DRAFT", &draft),
        };
        if let Ok(file) = File::create(&said) {
            bash.stderr(file);
        }
        let ran = self.away(|| bash.status())?;
        let stderr = fs::read_to_string(&said).unwrap_or_default();
        let (status, output) = match ran {
            Ok(exit) if exit.success() => (Status::Passed, stderr),
            Ok(exit) if stderr.trim().is_empty() => (Status::Failed, exit.to_string()),
            Ok(_) => (Status::Failed, stderr),
            Err(error) => (Status::Failed, error.to_string()),
        };
        self.blocks.extend([(Kind::Alias(status), typed.into()), (Kind::Said(status), output)]);
        self.open = fs::read_to_string(&open).ok();
        if self.open.is_none() {
            self.take_input();
        }
        if let Ok(sets) = fs::read_to_string(&draft) {
            self.draft.extend(sets.lines().filter_map(well::line).filter(|line| session::kind(line) == "well.set"));
            self.settings = session::settings(&self.draft).unwrap_or_default();
        }
        let _ = [open, draft, said].map(fs::remove_file);
        self.completer.reload();
        Ok(())
    }

    fn take_input(&mut self) {
        let input = scratch("input");
        if let Ok(text) = fs::read_to_string(&input) {
            self.editor.set(text);
            let _ = fs::remove_file(input);
        }
    }

    fn away<T>(&mut self, f: impl FnOnce() -> T) -> io::Result<T> {
        self.draw()?;
        self.screen.clear()?;
        term::leave()?;
        let result = f();
        term::enter()?;
        let mut out = io::stdout();
        write!(out, "{}\r\x1b[K", " ".repeat(term::size().0))?;
        out.flush()?;
        self.screen = Screen::default();
        Ok(result)
    }

    fn poll(&mut self) {
        let events = self.follow.poll().unwrap_or_else(|error| {
            self.blocks.push((Kind::Error, error.to_string()));
            vec![]
        });
        for event in events {
            match event {
                Event::Reset => {
                    self.editor.history.clear();
                    self.view = View::default();
                    self.blocks.clear();
                    self.repaint();
                }
                Event::Line(_, line) => {
                    if session::is_user(&line) {
                        self.editor.history.push(session::text(&line));
                    }
                    let set = session::kind(&line) == "well.set";
                    let blocks = self.view.push(line);
                    self.blocks.extend(blocks);
                    if set {
                        self.settings = session::settings(&self.view.sets).unwrap_or_default();
                    }
                }
                Event::Live(live) => self.live = live,
                Event::Inbox(queued) => self.queued = queued,
                Event::Runner(runner) => self.runner = runner,
            }
        }
        self.children.retain(|&pid| waitpid(Pid::from_raw(pid), WaitOptions::NOHANG).is_ok_and(|exit| exit.is_none()));
        if self.stopping.is_some() && self.stopping != self.runner {
            self.stopping = None;
            self.deliver();
        }
        self.mark();
        self.completer.update(&self.editor.text, self.editor.at);
    }

    fn repaint(&mut self) {
        let mut out = io::stdout();
        let _ = write!(out, "\x1b[2J\x1b[3J\x1b[H").and_then(|()| out.flush());
        self.screen = Screen::default();
        self.greet = self.greeting.is_some();
        self.printed = 0;
    }

    fn pending(&self) -> Vec<Block> {
        let mut blocks = self.view.pending(&self.live);
        let queued = self.texts().map(|(_, text)| text).chain(self.held.iter().map(String::as_str));
        blocks.extend(queued.map(|text| (Kind::Queued, text.to_owned())));
        blocks
    }

    fn tokens(&self) -> Option<String> {
        let Usage { input, output, cached, context } = self.view.usage?;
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

    fn usage(&self) -> Line {
        let mut line = Line::default();
        for c in self.tokens().unwrap_or_default().chars() {
            line.push(c.encode_utf8(&mut [0; 4]), colored(if c.is_ascii_digit() || c == '.' { ACCENT } else { GRAY }));
        }
        let sets = self.queued.iter().filter_map(|queued| match &queued.entry {
            Entry::Line { line } if session::kind(line) == "well.set" => Some(describe(line)),
            _ => None,
        });
        let sets: Vec<_> = sets.collect();
        match (sets.is_empty(), line.spans.is_empty()) {
            (true, _) => line,
            (false, empty) => line
                .and(if empty { "" } else { " · " }, colored(GRAY))
                .and(format!("next: {}", sets.join(", ")), colored(Color::Yellow)),
        }
    }

    fn activity(&self) -> String {
        let Some(live) = self.live.last() else { return "waiting".into() };
        let tool = if live.name.is_empty() { "a call" } else { live.name.as_str() };
        match live.kind {
            Stream::Thought => "thinking".into(),
            Stream::Agent => "writing".into(),
            Stream::Call => format!("writing {tool}"),
            Stream::Output => format!("running {tool}"),
        }
    }

    fn state(&self) -> Line {
        let activity = self.activity();
        match (self.stopping, self.runner) {
            (Some(_), _) => Line::new("stopping…", colored(Color::Yellow)),
            (None, Some(_)) if self.here() => {
                Line::new(format!("{} {activity}", transcript::spinner()), colored(ACCENT))
            }
            (None, Some(_)) => Line::new(format!("{activity} elsewhere"), colored(ACCENT)),
            (None, None) if self.view.state == State::Owed => Line::new("interrupted", colored(Color::Yellow)),
            (None, None) => Line::default(),
        }
    }

    fn model(&self) -> Line {
        let Settings { model, effort, .. } = &self.settings;
        let effort = effort.as_ref().map(|effort| format!(" {effort}"));
        Line::new(model.clone().unwrap_or_default(), Default::default()).and(effort.unwrap_or_default(), colored(GRAY))
    }

    fn greeting(&self, phrase: &str, width: usize) -> Vec<Line> {
        let gray = colored(GRAY);
        let commit = option_env!("WELL_COMMIT").map(|commit| format!(" {commit}"));
        let place = if self.session.is_some() { "session    " } else { "directory  " };
        let rows = [
            Line::new("well", colored(ACCENT).bold()).and(format!(" · {phrase}"), gray.italic()),
            Line::default(),
            Line::new("version    ", gray)
                .and(env!("CARGO_PKG_VERSION"), Default::default())
                .and(commit.unwrap_or_default(), gray),
            Line::new(place, gray).and(self.place(), Default::default()),
            Line::default(),
            Line::new("/ to run aliases · @ to mention a file · esc to stop", gray),
        ];
        let inner = rows.iter().map(Line::width).max().unwrap_or(0).min(width.saturating_sub(4));
        let edge = |left, right| Line::new(format!("{left}{}{right}", "─".repeat(inner + 2)), gray);
        let rows = rows.into_iter().map(|row| {
            let row = row.clip(inner);
            let pad = " ".repeat(inner - row.width());
            Line::new("│ ", gray).append(row).and(pad, Default::default()).and(" │", gray)
        });
        [edge('╭', '╮')].into_iter().chain(rows).chain([edge('╰', '╯')]).collect()
    }

    fn offers(&self, width: usize) -> Vec<Line> {
        let all = &self.completer.offers;
        let Some(chosen) = self.completer.chosen else { return vec![] };
        let first = (chosen + 1).saturating_sub(OFFERS);
        let shown = &all[first..all.len().min(first + OFFERS)];
        let widest = |part: fn(&Offer) -> &str| shown.iter().map(|offer| part(offer).width()).max().unwrap_or(0);
        let room = width.saturating_sub(widest(|offer| &offer.desc) + 4).max(width / 3);
        let pad = widest(|offer| &offer.label).min(room);
        let mut rows: Vec<_> = (first..)
            .zip(shown)
            .map(|(i, offer)| {
                let (mark, label, desc) = match chosen == i {
                    true => ("› ", colored(ACCENT).bold(), Default::default()),
                    false => ("  ", colored(ACCENT), colored(GRAY)),
                };
                let label = Line::new(&offer.label, label).clip(pad);
                let gap = " ".repeat(pad - label.width() + 2);
                let row = Line::new(mark, colored(ACCENT)).append(label).and(gap, desc).and(&offer.desc, desc);
                row.clip(width)
            })
            .collect();
        if all.len() > shown.len() {
            let note = format!("  {} of {}", first + shown.len(), all.len());
            rows.push(Line::new(note, colored(GRAY)));
        }
        rows
    }

    fn draw(&mut self) -> io::Result<()> {
        let width = screen::width();
        if width != self.width {
            self.width = width;
            self.repaint();
        }
        let mut fresh = match (mem::take(&mut self.greet), self.greeting) {
            (true, Some(phrase)) => self.greeting(phrase, width),
            _ => vec![],
        };
        fresh.extend(transcript::render(&self.blocks[self.printed..], width, self.full));
        self.printed = self.blocks.len();
        let mut rows = transcript::render(&self.pending(), width, self.full);
        rows.push(Line::default());
        let bar = Line::new("▌ ", colored(ACCENT));
        let (lines, (row, col)) = self.editor.layout(width - 2);
        let cursor = (rows.len() + row, 2 + col);
        if self.editor.text.is_empty() {
            rows.push(bar.and("message", colored(GRAY)));
        } else {
            rows.extend(lines.into_iter().map(|line| bar.clone().and(line, Default::default())));
        }
        let indent = Line::new("  ", Default::default());
        rows.extend(self.offers(width));
        rows.push(Line::default());
        let (usage, state) = (self.usage(), self.state());
        if usage.width() + state.width() > 0 {
            rows.push(indent.clone().append(Line::spread(usage, state, width - 2)));
        }
        let place = Line::new(self.place(), colored(GRAY));
        rows.push(indent.append(Line::spread(place, self.model(), width - 2)));
        self.screen.draw(&fresh, rows, Some(cursor))
    }
}

fn compact(n: u64) -> String {
    const UNITS: [(char, u64); 4] = [('k', 1_000), ('M', 1_000_000), ('B', 1_000_000_000), ('T', 1_000_000_000_000)];
    let Some(&(suffix, unit)) = UNITS.iter().rev().find(|&&(_, unit)| n >= unit - unit / 20_000) else {
        return n.to_string();
    };
    format!("{:.1}{suffix}", n as f64 / unit as f64)
}
