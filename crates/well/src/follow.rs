use crate::{
    inbox::{Inbox, Queued},
    runner::{self, Note},
    session::{self, Change, Tail},
};
use rustix::fs::inotify::{self, CreateFlags, WatchFlags};
use serde_json::Value;
use std::{
    fs::DirBuilder,
    io::{self, Read},
    mem,
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::{fs::DirBuilderExt, net::UnixStream},
    },
    path::{Path, PathBuf},
};
use well_view::Live;

const CHANGES: WatchFlags = WatchFlags::CREATE
    .union(WatchFlags::MOVED_TO)
    .union(WatchFlags::MOVED_FROM)
    .union(WatchFlags::DELETE)
    .union(WatchFlags::MODIFY);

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

pub struct Follow {
    inotify: OwnedFd,
    path: PathBuf,
    tail: Tail,
    inbox: Inbox,
    viewer: Option<Viewer>,
    live: Vec<Live>,
    stepping: Vec<String>,
    shown: Shown,
}

impl Follow {
    pub fn new(path: &Path, from: u64) -> io::Result<Self> {
        let inotify = inotify::init(CreateFlags::NONBLOCK | CreateFlags::CLOEXEC)?;
        let inbox = Inbox::of(path);
        let _ = inbox.create();
        let runners = runner::dir();
        let _ = DirBuilder::new().recursive(true).mode(0o700).create(&runners);
        for dir in [path.parent().unwrap(), &inbox.dir.join("new"), &inbox.dir.join("cur"), &runners] {
            let _ = inotify::add_watch(&inotify, dir, CHANGES);
        }
        Ok(Follow {
            inotify,
            path: path.into(),
            tail: Tail::new(path, from),
            inbox,
            viewer: None,
            live: vec![],
            stepping: vec![],
            shown: Shown::default(),
        })
    }

    pub fn fds(&self) -> Vec<BorrowedFd<'_>> {
        [self.inotify.as_fd()].into_iter().chain(self.viewer.as_ref().map(|viewer| viewer.stream.as_fd())).collect()
    }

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

    pub fn poll(&mut self) -> io::Result<Vec<Event>> {
        while rustix::io::read(&self.inotify, &mut [0; 4096]).is_ok_and(|n| n > 0) {}
        let mut events = vec![];
        if self.viewer.is_none() {
            self.connect();
        }
        // Before the file, so whatever the runner cleared or took from the inbox is already there to read.
        self.listen();
        let queued = self.inbox.queued();
        for change in self.tail.read()? {
            match change {
                Change::Reset => {
                    self.stepping.clear();
                    events.push(Event::Reset);
                }
                Change::Line(end, line) => {
                    let Some(line) = session::parse(&line) else { continue };
                    match session::kind(&line) {
                        "well.step" => {
                            let stepping = mem::take(&mut self.stepping);
                            self.live.retain(|live| !stepping.contains(&live.id));
                        }
                        _ => self.stepping.extend(session::id(&line).map(Into::into)),
                    }
                    events.push(Event::Line(end, line));
                }
            }
        }
        let runner = self.viewer.as_ref().map(|viewer| viewer.pid);
        let shown = &mut self.shown;
        if shown.runner != Some(runner) {
            shown.runner = Some(runner);
            events.push(Event::Runner(runner));
        }
        if shown.live.as_ref() != Some(&self.live) {
            shown.live = Some(self.live.clone());
            events.push(Event::Live(self.live.clone()));
        }
        if shown.queued.as_ref() != Some(&queued) {
            events.push(Event::Inbox(queued.clone()));
            shown.queued = Some(queued);
        }
        Ok(events)
    }
}
