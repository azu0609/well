use crate::{HEARTBEAT, event, http};
use rustix::fs::inotify::{self, CreateFlags, ReadFlags, WatchFlags};
use serde_json::{Value, json};
use std::{
    fs::{self, File},
    io::{self, Read, Write},
    mem::MaybeUninit,
    net::TcpStream,
    os::fd::AsFd,
    path::Path,
    time::Instant,
};

const LIMIT: u64 = 1 << 20;

fn read(path: &Path) -> Option<String> {
    if !path.is_file() {
        return None;
    }
    let mut text = String::new();
    File::open(path).ok()?.take(LIMIT + 1).read_to_string(&mut text).ok()?;
    (text.len() <= LIMIT as usize).then_some(text)
}

pub fn watch(out: &mut TcpStream) -> io::Result<()> {
    let dir = well::config("home");
    fs::create_dir_all(&dir)?;
    let fd = inotify::init(CreateFlags::NONBLOCK | CreateFlags::CLOEXEC)?;
    inotify::add_watch(
        &fd,
        &dir,
        WatchFlags::CLOSE_WRITE
            | WatchFlags::MOVED_TO
            | WatchFlags::MOVED_FROM
            | WatchFlags::DELETE
            | WatchFlags::MOVE_SELF,
    )?;
    http::head(out, 200, "text/event-stream")?;
    out.write_all(b"\r\n")?;
    let mut beat = Instant::now();
    let (mut layout, mut data) = (true, true);
    loop {
        if layout || data {
            let value =
                read(&dir.join("data.json")).and_then(|text| serde_json::from_str(&text).ok()).unwrap_or(Value::Null);
            if layout {
                let html = read(&dir.join("index.html")).filter(|text| !text.trim().is_empty());
                event(out, "home", None, &json!({"html": html, "data": value}).to_string())?;
            } else {
                event(out, "data", None, &value.to_string())?;
            }
            (layout, data) = (false, false);
        }
        if beat.elapsed() >= HEARTBEAT {
            out.write_all(b": still here\n\n")?;
            beat = Instant::now();
        }
        out.flush()?;
        well::process::wait(Some(HEARTBEAT.saturating_sub(beat.elapsed())), &[fd.as_fd()])?;
        let mut buf = [MaybeUninit::uninit(); 4096];
        let mut events = inotify::Reader::new(&fd, &mut buf);
        while let Ok(change) = events.next() {
            if change.events().intersects(ReadFlags::IGNORED | ReadFlags::MOVE_SELF | ReadFlags::QUEUE_OVERFLOW) {
                return Ok(());
            }
            match change.file_name().map(|name| name.to_bytes()) {
                Some(b"index.html") => layout = true,
                Some(b"data.json") => data = true,
                _ => {}
            }
        }
    }
}
