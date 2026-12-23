use crate::{Summary, icon, links, runner, summary};
use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    fs::inotify::{self, CreateFlags, ReadFlags, WatchFlags},
    io::Errno,
};
use std::{
    cmp::Reverse,
    collections::HashMap,
    ffi::{OsStr, OsString},
    fs::{self, DirBuilder},
    io,
    mem::MaybeUninit,
    os::{
        fd::OwnedFd,
        unix::{ffi::OsStrExt, fs::DirBuilderExt},
    },
    path::PathBuf,
    time::Duration,
};

const DIR: WatchFlags = WatchFlags::CREATE
    .union(WatchFlags::MOVED_TO)
    .union(WatchFlags::MOVED_FROM)
    .union(WatchFlags::DELETE)
    .union(WatchFlags::ONLYDIR);
const FILE: WatchFlags =
    WatchFlags::MODIFY.union(WatchFlags::ATTRIB).union(WatchFlags::MOVE_SELF).union(WatchFlags::DELETE_SELF);
const WELL: WatchFlags = WatchFlags::CLOSE_WRITE
    .union(WatchFlags::MOVED_TO)
    .union(WatchFlags::MOVED_FROM)
    .union(WatchFlags::DELETE)
    .union(WatchFlags::ONLYDIR);

pub enum Listed {
    Session(Summary),
    Gone(PathBuf),
}

pub struct Listing {
    inotify: OwnedFd,
    files: HashMap<i32, OsString>,
    wells: HashMap<i32, PathBuf>,
    known: HashMap<OsString, Summary>,
}

impl Listing {
    pub fn new() -> io::Result<Listing> {
        let inotify = inotify::init(CreateFlags::NONBLOCK | CreateFlags::CLOEXEC)?;
        // Links and sockets are both named by the session's hash, so an event in either names the session.
        for dir in [links(), runner::dir()] {
            DirBuilder::new().recursive(true).mode(0o700).create(&dir)?;
            inotify::add_watch(&inotify, &dir, DIR)?;
        }
        let mut listing = Listing { inotify, files: HashMap::new(), wells: HashMap::new(), known: HashMap::new() };
        for link in fs::read_dir(links())?.flatten() {
            listing.look(&link.file_name(), &mut vec![]);
        }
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
                self.files.remove(&event.wd());
                self.wells.remove(&event.wd());
                continue;
            }
            let name = event.file_name().map(|name| OsStr::from_bytes(name.to_bytes()));
            match (self.wells.get(&event.wd()), name) {
                (Some(well), Some(name)) if name == icon::FILE => {
                    let here = self.known.iter().filter(|(_, summary)| icon::beside(&summary.path) == *well);
                    changed.extend(here.map(|(key, _)| key.clone()));
                }
                (Some(_), _) => {}
                (None, Some(name)) => changed.push(name.into()),
                (None, None) => changed.extend(self.files.get(&event.wd()).cloned()),
            }
        }
        changed.sort();
        changed.dedup();
        let mut changes = vec![];
        for key in changed {
            self.look(&key, &mut changes);
        }
        Ok(changes)
    }

    fn look(&mut self, key: &OsStr, changes: &mut Vec<Listed>) {
        let path = fs::read_link(links().join(key)).ok();
        let Some(summary) = path.and_then(|path| summary(path, self.known.get(key))) else {
            for (wd, _) in self.files.extract_if(|_, file| file == key) {
                let _ = inotify::remove_watch(&self.inotify, wd);
            }
            return changes.extend(self.known.remove(key).map(|gone| Listed::Gone(gone.path)));
        };
        if let Ok(wd) = inotify::add_watch(&self.inotify, &summary.path, FILE) {
            self.files.insert(wd, key.into());
        }
        let well = icon::beside(&summary.path);
        if let Ok(wd) = inotify::add_watch(&self.inotify, &well, WELL) {
            self.wells.insert(wd, well);
        }
        if self.known.get(key) != Some(&summary) {
            self.known.insert(key.into(), summary.clone());
            changes.push(Listed::Session(summary));
        }
    }
}
