use crate::inbox::Inbox;
use libc::{
    IN_ACCESS, IN_ATTRIB, IN_CLOEXEC, IN_CLOSE_WRITE, IN_CREATE, IN_DELETE, IN_MODIFY, IN_MOVED_FROM, IN_MOVED_TO,
    IN_NONBLOCK, IN_OPEN,
};
use std::{
    ffi::CString,
    fs::DirBuilder,
    io,
    os::{
        fd::{AsRawFd, FromRawFd, OwnedFd, RawFd},
        unix::{ffi::OsStrExt, fs::DirBuilderExt},
    },
    path::{Path, PathBuf},
    sync::Arc,
    time::{Duration, Instant},
};

const FILE: u32 = IN_MODIFY | IN_ACCESS | IN_OPEN | IN_CLOSE_WRITE | IN_ATTRIB;
const ENTRIES: u32 = IN_CREATE | IN_MOVED_TO | IN_MOVED_FROM | IN_DELETE | IN_MODIFY | IN_CLOSE_WRITE;
const NAMES: u32 = IN_CREATE | IN_MOVED_TO | IN_MOVED_FROM | IN_DELETE;
const FALLBACK: Duration = Duration::from_millis(250);

#[derive(Clone)]
pub struct Bell(Arc<OwnedFd>);

impl Bell {
    pub fn fd(&self) -> RawFd {
        self.0.as_raw_fd()
    }

    pub fn ring(&self) {
        ring(self.fd());
    }
}

pub fn ring(fd: RawFd) {
    unsafe {
        libc::write(fd, [1u8].as_ptr().cast(), 1);
    }
}

fn drain(fd: RawFd, mut each: impl FnMut(&[u8])) {
    let mut buf = [0u8; 4096];
    loop {
        let n = unsafe { libc::read(fd, buf.as_mut_ptr().cast(), buf.len()) };
        if n <= 0 {
            break;
        }
        each(&buf[..n as usize]);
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
        let mut pipe = [0; 2];
        if unsafe { libc::pipe2(pipe.as_mut_ptr(), libc::O_NONBLOCK | libc::O_CLOEXEC) } < 0 {
            return Err(io::Error::last_os_error());
        }
        let [bell, ringer] = pipe.map(|fd| unsafe { OwnedFd::from_raw_fd(fd) });
        let inotify = unsafe { libc::inotify_init1(IN_NONBLOCK | IN_CLOEXEC) };
        let inotify = (inotify >= 0).then(|| unsafe { OwnedFd::from_raw_fd(inotify) });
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

    fn add(&self, path: &Path, mask: u32) -> i32 {
        let (Some(inotify), Ok(path)) = (&self.inotify, CString::new(path.as_os_str().as_bytes())) else { return -1 };
        unsafe { libc::inotify_add_watch(inotify.as_raw_fd(), path.as_ptr(), mask) }
    }

    pub fn bell(&self) -> Bell {
        self.ringer.clone()
    }

    pub fn wait(&mut self, timeout: Option<Duration>, also: &[RawFd]) -> io::Result<()> {
        let deadline = timeout.map(|timeout| Instant::now() + timeout);
        loop {
            let mut left = deadline.map(|deadline| deadline.saturating_duration_since(Instant::now()));
            if self.inotify.is_none() {
                left = Some(left.map_or(FALLBACK, |left| left.min(FALLBACK)));
            }
            let inotify = self.inotify.as_ref().map(AsRawFd::as_raw_fd);
            let fds = [Some(self.bell.as_raw_fd()), inotify].into_iter().flatten().chain(also.iter().copied());
            let mut fds: Vec<_> = fds.map(|fd| libc::pollfd { fd, events: libc::POLLIN, revents: 0 }).collect();
            let ms = left.map_or(-1, |left| left.as_nanos().div_ceil(1_000_000).min(i32::MAX as u128) as i32);
            match unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as _, ms) } {
                0 => return Ok(()),
                n if n < 0 => {
                    let error = io::Error::last_os_error();
                    return if error.kind() == io::ErrorKind::Interrupted { Ok(()) } else { Err(error) };
                }
                _ => {}
            }
            drain(self.bell.as_raw_fd(), |_| {});
            let other = fds.iter().any(|poll| poll.revents != 0 && Some(poll.fd) != inotify);
            if self.relevant() || other {
                return Ok(());
            }
        }
    }

    fn relevant(&mut self) -> bool {
        let (Some(inotify), Some(session)) = (&self.inotify, &self.session) else { return false };
        let name = session.file_name().unwrap().as_bytes();
        let (mut relevant, mut replaced) = (false, false);
        drain(inotify.as_raw_fd(), |mut events| {
            while events.len() >= 16 {
                let wd = i32::from_ne_bytes(events[..4].try_into().unwrap());
                let len = u32::from_ne_bytes(events[12..16].try_into().unwrap()) as usize;
                let entry = &events[16..16 + len];
                let entry = &entry[..entry.iter().position(|&b| b == 0).unwrap_or(len)];
                if wd != self.parent {
                    relevant = true;
                } else if entry == name {
                    (relevant, replaced) = (true, true);
                }
                events = &events[16 + len..];
            }
        });
        if replaced {
            self.add(&session.clone(), FILE);
        }
        relevant
    }
}
