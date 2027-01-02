use crate::{
    clipboard,
    complete::{Completer, Offer},
    editor::Editor,
    screen::{self, Screen},
    term::{self, Input, Key, Keyboard, Mods},
    text::{ACCENT, Color, GRAY, Line, clean, colored},
    transcript,
    view::{Block, Kind, Status, Usage, View, describe},
};
use rustix::process::{Pid, Signal, WaitOptions, getpid, kill_process, waitpid};
use serde_json::Value;
use std::{
    env,
    io::{self, Write},
    mem,
    os::fd::AsFd,
    panic,
    path::{Path, PathBuf},
    process::{ExitCode, Stdio},
    sync::Arc,
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use unicode_width::UnicodeWidthStr;
use well::{
    Entry, Event, Follow, Invocation, Live, Queued, Result, Session, Stream, command, mention, process,
    session::{self, Settings, State},
};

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
    draft: Vec<Value>,
    children: Vec<i32>,
    quit: bool,
    editor: Editor,
    completer: Completer,
    invocation: Option<(String, Arc<Invocation>)>,
    follow: Option<Follow>,
    screen: Screen,
    width: usize,
    keyboard: Keyboard,
    greeting: Option<&'static str>,
    greet: bool,
    full: bool,
}

pub fn run(session: Option<Session>) -> Result<ExitCode> {
    process::trap();
    let hook = panic::take_hook();
    panic::set_hook(Box::new(move |info| {
        let _ = term::leave();
        hook(info);
    }));
    let dir = match &session {
        Some(session) => session.dir().into(),
        None => env::current_dir()?,
    };
    let mut tui = Tui::new(dir);
    term::enter()?;
    tui.show(session);
    let result = tui.run();
    if let Some((_, invocation)) = tui.invocation.take() {
        invocation.stop_and_wait();
    }
    tui.stop_children();
    tui.leave();
    term::leave()?;
    result.map(|()| ExitCode::SUCCESS)
}

impl Tui {
    fn new(dir: PathBuf) -> Tui {
        Tui {
            session: None,
            view: View::default(),
            settings: session::settings(&[]).unwrap_or_default(),
            blocks: vec![],
            printed: 0,
            live: vec![],
            queued: vec![],
            runner: None,
            draft: vec![],
            children: vec![],
            quit: false,
            editor: Editor::default(),
            completer: Completer::new(&dir),
            invocation: None,
            follow: None,
            screen: Screen::default(),
            width: screen::width(),
            keyboard: Keyboard::default(),
            greeting: None,
            greet: false,
            full: false,
            dir,
        }
    }

    fn show(&mut self, session: Option<Session>) {
        if let Some(session) = session {
            self.bind(session);
        }
        self.poll();
        if self.blocks.is_empty() {
            let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().subsec_nanos();
            self.greeting = Some(GREETINGS[nanos as usize % GREETINGS.len()]);
            self.greet = true;
        }
    }

    fn open(&mut self, session: Option<Session>) {
        self.leave();
        let dir = session.as_ref().map_or_else(|| self.dir.clone(), |session| session.dir().into());
        let typed = self.editor.take();
        let old = mem::replace(self, Tui::new(dir));
        (self.children, self.screen, self.keyboard, self.full) = (old.children, old.screen, old.keyboard, old.full);
        self.editor.set(typed);
        self.show(session);
    }

    fn bind(&mut self, session: Session) {
        match session.follow(0) {
            Ok(follow) => self.follow = Some(follow),
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
        }
        self.completer.session = Some(session.path.clone());
        self.session = Some(session);
    }

