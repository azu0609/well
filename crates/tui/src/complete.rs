use std::{
    io::{BufRead, BufReader},
    ops::Range,
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::mpsc,
    thread,
    time::{Duration, Instant},
};
use well::{command, mention, process};

pub struct Offer {
    pub range: Range<usize>,
    pub text: String,
    pub label: String,
    pub desc: String,
}

struct Job {
    key: String,
    child: Option<Child>,
    rx: mpsc::Receiver<String>,
    lines: Vec<String>,
    deadline: Option<Instant>,
}

impl Job {
    fn start(key: String, mut command: Command, limit: Option<Duration>) -> Job {
        let (tx, rx) = mpsc::channel();
        command.stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::null()).process_group(0);
        let mut child = command.spawn().ok();
        if let Some(stdout) = child.as_mut().and_then(|child| child.stdout.take()) {
            thread::spawn(move || {
                let mut read = 0;
                for line in BufReader::new(stdout).lines().map_while(Result::ok) {
                    read += line.len() as u64 + 1;
                    if read > mention::INDEX || tx.send(line).is_err() {
                        break;
                    }
                    process::ring();
                }
                process::ring();
            });
        }
        Job { key, child, rx, lines: vec![], deadline: limit.map(|limit| Instant::now() + limit) }
    }

    fn poll(&mut self) {
        self.lines.extend(self.rx.try_iter());
        if self.deadline.is_some_and(|deadline| Instant::now() >= deadline) {
            self.stop();
        }
        if let Some(child) = &mut self.child
            && !matches!(child.try_wait(), Ok(None))
        {
            self.child = None;
        }
    }

    fn stop(&mut self) {
        if let Some(mut child) = self.child.take() {
            process::kill(child.id());
            let _ = child.wait();
        }
    }
}

impl Drop for Job {
    fn drop(&mut self) {
        self.stop();
    }
}

pub struct Completer {
    pub session: Option<PathBuf>,
    dir: PathBuf,
    job: Option<Job>,
    seen: Option<(String, usize, usize)>,
    pub offers: Vec<Offer>,
    pub chosen: Option<usize>,
}

impl Completer {
    pub fn new(dir: &Path) -> Self {
        Completer { session: None, dir: dir.into(), job: None, seen: None, offers: vec![], chosen: None }
    }

    pub fn running(&self) -> bool {
        self.job.as_ref().is_some_and(|job| job.child.is_some())
    }

    pub fn deadline(&self) -> Option<Instant> {
        self.job.as_ref().filter(|job| job.child.is_some()).and_then(|job| job.deadline)
    }

    pub fn give_up(&mut self) {
        if let Some(job) = &mut self.job {
            job.stop();
        }
    }

    pub fn update(&mut self, text: &str, at: usize) {
        if let Some(job) = &mut self.job {
            job.poll();
        }
        let seen = |job: &Option<Job>| Some((text.to_owned(), at, job.as_ref().map_or(0, |job| job.lines.len())));
        if self.seen == seen(&self.job) {
            return;
        }
        let retyped = self.seen.as_ref().is_none_or(|(seen, was, _)| seen != text || *was != at);
        let dismissed = !retyped && self.chosen.is_none() && !self.offers.is_empty();
        let below = self.chosen.filter(|&i| i > 0).and_then(|i| self.offers.get(i)).map(|offer| offer.text.clone());
        self.offers = self.offers(&text[..at]);
        let below = below.and_then(|below| self.offers.iter().position(|offer| offer.text == below));
        self.chosen = below.or(Some(0)).filter(|_| !dismissed && !self.offers.is_empty());
        self.seen = seen(&self.job);
    }

    pub fn chosen(&self) -> Option<&Offer> {
        self.offers.get(self.chosen?)
    }

    pub fn choose(&mut self, up: bool) {
        let n = self.offers.len();
        self.chosen = self.chosen.map(|i| (i + if up { n - 1 } else { 1 }) % n);
    }

    fn run(&mut self, key: String, command: Command, limit: Option<Duration>) -> &[String] {
        if self.job.as_ref().is_none_or(|job| job.key != key) {
            self.job = Some(Job::start(key, command, limit));
        }
        &self.job.as_ref().unwrap().lines
    }

    fn offers(&mut self, text: &str) -> Vec<Offer> {
        let words = mention::words(text);
        let range = words.last().filter(|word| word.end == text.len()).cloned().unwrap_or(text.len()..text.len());
        let typed = &text[range.clone()];
        let offer =
            |text: String, label: String, desc: &str| Offer { range: range.clone(), text, label, desc: desc.into() };
        if let Some(typed) = typed.strip_prefix('@') {
            let query = mention::query(typed);
            let dir = self.dir.clone();
            let files = match mention::pathlike(&query) {
                true => &[][..],
                false => self.run(format!("@{}", range.start), mention::files(&dir), None),
            };
            let offers = mention::complete(&query, &dir, files).into_iter().take(64);
            return offers
                .map(|o| offer(format!("@{}{}", o.text, if o.dir { "" } else { " " }), format!("@{}", o.text), ""))
                .collect();
        }
        let (dir, session) = (self.dir.clone(), self.session.clone());
        let mut asked = false;
        let found = command::complete(&dir, session.as_deref(), text, |key, command| {
            asked = true;
            Ok(self.run(key, command, Some(command::TIMEOUT)))
        });
        if !asked {
            self.job = None;
        }
        let Ok(found) = found else { return vec![] };
        let range = text.len() - found.typed.len()..text.len();
        found
            .offers
            .into_iter()
            .map(|o| Offer { range: range.clone(), text: o.text, label: o.label, desc: o.desc })
            .collect()
    }
}
