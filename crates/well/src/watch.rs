use crate::inbox::Inbox;
use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    fs::inotify::{self, CreateFlags, WatchFlags},
    io::Errno,
    pipe::{PipeFlags, pipe_with},
};
use std::{
    fs::DirBuilder,
    io,
    mem::MaybeUninit,
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::{ffi::OsStrExt, fs::DirBuilderExt},
    },
    path::{Path, PathBuf},
    sync::Arc,
    time::{Duration, Instant},
};

const FILE: WatchFlags = WatchFlags::MODIFY
    .union(WatchFlags::ACCESS)
    .union(WatchFlags::OPEN)
    .union(WatchFlags::CLOSE_WRITE)
    .union(WatchFlags::ATTRIB);
const NAMES: WatchFlags =
    WatchFlags::CREATE.union(WatchFlags::MOVED_TO).union(WatchFlags::MOVED_FROM).union(WatchFlags::DELETE);
const ENTRIES: WatchFlags = NAMES.union(WatchFlags::MODIFY).union(WatchFlags::CLOSE_WRITE);
const FALLBACK: Duration = Duration::from_millis(250);

#[derive(Clone)]
pub struct Bell(Arc<OwnedFd>);

impl Bell {
    pub fn ring(&self) {
        let _ = rustix::io::write(&*self.0, &[1]);
    }
}

pub struct Watch {
    inotify: Option<OwnedFd>,
    session: Option<PathBuf>,
    parent: i32,
    bell: OwnedFd,
    ringer: Bell,
}

impl Watch {
    pub fn new() -> io::Result<Self> {
        let (bell, ringer) = pipe_with(PipeFlags::NONBLOCK | PipeFlags::CLOEXEC)?;
        let inotify = inotify::init(CreateFlags::NONBLOCK | CreateFlags::CLOEXEC).ok();
        Ok(Watch { inotify, session: None, parent: -1, bell, ringer: Bell(Arc::new(ringer)) })
    }

    pub fn watch(&mut self, session: &Path) {
        self.session = Some(session.into());
        self.parent = self.add(session.parent().unwrap(), NAMES);
        self.add(session, FILE);
        let inbox = Inbox::of(session);
        for sub in ["new", "cur"] {
            self.add(&inbox.dir.join(sub), ENTRIES);
        }
        let runners = crate::runner::dir();
        let _ = DirBuilder::new().recursive(true).mode(0o700).create(&runners);
        self.add(&runners, NAMES);
    }

    fn add(&self, path: &Path, mask: WatchFlags) -> i32 {
        let Some(inotify) = &self.inotify else { return -1 };
        inotify::add_watch(inotify, path, mask).unwrap_or(-1)
    }

    pub fn bell(&self) -> Bell {
        self.ringer.clone()
    }

    pub fn wait(&mut self, timeout: Option<Duration>, also: &[BorrowedFd]) -> io::Result<()> {
        let deadline = timeout.map(|timeout| Instant::now() + timeout);
        loop {
            let mut left = deadline.map(|deadline| deadline.saturating_duration_since(Instant::now()));
            if self.inotify.is_none() {
                left = Some(left.map_or(FALLBACK, |left| left.min(FALLBACK)));
            }
            let left = left.map(|left| Timespec { tv_sec: left.as_secs() as _, tv_nsec: left.subsec_nanos() as _ });
            let inotify = self.inotify.as_ref().map(AsFd::as_fd);
            let fds = [self.bell.as_fd()].into_iter().chain(also.iter().copied()).chain(inotify);
            let mut fds: Vec<_> = fds.map(|fd| PollFd::from_borrowed_fd(fd, PollFlags::IN)).collect();
            match poll(&mut fds, left.as_ref()) {
                Ok(0) | Err(Errno::INTR) => return Ok(()),
                Err(error) => return Err(error.into()),
                Ok(_) => {}
            }
            let other = fds[..1 + also.len()].iter().any(|fd| !fd.revents().is_empty());
            while rustix::io::read(&self.bell, &mut [0; 64]).is_ok_and(|n| n > 0) {}
            if self.relevant() || other {
                return Ok(());
            }
        }
    }

    fn relevant(&mut self) -> bool {
        let (Some(inotify), Some(session)) = (&self.inotify, &self.session) else { return false };
        let name = session.file_name().unwrap().as_bytes();
        let (mut relevant, mut replaced) = (false, false);
        let mut buf = [MaybeUninit::uninit(); 4096];
        let mut events = inotify::Reader::new(inotify, &mut buf);
        while let Ok(event) = events.next() {
            if event.wd() != self.parent {
                relevant = true;
            } else if event.file_name().is_some_and(|entry| entry.to_bytes() == name) {
                (relevant, replaced) = (true, true);
            }
        }
        if replaced {
            self.add(session, FILE);
        }
        relevant
    }
}
