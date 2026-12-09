use crate::{Result, watch::Bell};
use rustix::process::{Pid, Signal, kill_process, kill_process_group};
use std::{
    io::{Read, Write},
    os::unix::process::CommandExt,
    process::{Child, Command, Stdio},
    sync::{
        OnceLock,
        atomic::{AtomicBool, Ordering},
        mpsc,
    },
    thread,
    time::{Duration, Instant},
};

pub static STOP: AtomicBool = AtomicBool::new(false);
static BELL: OnceLock<Bell> = OnceLock::new();

extern "C" fn rouse(_: libc::c_int) {
    if let Some(bell) = BELL.get() {
        bell.ring();
    }
}

extern "C" fn flag(signal: libc::c_int) {
    STOP.store(true, Ordering::Relaxed);
    rouse(signal);
}

pub fn ring_on_signal(bell: &Bell) {
    let _ = BELL.set(bell.clone());
}

pub fn trap() {
    let stop = [libc::SIGINT, libc::SIGTERM, libc::SIGHUP].map(|signal| (signal, flag as extern "C" fn(_)));
    let wake = [libc::SIGCHLD, libc::SIGWINCH].map(|signal| (signal, rouse as extern "C" fn(_)));
    for (signal, handler) in stop.into_iter().chain(wake) {
        unsafe { libc::signal(signal, handler as libc::sighandler_t) };
    }
}

pub fn stopped() -> bool {
    STOP.load(Ordering::Relaxed)
}

pub fn signal(pid: i32) {
    if let Some(pid) = Pid::from_raw(pid) {
        let _ = kill_process(pid, Signal::TERM);
    }
}

pub fn kill(group: u32) {
    if let Some(group) = Pid::from_raw(group as i32) {
        let _ = kill_process_group(group, Signal::KILL);
    }
}

pub enum Exit {
    Code(i32),
    TimedOut,
    Stopped,
}

struct Group {
    child: Child,
    exited: bool,
}

impl Drop for Group {
    fn drop(&mut self) {
        if !self.exited {
            kill(self.child.id());
        }
        let _ = self.child.wait();
    }
}

pub fn run(
    command: &mut Command,
    input: Option<Vec<u8>>,
    timeout: Duration,
    mut chunk: impl FnMut(bool, &[u8]) -> Result<()>,
) -> Result<Exit> {
    let stdin = if input.is_some() { Stdio::piped() } else { Stdio::null() };
    let child = command.process_group(0).stdin(stdin).stdout(Stdio::piped()).stderr(Stdio::piped()).spawn()?;
    let mut group = Group { child, exited: false };
    if let Some(input) = input {
        let mut stdin = group.child.stdin.take().unwrap();
        thread::spawn(move || stdin.write_all(&input));
    }
    let (tx, rx) = mpsc::channel();
    let pipes: [(Box<dyn Read + Send>, bool); 2] =
        [(Box::new(group.child.stdout.take().unwrap()), false), (Box::new(group.child.stderr.take().unwrap()), true)];
    for (mut pipe, stderr) in pipes {
        let tx = tx.clone();
        thread::spawn(move || {
            let mut buf = [0; 8192];
            loop {
                let read = match pipe.read(&mut buf) {
                    Ok(0) => break,
                    Ok(n) => Ok((stderr, buf[..n].to_vec())),
                    Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
                    Err(e) => Err(e),
                };
                let failed = read.is_err();
                if tx.send(read).is_err() || failed {
                    break;
                }
            }
        });
    }
    drop(tx);
    let start = Instant::now();
    let mut ended: Option<(Exit, Instant)> = None;
    loop {
        if ended.is_none() {
            ended = match () {
                _ if stopped() => Some((Exit::Stopped, Instant::now())),
                _ if start.elapsed() >= timeout => Some((Exit::TimedOut, Instant::now())),
                _ => None,
            };
            if ended.is_some() {
                kill(group.child.id());
            }
        }
        // An escaped descendant may still hold a pipe open after its group was killed.
        if ended.as_ref().is_some_and(|(_, at)| at.elapsed() >= Duration::from_millis(250)) {
            return Ok(ended.unwrap().0);
        }
        match rx.recv_timeout(Duration::from_millis(25)) {
            Ok(read) => {
                let (stderr, bytes) = read?;
                chunk(stderr, &bytes)?;
            }
            Err(mpsc::RecvTimeoutError::Timeout) => {}
            Err(mpsc::RecvTimeoutError::Disconnected) => match group.child.try_wait()? {
                Some(status) => {
                    group.exited = true;
                    return Ok(ended.map_or(Exit::Code(status.code().unwrap_or(-1)), |(exit, _)| exit));
                }
                None => thread::sleep(Duration::from_millis(25)),
            },
        }
    }
}
