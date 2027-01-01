use crate::command::{self, Effect};
use std::{
    path::PathBuf,
    sync::{
        Arc, Condvar, Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
    thread,
    time::{Duration, Instant},
};

pub struct Finished {
    pub at: Instant,
    pub result: Result<Effect, String>,
}

#[derive(Default)]
pub struct Invocation {
    stop: AtomicBool,
    output: Mutex<String>,
    finished: OnceLock<Finished>,
    changed: Condvar,
}

impl Invocation {
    pub fn start(dir: PathBuf, session: Option<PathBuf>, text: String) -> Arc<Self> {
        let invocation = Arc::<Self>::default();
        let running = invocation.clone();
        thread::spawn(move || {
            let append = |text: &str| {
                running.output.lock().unwrap().push_str(text);
                running.changed.notify_all();
            };
            let result = command::run(&dir, session.as_deref(), &text, &running.stop, append);
            let finished = Finished { at: Instant::now(), result: result.map_err(|e| e.to_string()) };
            let _guard = running.output.lock().unwrap();
            running.finished.set(finished).ok();
            running.changed.notify_all();
        });
        invocation
    }

    pub fn stop(&self) {
        self.stop.store(true, Ordering::Relaxed);
    }

    pub fn stop_and_wait(&self) {
        self.stop();
        let _guard = self.changed.wait_while(self.output.lock().unwrap(), |_| self.finished().is_none()).unwrap();
    }

    pub fn finished(&self) -> Option<&Finished> {
        self.finished.get()
    }

    pub fn tail(&self, limit: usize) -> String {
        let output = self.output.lock().unwrap();
        output[output.ceil_char_boundary(output.len().saturating_sub(limit))..].to_owned()
    }

    pub fn wait(&self, sent: usize, timeout: Duration) -> (String, Option<&Finished>) {
        let idle = |output: &mut String| output.len() == sent && self.finished().is_none();
        let (output, _) = self.changed.wait_timeout_while(self.output.lock().unwrap(), timeout, idle).unwrap();
        (output[sent..].to_owned(), self.finished())
    }
}
