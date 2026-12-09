use crate::process;
use rustix::net::{self, Shutdown, sockopt};
use serde::{Deserialize, Serialize};
use std::{
    fs::{self, DirBuilder},
    io::{self, Write},
    os::unix::{
        fs::DirBuilderExt,
        net::{UnixListener, UnixStream},
    },
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
    thread,
};

#[derive(Serialize, Deserialize, Clone, Copy, PartialEq, Eq, Debug)]
#[serde(rename_all = "lowercase")]
pub enum Kind {
    Thought,
    Agent,
    Call,
    Output,
}

#[derive(Serialize, Deserialize, Clone, PartialEq, Eq, Debug)]
pub struct Live {
    pub kind: Kind,
    pub id: String,
    pub text: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Note {
    Start(Live),
    Push(String),
    Clear,
}

impl Note {
    pub fn apply(self, live: &mut Vec<Live>) {
        match self {
            Note::Start(item) => live.push(item),
            Note::Push(text) => {
                if let Some(item) = live.last_mut() {
                    item.text += &text;
                }
            }
            Note::Clear => live.clear(),
        }
    }
}

pub fn dir() -> PathBuf {
    crate::xdg("XDG_RUNTIME_DIR", ".cache").join("well")
}

fn fnv(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325, |hash, &b| (hash ^ b as u64).wrapping_mul(0x100000001b3))
}

pub fn socket(session: &Path) -> PathBuf {
    dir().join(format!("{:016x}", fnv(session.as_os_str().as_encoded_bytes())))
}

pub fn connect(session: &Path) -> Option<(i32, UnixStream)> {
    let stream = UnixStream::connect(socket(session)).ok()?;
    let pid = sockopt::socket_peercred(&stream).ok()?.pid;
    Some((pid.as_raw_nonzero().get(), stream))
}

pub fn find(session: &Path) -> Option<i32> {
    connect(session).map(|(pid, _)| pid)
}

pub fn stop(session: &Path) -> io::Result<bool> {
    let Some((pid, stream)) = connect(session) else { return Ok(false) };
    process::signal(pid);
    io::copy(&mut &stream, &mut io::sink())?;
    Ok(true)
}

#[derive(Default)]
struct Shared {
    live: Vec<Live>,
    viewers: Vec<UnixStream>,
}

fn send(viewer: &mut UnixStream, note: &Note) -> bool {
    let mut line = serde_json::to_vec(note).unwrap_or_default();
    line.push(b'\n');
    viewer.write_all(&line).is_ok()
}

pub struct Server {
    path: Option<PathBuf>,
    listener: UnixListener,
    shared: Arc<Mutex<Shared>>,
}

impl Server {
    pub fn bind(session: &Path) -> io::Result<Server> {
        DirBuilder::new().recursive(true).mode(0o700).create(dir())?;
        let path = socket(session);
        let _ = fs::remove_file(&path);
        let listener = UnixListener::bind(&path)?;
        let shared = Arc::new(Mutex::new(Shared::default()));
        let (accepting, into) = (listener.try_clone()?, shared.clone());
        thread::spawn(move || {
            for mut viewer in accepting.incoming().map_while(Result::ok) {
                let mut shared = into.lock().unwrap();
                let mut welcome = shared.live.iter().map(|item| Note::Start(item.clone()));
                if viewer.set_nonblocking(true).is_ok() && welcome.all(|note| send(&mut viewer, &note)) {
                    shared.viewers.push(viewer);
                }
            }
        });
        Ok(Server { path: Some(path), listener, shared })
    }

    fn note(&self, note: Note) {
        let mut shared = self.shared.lock().unwrap();
        shared.viewers.retain_mut(|viewer| send(viewer, &note));
        note.apply(&mut shared.live);
    }

    pub fn start(&self, kind: Kind, id: &str) {
        self.note(Note::Start(Live { kind, id: id.into(), text: String::new() }));
    }

    pub fn push(&self, text: &str) {
        self.note(Note::Push(text.into()));
    }

    pub fn clear(&self) {
        self.note(Note::Clear);
    }

    // Called while the session is still locked: the next runner may bind the same path as soon as it is not.
    pub fn close(&mut self) {
        if let Some(path) = self.path.take() {
            let _ = fs::remove_file(path);
            let _ = net::shutdown(&self.listener, Shutdown::Both);
        }
    }
}

impl Drop for Server {
    fn drop(&mut self) {
        self.close();
        self.shared.lock().unwrap().viewers.clear();
    }
}
