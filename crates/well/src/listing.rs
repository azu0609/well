use crate::{Summary, runner, state, summary};
use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    fs::inotify::{self, CreateFlags, ReadFlags, WatchFlags},
    io::Errno,
};
use std::{
    cmp::Reverse,
    collections::HashMap,
    ffi::OsStr,
    fs::{self, DirBuilder},
    io,
    mem::MaybeUninit,
    os::{
        fd::OwnedFd,
        unix::{ffi::OsStrExt, fs::DirBuilderExt},
    },
    path::{Path, PathBuf},
    time::Duration,
};

const DIR: WatchFlags = WatchFlags::CREATE
    .union(WatchFlags::MOVED_TO)
    .union(WatchFlags::MOVED_FROM)
    .union(WatchFlags::DELETE)
    .union(WatchFlags::ONLYDIR);
const FILE: WatchFlags =
    WatchFlags::MODIFY.union(WatchFlags::ATTRIB).union(WatchFlags::MOVE_SELF).union(WatchFlags::DELETE_SELF);

pub enum Listed {
    Session(Summary),
    Gone(PathBuf),
}

pub struct Listing {
    inotify: OwnedFd,
    root: PathBuf,
    runners: i32,
    dirs: HashMap<i32, PathBuf>,
    files: HashMap<i32, PathBuf>,
    known: HashMap<PathBuf, Summary>,
}

impl Listing {
    pub fn new() -> io::Result<Listing> {
        let inotify = inotify::init(CreateFlags::NONBLOCK | CreateFlags::CLOEXEC)?;
        let root = state("well", Path::new("/"));
        for dir in [&root, &runner::dir()] {
            DirBuilder::new().recursive(true).mode(0o700).create(dir)?;
        }
        let runners = inotify::add_watch(&inotify, runner::dir(), DIR)?;
        let mut listing =
            Listing { inotify, root, runners, dirs: HashMap::new(), files: HashMap::new(), known: HashMap::new() };
        listing.look(&listing.root.clone(), &mut vec![]);
        Ok(listing)
    }

    pub fn sessions(&self) -> Vec<&Summary> {
        let mut sessions: Vec<_> = self.known.values().collect();
        sessions.sort_by_key(|summary| Reverse(summary.mtime));
        sessions
    }

    pub fn wait(&mut self, timeout: Duration) -> io::Result<Vec<Listed>> {
        let timeout = Timespec { tv_sec: timeout.as_secs() as _, tv_nsec: timeout.subsec_nanos() as _ };
        match poll(&mut [PollFd::new(&self.inotify, PollFlags::IN)], Some(&timeout)) {
            Ok(_) | Err(Errno::INTR) => {}
            Err(error) => return Err(error.into()),
        }
        let mut changed = vec![];
        let mut buf = [MaybeUninit::uninit(); 4096];
        let mut events = inotify::Reader::new(&self.inotify, &mut buf);
        while let Ok(event) = events.next() {
            if event.events().contains(ReadFlags::QUEUE_OVERFLOW) {
                return Err(io::Error::other("too many changes at once"));
            }
            if event.events().contains(ReadFlags::IGNORED) {
                self.dirs.remove(&event.wd());
                self.files.remove(&event.wd());
                continue;
            }
            let name = event.file_name().map(|name| OsStr::from_bytes(name.to_bytes()));
            let inbox = match (event.wd(), name) {
                (wd, Some(name)) if wd == self.runners => {
                    let mut known = self.known.keys();
                    known.find(|path| runner::socket(path).file_name() == Some(name)).map(|path| state("well", path))
                }
                (wd, Some(name)) => self.dirs.get(&wd).map(|dir| dir.join(name)),
                (wd, None) => self.files.get(&wd).map(|path| state("well", path)),
            };
            changed.extend(inbox);
        }
        changed.sort();
        changed.dedup();
        let mut changes = vec![];
        for inbox in changed {
            self.look(&inbox, &mut changes);
        }
        Ok(changes)
    }

    fn look(&mut self, inbox: &Path, changes: &mut Vec<Listed>) {
        let path = Path::new("/").join(inbox.strip_prefix(&self.root).unwrap());
        if let Some(summary) = inbox.is_dir().then(|| summary(path.clone())).flatten() {
            if let Ok(wd) = inotify::add_watch(&self.inotify, &path, FILE) {
                self.files.insert(wd, path.clone());
            }
            if self.known.get(&path) != Some(&summary) {
                self.known.insert(path, summary.clone());
                changes.push(Listed::Session(summary));
            }
            return;
        }
        if self.known.remove(&path).is_some() {
            changes.push(Listed::Gone(path.clone()));
        }
        let Ok(wd) = inotify::add_watch(&self.inotify, inbox, DIR) else { return self.forget(inbox, &path, changes) };
        self.dirs.insert(wd, inbox.into());
        for entry in fs::read_dir(inbox).into_iter().flatten().flatten() {
            if entry.file_type().is_ok_and(|kind| kind.is_dir()) {
                self.look(&entry.path(), changes);
            }
        }
    }

    fn forget(&mut self, inbox: &Path, path: &Path, changes: &mut Vec<Listed>) {
        self.dirs.retain(|_, dir| !dir.starts_with(inbox));
        for (wd, _) in self.files.extract_if(|_, file| file.starts_with(path)) {
            let _ = inotify::remove_watch(&self.inotify, wd);
        }
        changes.extend(self.known.extract_if(|known, _| known.starts_with(path)).map(|(path, _)| Listed::Gone(path)));
    }
}
