use crate::{
    inbox::{Inbox, Queued},
    runner::{self, Note},
    session::{self, Change, Tail},
    watch::{Bell, Watch},
};
use serde_json::Value;
use std::{
    io::{self, Read},
    mem,
    os::{
        fd::{AsFd, BorrowedFd},
        unix::net::UnixStream,
    },
    path::{Path, PathBuf},
    time::Duration,
};
use well_view::Live;

#[derive(Debug)]
pub enum Event {
    Reset,
    Line(u64, Value),
    Live(Vec<Live>),
    Inbox(Vec<Queued>),
    Runner(Option<i32>),
}

struct Viewer {
    pid: i32,
    stream: UnixStream,
    pending: Vec<u8>,
}

#[derive(Default)]
struct Shown {
    live: Option<Vec<Live>>,
    queued: Option<Vec<Queued>>,
    runner: Option<Option<i32>>,
}

struct Bound {
    path: PathBuf,
    tail: Tail,
    inbox: Inbox,
    viewer: Option<Viewer>,
    live: Vec<Live>,
    stepping: Vec<String>,
    shown: Shown,
}

impl Bound {
    fn connect(&mut self) {
        self.live.clear();
        self.viewer = runner::connect(&self.path)
            .filter(|(_, stream)| stream.set_nonblocking(true).is_ok())
            .map(|(pid, stream)| Viewer { pid, stream, pending: vec![] });
    }

    fn listen(&mut self) {
        let Some(viewer) = &mut self.viewer else { return };
        let mut buf = [0; 8192];
        let ended = loop {
            match viewer.stream.read(&mut buf) {
                Ok(0) => break true,
                Ok(n) => viewer.pending.extend_from_slice(&buf[..n]),
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => break false,
                Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                Err(_) => break true,
            }
        };
        while let Some(end) = viewer.pending.iter().position(|&b| b == b'\n') {
            let line: Vec<_> = viewer.pending.drain(..=end).collect();
            if let Ok(note) = serde_json::from_slice::<Note>(&line) {
                note.apply(&mut self.live);
            }
        }
        if ended {
            self.connect();
        }
    }
}

pub struct Follow {
    watch: Watch,
    bound: Option<Bound>,
}

impl Follow {
    pub fn new() -> io::Result<Self> {
        Ok(Follow { watch: Watch::new()?, bound: None })
    }

    pub fn of(path: &Path, from: u64) -> io::Result<Self> {
        let mut follow = Follow::new()?;
        follow.bind(path, from);
        Ok(follow)
    }

    pub fn bind(&mut self, path: &Path, from: u64) {
        self.watch.watch(path);
        let (tail, inbox) = (Tail::new(path, from), Inbox::of(path));
        self.bound = Some(Bound {
            path: path.into(),
            tail,
            inbox,
            viewer: None,
            live: vec![],
            stepping: vec![],
            shown: Shown::default(),
        });
    }

    pub fn bell(&self) -> Bell {
        self.watch.bell()
    }

    pub fn poll(&mut self) -> io::Result<Vec<Event>> {
        let Some(bound) = &mut self.bound else { return Ok(vec![]) };
        let dirty = self.watch.take();
        let mut events = vec![];
        // A socket appears a moment before it accepts, and its runner then touches the session.
        if bound.viewer.is_none() && dirty.any() {
            bound.connect();
        }
        // Before the file, so whatever the runner cleared or took from the inbox is already there to read.
        bound.listen();
        let queued = dirty.inbox.then(|| bound.inbox.queued());
        let changes = if dirty.file { bound.tail.read()? } else { vec![] };
        for change in changes {
            match change {
                Change::Reset => {
                    bound.stepping.clear();
                    events.push(Event::Reset);
                }
                Change::Line(end, line) => {
                    let Some(line) = session::parse(&line) else { continue };
                    match session::kind(&line) {
                        "well.step" => {
                            let stepping = mem::take(&mut bound.stepping);
                            bound.live.retain(|live| !stepping.contains(&live.id));
                        }
                        _ => bound.stepping.extend(session::id(&line).map(Into::into)),
                    }
                    events.push(Event::Line(end, line));
                }
            }
        }
        let runner = bound.viewer.as_ref().map(|viewer| viewer.pid);
        let shown = &mut bound.shown;
        if shown.runner != Some(runner) {
            shown.runner = Some(runner);
            events.push(Event::Runner(runner));
        }
        if shown.live.as_ref() != Some(&bound.live) {
            shown.live = Some(bound.live.clone());
            events.push(Event::Live(bound.live.clone()));
        }
        if queued.is_some() && shown.queued != queued {
            shown.queued = queued.clone();
            events.extend(queued.map(Event::Inbox));
        }
        Ok(events)
    }

    pub fn wait(&mut self, timeout: Option<Duration>, also: &[BorrowedFd]) -> io::Result<()> {
        let viewer = self.bound.as_ref().and_then(|bound| bound.viewer.as_ref()).map(|viewer| viewer.stream.as_fd());
        let fds: Vec<_> = also.iter().copied().chain(viewer).collect();
        self.watch.wait(timeout, &fds)
    }
}
