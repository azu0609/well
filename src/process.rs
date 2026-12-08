use crate::Result;
use std::{
    io::{Read, Write},
    os::unix::process::CommandExt,
    process::{Child, Command, Stdio},
    sync::{
        Mutex,
        atomic::{AtomicBool, Ordering},
        mpsc,
    },
    thread,
    time::{Duration, Instant},
};

static GROUPS: Mutex<Vec<i32>> = Mutex::new(Vec::new());

pub fn kill_all() {
    GROUPS.lock().unwrap().iter().for_each(|&group| kill(group));
}

fn kill(group: i32) {
    unsafe {
        libc::kill(-group, libc::SIGKILL);
    }
}

pub static SIGNALED: AtomicBool = AtomicBool::new(false);

extern "C" fn flag(_: libc::c_int) {
    SIGNALED.store(true, Ordering::Relaxed);
}

extern "C" fn shrug(_: libc::c_int) {}

// Shrugged signals are caught rather than ignored so that children get their defaults back on exec.
pub fn trap(stopping: &[libc::c_int], shrugged: &[libc::c_int]) {
    let handlers: [(_, extern "C" fn(libc::c_int)); 2] = [(stopping, flag), (shrugged, shrug)];
    for (signals, handler) in handlers {
        for &signal in signals {
            unsafe {
                libc::signal(signal, handler as libc::sighandler_t);
            }
        }
    }
}

pub enum Exit {
    Code(i32),
    TimedOut,
    Cancelled,
}

struct Group {
    child: Child,
    exited: bool,
}

impl Drop for Group {
    fn drop(&mut self) {
        let group = self.child.id() as i32;
        if !self.exited {
            kill(group);
        }
        let _ = self.child.wait();
        GROUPS.lock().unwrap().retain(|&g| g != group);
    }
}

pub fn run(
    command: &mut Command,
    input: Option<Vec<u8>>,
    timeout: Duration,
    cancel: &AtomicBool,
    mut chunk: impl FnMut(bool, &[u8]) -> Result<()>,
) -> Result<Exit> {
    let stdin = if input.is_some() { Stdio::piped() } else { Stdio::null() };
    let child = command.process_group(0).stdin(stdin).stdout(Stdio::piped()).stderr(Stdio::piped()).spawn()?;
    let mut group = Group { child, exited: false };
    GROUPS.lock().unwrap().push(group.child.id() as i32);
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
    let mut stopped = None;
    loop {
        if stopped.is_none() {
            stopped = match () {
                _ if cancel.load(Ordering::Relaxed) => Some((Exit::Cancelled, Instant::now())),
                _ if start.elapsed() >= timeout => Some((Exit::TimedOut, Instant::now())),
                _ => None,
            };
            if stopped.is_some() {
                kill(group.child.id() as i32);
            }
        }
        // An escaped descendant may still hold a pipe open after its group was killed.
        if stopped.as_ref().is_some_and(|(_, at)| at.elapsed() >= Duration::from_millis(250)) {
            return Ok(stopped.unwrap().0);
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
                    return Ok(stopped.map_or(Exit::Code(status.code().unwrap_or(-1)), |(exit, _)| exit));
                }
                None => thread::sleep(Duration::from_millis(25)),
            },
        }
    }
}
