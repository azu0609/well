use crate::Result;
use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    io::Errno,
    pipe::{PipeFlags, pipe_with},
    process::{Pid, Signal, kill_process, kill_process_group},
};
use std::{
    io::{self, Read, Write},
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::process::CommandExt,
    },
    process::{Child, Command, Stdio},
    sync::{
        OnceLock,
        atomic::{AtomicBool, Ordering},
        mpsc,
    },
    thread,
    time::{Duration, Instant},
};

const GRACE: Duration = Duration::from_millis(250);

pub static STOP: AtomicBool = AtomicBool::new(false);
static BELL: OnceLock<(OwnedFd, OwnedFd)> = OnceLock::new();

fn bell() -> io::Result<&'static (OwnedFd, OwnedFd)> {
    if let Some(bell) = BELL.get() {
        return Ok(bell);
    }
    let pipe = pipe_with(PipeFlags::NONBLOCK | PipeFlags::CLOEXEC)?;
    Ok(BELL.get_or_init(|| pipe))
}

pub fn ring() {
    if let Ok((_, ringer)) = bell() {
        let _ = rustix::io::write(ringer, &[1]);
    }
}

pub fn wait(timeout: Option<Duration>, fds: &[BorrowedFd]) -> io::Result<()> {
    let (bell, _) = bell()?;
    let timeout = timeout.map(|left| Timespec { tv_sec: left.as_secs() as _, tv_nsec: left.subsec_nanos() as _ });
    let fds = [bell.as_fd()].into_iter().chain(fds.iter().copied());
    match poll(&mut fds.map(|fd| PollFd::from_borrowed_fd(fd, PollFlags::IN)).collect::<Vec<_>>(), timeout.as_ref()) {
        Ok(_) | Err(Errno::INTR) => {}
        Err(error) => return Err(error.into()),
    }
    while rustix::io::read(bell, &mut [0; 64]).is_ok_and(|n| n > 0) {}
    Ok(())
}

extern "C" fn rouse(_: libc::c_int) {
    if let Some((_, ringer)) = BELL.get() {
        let _ = rustix::io::write(ringer, &[1]);
    }
}

extern "C" fn flag(signal: libc::c_int) {
    STOP.store(true, Ordering::Relaxed);
    rouse(signal);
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

pub struct Group {
    child: Child,
}

impl Drop for Group {
    fn drop(&mut self) {
        kill(self.child.id());
        let _ = self.child.wait();
    }
}

pub fn stay_awake(who: &str, why: &str) -> io::Result<Group> {
    let child = Command::new("systemd-inhibit")
        .args(["--what=sleep", "--who", who, "--why", why, "--no-ask-password", "cat"])
        .process_group(0)
        .stdin(Stdio::piped())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()?;
    Ok(Group { child })
}

pub fn run(
    command: &mut Command,
    input: Option<Vec<u8>>,
    timeout: Duration,
    stop: &AtomicBool,
    mut chunk: impl FnMut(bool, &[u8]) -> Result<()>,
) -> Result<Exit> {
    let stdin = if input.is_some() { Stdio::piped() } else { Stdio::null() };
    let child = command.process_group(0).stdin(stdin).stdout(Stdio::piped()).stderr(Stdio::piped()).spawn()?;
    let mut group = Group { child };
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
    let mut drained = false;
    loop {
        if ended.is_none() {
            let exit = match group.child.try_wait()? {
                Some(status) => Some(Exit::Code(status.code().unwrap_or(-1))),
                None if stop.load(Ordering::Relaxed) => Some(Exit::Stopped),
                None if start.elapsed() >= timeout => Some(Exit::TimedOut),
                None => None,
            };
            if let Some(exit) = exit {
                kill(group.child.id());
                ended = Some((exit, Instant::now()));
            }
        }
        if drained {
            if let Some((exit, _)) = ended {
                return Ok(exit);
            }
            thread::sleep(Duration::from_millis(25));
            continue;
        }
        match rx.recv_timeout(Duration::from_millis(25)) {
            Ok(read) => {
                let (stderr, bytes) = read?;
                chunk(stderr, &bytes)?;
            }
            // An escaped descendant may still hold a pipe open after its group was killed.
            Err(mpsc::RecvTimeoutError::Timeout) if ended.as_ref().is_some_and(|(_, at)| at.elapsed() >= GRACE) => {
                return Ok(ended.unwrap().0);
            }
            Err(mpsc::RecvTimeoutError::Timeout) => {}
            Err(mpsc::RecvTimeoutError::Disconnected) => drained = true,
        }
    }
}