    fn run(&mut self) -> Result<()> {
        while !process::stopped() && !self.quit {
            self.settle();
            if self.quit {
                break;
            }
            self.poll();
            self.draw()?;
            let follow = self.follow.iter().flat_map(Follow::fds);
            process::wait(self.timeout(), &[io::stdin().as_fd()].into_iter().chain(follow).collect::<Vec<_>>())?;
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
        let spinner = (self.runner.is_some() || self.invocation.is_some()).then_some(Duration::from_millis(80));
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
        self.completer.give_up();
        self.poll();
        let held = self.view.finish();
        self.blocks.extend(held);
        let rest = transcript::render(&self.blocks[self.printed..], screen::width(), self.full, Some(&self.dir));
        let _ = self.screen.draw(&rest, vec![], None);
    }

    fn key(&mut self, key: Key, Mods { ctrl, alt, shift }: Mods) -> io::Result<bool> {
        let e = &mut self.editor;
        match key {
            Key::Enter if alt || shift => e.insert("\n"),
            Key::Char('j') if ctrl => e.insert("\n"),
            Key::Enter if self.completer.chosen.is_some() => self.accept(),
            Key::Enter => self.submit(),
            Key::Char('c') if ctrl && !e.text.is_empty() => _ = e.take(),
            Key::Char('c') if ctrl && (self.runner.is_some() || self.invocation.is_some()) => self.stop(),
            Key::Char('c') if ctrl => return Ok(true),
            Key::Char('d') if ctrl && e.text.is_empty() => return Ok(true),
            Key::Char('d') if ctrl => e.delete(e.at..e.right()),
            Key::Char('v') if ctrl => self.paste(),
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

    fn paste(&mut self) {
        let Some(image) = clipboard::image() else {
            return self.blocks.push((Kind::Error, "no image to paste".into()));
        };
        match well::upload("pasted.png", &image) {
            Ok(path) => {
                let e = &mut self.editor;
                let lead = if e.text[..e.at].ends_with(|c: char| !c.is_whitespace()) { " " } else { "" };
                e.insert(&format!("{lead}@{} ", mention::quote(&path.to_string_lossy())));
            }
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
        }
    }

    fn submit(&mut self) {
        let text = self.editor.text.trim().to_owned();
        if text.is_empty() {
            return;
        }
        let slash = command::split(&text).is_some();
        if slash && self.invocation.is_some() {
            self.blocks.push((Kind::Error, "a command is still running; esc stops it".into()));
            return;
        }
        self.editor.take();
        if slash {
            let session = self.session.as_ref().map(|session| session.path.clone());
            let invocation = Invocation::start(self.dir.clone(), session, text.clone());
            self.invocation = Some((text, invocation));
        } else {
            self.deliver(text);
        }
    }

    fn settle(&mut self) {
        let Some((text, invocation)) = &self.invocation else { return };
        let Some(end) = invocation.finished() else { return };
        let result = end.result.clone();
        let status = if result.is_ok() { Status::Passed } else { Status::Failed };
        self.blocks.push((Kind::Command(status), text.clone()));
        self.blocks.push((Kind::Said(status), invocation.tail(usize::MAX)));
        if result.is_err() && self.editor.text.is_empty() {
            self.editor.set(text.clone());
        }
        self.invocation = None;
        match result {
            Ok(effect) => {
                if let Err(error) = self.apply(effect) {
                    self.blocks.push((Kind::Error, error.to_string()));
                }
            }
            Err(error) => self.blocks.push((Kind::Said(Status::Failed), error)),
        }
    }

    fn apply(&mut self, effect: command::Effect) -> io::Result<()> {
        if let Some(path) = effect.open {
            let session = Some(path).filter(|path| !path.is_empty()).map(|path| Session::create(Path::new(&path)));
            self.open(session.transpose()?);
        }
        if self.session.is_none() {
            self.draft.extend(effect.inbox.into_iter().map(Entry::into_json));
            self.settings = session::settings(&self.draft).unwrap_or_default();
        } else if !effect.inbox.is_empty() {
            self.send(effect.inbox);
        }
        if let Some(input) = effect.input {
            let typed = self.editor.take();
            self.editor.set(if typed.is_empty() { input } else { format!("{}\n{input}", typed.trim_end()) });
        }
        if let Some(text) = effect.clipboard {
            clipboard::copy(&text)?;
        }
        self.quit |= effect.quit;
        Ok(())
    }

    fn accept(&mut self) {
        if let Some(offer) = self.completer.chosen() {
            self.editor.replace(offer.range.clone(), &offer.text);
        }
        if self.editor.text.starts_with('/') {
            self.submit();
        }
    }

    fn deliver(&mut self, text: String) {
        if self.session.is_none() {
            match Session::begin(&self.dir.join(".well"), &text) {
                Ok(session) => self.bind(session),
                Err(error) => return self.blocks.push((Kind::Error, error.to_string())),
            }
        }
        let sets = mem::take(&mut self.draft).into_iter().map(|line| Entry::Line { line });
        self.send(sets.chain([Entry::text(text)]));
    }

    fn send(&mut self, entries: impl IntoIterator<Item = Entry>) {
        let Some(session) = &self.session else { return };
        match entries.into_iter().try_for_each(|entry| session.send(&entry, None).map(drop)) {
            Ok(()) => self.start(),
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
        }
    }

    fn start(&mut self) {
        let Some(session) = &self.session else { return };
        match session.start(Stdio::null()) {
            Ok(child) => self.children.push(child.id() as i32),
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
        }
    }

    fn mark(&mut self) {
        let seen =
            |queued: &Queued| matches!(&queued.entry, Entry::Line { line } if session::kind(line) == "well.seen");
        if self.view.unread && self.runner.is_none() && self.view.state != State::Owed && !self.queued.iter().any(seen)
        {
            self.send([Entry::Line { line: serde_json::json!({"type": "well.seen"}) }]);
        }
    }

    fn stop(&mut self) {
        if let Some((_, invocation)) = &self.invocation {
            return invocation.stop();
        }
        let Some(session) = &self.session else { return };
        match session.stop() {
            Ok(true) if session.pending() => self.start(),
            Ok(_) => {}
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
        }
    }

    fn texts(&self) -> impl Iterator<Item = (&str, &str)> {
        self.queued.iter().filter_map(|queued| match &queued.entry {
            Entry::Message { text, .. } => Some((queued.name.as_str(), text.as_str())),
            Entry::Line { .. } => None,
        })
    }

    fn unqueue(&mut self) {
        let (Some(session), Some((name, _))) = (&self.session, self.texts().last()) else { return };
        match session.recall(name) {
            Ok(Some(Entry::Message { text, .. })) => self.editor.set(text),
            Ok(_) => {}
            Err(error) => self.blocks.push((Kind::Error, error.to_string())),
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
        let events = self.follow.as_mut().map_or(Ok(vec![]), Follow::poll).unwrap_or_else(|error| {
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
        blocks.extend(self.texts().map(|(_, text)| (Kind::Queued, text.to_owned())));
        if let Some((text, invocation)) = &self.invocation {
            blocks.push((Kind::Command(Status::Running), text.clone()));
            blocks.push((Kind::Said(Status::Running), invocation.tail(64 * 1024)));
        }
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
        let next = self.queued.iter().filter_map(|queued| match &queued.entry {
            Entry::Line { line } if session::kind(line) == "well.set" => Some(describe(line)),
            Entry::Line { line } if session::kind(line) == "well.compact" => Some("compact".into()),
            _ => None,
        });
        let next: Vec<_> = next.collect();
        match (next.is_empty(), line.spans.is_empty()) {
            (true, _) => line,
            (false, empty) => line
                .and(if empty { "" } else { " · " }, colored(GRAY))
                .and(format!("next: {}", next.join(", ")), colored(Color::Yellow)),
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
        if let Some((name, _)) = self.invocation.as_ref().and_then(|(text, _)| command::split(text)) {
            return Line::new(format!("{} running /{name}", transcript::spinner()), colored(ACCENT));
        }
        let activity = self.activity();
        let line = match self.runner {
            Some(_) if self.here() => Line::new(format!("{} {activity}", transcript::spinner()), colored(ACCENT)),
            Some(_) => Line::new(format!("{activity} elsewhere"), colored(ACCENT)),
            None if self.view.state == State::Owed => Line::new("interrupted", colored(Color::Yellow)),
            None => Line::default(),
        };
        let streamed: usize = self
            .live
            .iter()
            .filter(|live| live.kind != Stream::Output)
            .map(|live| live.name.len() + live.text.len())
            .sum();
        let approx = (streamed as u64).div_ceil(4);
        if approx > 0 && line.width() > 0 {
            line.and(format!(" · ~{} tokens", compact(approx)), colored(GRAY))
        } else {
            line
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
            Line::new("/ to run commands · @ to mention a file · esc to stop", gray),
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
        fresh.extend(transcript::render(&self.blocks[self.printed..], width, self.full, Some(&self.dir)));
        self.printed = self.blocks.len();
        let mut rows = transcript::render(&self.pending(), width, self.full, None);
        rows.push(Line::default());
        let indent = Line::new("  ", Default::default());
        let state = self.state();
        if state.width() > 0 {
            rows.push(indent.clone().append(state.clip(width.saturating_sub(2))));
            rows.push(Line::default());
        }
        let bar = Line::new("▌ ", colored(ACCENT));
        let (lines, (row, col)) = self.editor.layout(width - 2);
        let cursor = (rows.len() + row, 2 + col);
        if self.editor.text.is_empty() {
            rows.push(bar.and("message", colored(GRAY)));
        } else {
            rows.extend(lines.into_iter().map(|line| bar.clone().and(line, Default::default())));
        }
        rows.extend(self.offers(width));
        rows.push(Line::default());
        let usage = self.usage();
        if usage.width() > 0 {
            rows.push(indent.clone().append(usage.clip(width.saturating_sub(2))));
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
