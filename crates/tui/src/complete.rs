use std::{
    env, fs,
    io::{BufRead, BufReader},
    ops::Range,
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::mpsc,
    thread,
    time::{Duration, Instant},
};
use well::{Bell, mention, process};

pub fn helpers(command: &mut Command) -> &mut Command {
    let installed = env::current_exe().ok().and_then(|exe| Some(exe.parent()?.parent()?.join("libexec/well")));
    let source = Path::new(env!("CARGO_MANIFEST_DIR")).join("libexec");
    if let Some(libexec) = installed.into_iter().chain([source]).find(|dir| dir.is_dir()) {
        let path = env::var_os("PATH").unwrap_or_default();
        if let Ok(path) = env::join_paths([libexec].into_iter().chain(env::split_paths(&path))) {
            command.env("PATH", path);
        }
    }
    command
}

pub fn table(name: &str) -> Vec<(String, String)> {
    let mut table: Vec<(String, String)> = vec![];
    for text in well::layers(name).into_iter().filter_map(|path| fs::read_to_string(path).ok()) {
        let lines = text.lines().map(str::trim).filter(|line| !line.is_empty() && !line.starts_with('#'));
        for (name, command) in lines.filter_map(|line| line.split_once(char::is_whitespace)) {
            let name = name.trim_start_matches('/');
            if !table.iter().any(|(known, _)| known == name) {
                table.push((name.into(), command.trim().into()));
            }
        }
    }
    table
}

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
    fn start(key: String, mut command: Command, limit: Option<Duration>, bell: Bell) -> Job {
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
                    bell.ring();
                }
                bell.ring();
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
    pub aliases: Vec<(String, String)>,
    commands: Vec<(String, String)>,
    job: Option<Job>,
    seen: Option<(String, usize, usize)>,
    bell: Bell,
    pub offers: Vec<Offer>,
    pub chosen: Option<usize>,
}

impl Completer {
    pub fn new(dir: &Path, bell: Bell) -> Self {
        let dir = dir.into();
        let mut completer = Completer {
            session: None,
            dir,
            aliases: vec![],
            commands: vec![],
            job: None,
            seen: None,
            bell,
            offers: vec![],
            chosen: None,
        };
        completer.reload();
        completer
    }

    pub fn reload(&mut self) {
        self.aliases = table("aliases");
        self.commands = table("completions");
        self.seen = None;
    }

    pub fn alias(&self, text: &str) -> Option<Result<String, String>> {
        let typed = text.strip_prefix('/')?;
        let (name, rest) = typed.split_once(char::is_whitespace).unwrap_or((typed, ""));
        if name.contains('/') {
            return None;
        }
        let exact = self.aliases.iter().find(|(alias, _)| alias == name);
        let mut started = self.aliases.iter().filter(|(alias, _)| alias.starts_with(name));
        let only = started.next().filter(|_| started.next().is_none());
        let Some((_, command)) = exact.or(only) else {
            return Some(Err(format!("no alias /{name}")));
        };
        Some(Ok(format!("{command} {rest}").trim_end().to_owned()))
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
            self.job = Some(Job::start(key, command, limit, self.bell.clone()));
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
        if !text.starts_with('/') {
            self.job = None;
            return vec![];
        }
        if range.start == 0 {
            self.job = None;
            let aliases = self.aliases.iter().filter(|(name, _)| name.starts_with(&typed[1..]));
            return aliases.map(|(name, command)| offer(format!("/{name} "), format!("/{name}"), command)).collect();
        }
        let name = &text[1..words[0].end];
        let Some((_, command)) = self.commands.iter().find(|(alias, _)| alias == name) else {
            self.job = None;
            return vec![];
        };
        let before = &words[1..words.len() - usize::from(!range.is_empty())];
        let args: Vec<_> = before.iter().map(|word| &text[word.clone()]).collect();
        let mut bash = Command::new("bash");
        helpers(&mut bash).arg("-c").arg(format!("{command} \"$@\"")).arg("well").args(&args);
        bash.current_dir(&self.dir).envs(self.session.iter().map(|session| ("WELL_SESSION", session)));
        let lines = self.run(format!("{name}\0{}", args.join("\0")), bash, Some(Duration::from_secs(10)));
        let lines = lines.iter().map(|line| line.split_once('\t').unwrap_or((line, "")));
        let rank = |text, desc| match mention::rank(typed, text) {
            Some(rank) => Some((false, rank)),
            None => Some((true, mention::rank(typed, desc)?)),
        };
        let mut offers: Vec<_> = lines.filter_map(|(text, desc)| Some((rank(text, desc)?, text, desc))).collect();
        offers.sort_by_key(|(rank, _, _)| *rank);
        offers.into_iter().map(|(_, text, desc)| offer(format!("{text} "), text.into(), desc)).collect()
    }
}
