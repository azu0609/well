use crate::{inbox::Inbox, runner};
use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    fs::inotify::{self, CreateFlags, ReadFlags, WatchFlags},
    io::Errno,
    pipe::{PipeFlags, pipe_with},
};
use std::{
    ffi::OsString,
    fs::DirBuilder,
    io,
    mem::MaybeUninit,
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::{ffi::OsStrExt, fs::DirBuilderExt},
    },
    path::{Path, PathBuf},
    sync::Arc,
    time::Duration,
};

const NAMES: WatchFlags =
    WatchFlags::CREATE.union(WatchFlags::MOVED_TO).union(WatchFlags::MOVED_FROM).union(WatchFlags::DELETE);

#[derive(Clone)]
pub struct Bell(Arc<OwnedFd>);

impl Bell {
    pub fn ring(&self) {
        let _ = rustix::io::write(&*self.0, &[1]);
    }
}

#[derive(Clone, Copy, Default)]
pub struct Dirty {
    pub file: bool,
    pub inbox: bool,
    pub runner: bool,
}

impl Dirty {
    const ALL: Dirty = Dirty { file: true, inbox: true, runner: true };

    pub fn any(self) -> bool {
        self.file || self.inbox || self.runner
    }
}

#[derive(Default)]
struct Watched {
    session: PathBuf,
    socket: OsString,
    file: i32,
    parent: i32,
    inbox: [i32; 2],
    runners: i32,
}

pub struct Watch {
    inotify: OwnedFd,
    watched: Option<Watched>,
    dirty: Dirty,
    bell: OwnedFd,
    ringer: Bell,
}

impl Watch {
    pub fn new() -> io::Result<Self> {
        let (bell, ringer) = pipe_with(PipeFlags::NONBLOCK | PipeFlags::CLOEXEC)?;
        let inotify = inotify::init(CreateFlags::NONBLOCK | CreateFlags::CLOEXEC)?;
        Ok(Watch { inotify, watched: None, dirty: Dirty::default(), bell, ringer: Bell(Arc::new(ringer)) })
    }

    pub fn watch(&mut self, session: &Path) {
        let inbox = Inbox::of(session);
        let runners = runner::dir();
        let _ = DirBuilder::new().recursive(true).mode(0o700).create(&runners);
        self.watched = Some(Watched {
            session: session.into(),
            socket: runner::socket(session).file_name().unwrap().into(),
            file: self.add(session, WatchFlags::MODIFY),
            parent: self.add(session.parent().unwrap(), NAMES),
            inbox: ["new", "cur"].map(|sub| self.add(&inbox.dir.join(sub), NAMES)),
            runners: self.add(&runners, NAMES),
        });
        self.dirty = Dirty::ALL;
    }

    fn add(&self, path: &Path, mask: WatchFlags) -> i32 {
        inotify::add_watch(&self.inotify, path, mask).unwrap_or(-1)
    }

    pub fn bell(&self) -> Bell {
        self.ringer.clone()
    }

    pub fn take(&mut self) -> Dirty {
        std::mem::take(&mut self.dirty)
    }

    pub fn wait(&mut self, timeout: Option<Duration>, also: &[BorrowedFd]) -> io::Result<()> {
        let timeout = timeout.map(|left| Timespec { tv_sec: left.as_secs() as _, tv_nsec: left.subsec_nanos() as _ });
        loop {
            let fds = [self.bell.as_fd(), self.inotify.as_fd()].into_iter().chain(also.iter().copied());
            let mut fds: Vec<_> = fds.map(|fd| PollFd::from_borrowed_fd(fd, PollFlags::IN)).collect();
            match poll(&mut fds, timeout.as_ref()) {
                Ok(0) | Err(Errno::INTR) => return Ok(()),
                Err(error) => return Err(error.into()),
                Ok(_) => {}
            }
            let rung = !fds[0].revents().is_empty();
            let other = fds[2..].iter().any(|fd| !fd.revents().is_empty());
            while rustix::io::read(&self.bell, &mut [0; 64]).is_ok_and(|n| n > 0) {}
            self.read();
            if rung || other || self.dirty.any() {
                return Ok(());
            }
        }
    }

    fn read(&mut self) {
        let Some(watched) = &mut self.watched else { return };
        let session = watched.session.file_name().unwrap().as_bytes();
        let mut replaced = false;
        let mut buf = [MaybeUninit::uninit(); 4096];
        let mut events = inotify::Reader::new(&self.inotify, &mut buf);
        while let Ok(event) = events.next() {
            if event.events().contains(ReadFlags::QUEUE_OVERFLOW) {
                self.dirty = Dirty::ALL;
                continue;
            }
            let named = |name: &[u8]| event.file_name().is_some_and(|entry| entry.to_bytes() == name);
            let wd = event.wd();
            if wd == watched.file || wd == watched.parent && named(session) {
                self.dirty.file = true;
                replaced |= wd == watched.parent;
            } else if watched.inbox.contains(&wd) {
                self.dirty.inbox = true;
            } else if wd == watched.runners && named(watched.socket.as_bytes()) {
                self.dirty.runner = true;
            }
        }
        if replaced {
            watched.file = inotify::add_watch(&self.inotify, &watched.session, WatchFlags::MODIFY).unwrap_or(-1);
        }
    }
}
