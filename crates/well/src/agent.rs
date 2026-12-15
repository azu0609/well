use crate::{
    Result, clock,
    inbox::{Entry, Inbox},
    mention, model,
    process::{self, Exit},
    runner::Server,
    session::{self, Settings, State},
    tools,
};
use base64::{Engine, prelude::BASE64_STANDARD};
use serde_json::{Value, json};
use std::{
    collections::{BTreeMap, HashSet},
    fs::{self, File, OpenOptions, TryLockError},
    io::{Read, Write},
    os::unix::fs::PermissionsExt,
    path::{Path, PathBuf},
    process::Command,
    sync::mpsc,
    thread,
    time::Duration,
};
use well_view::Stream;

const MIB: u64 = 1024 * 1024;
const MEDIA: usize = 8;

struct Brief {
    instructions: String,
    tools: Vec<Value>,
    programs: BTreeMap<String, PathBuf>,
}

enum Heard {
    Output(String),
    Answer(Value, Value),
}

struct Run {
    path: PathBuf,
    dir: PathBuf,
    file: File,
    lines: Vec<Value>,
    inbox: Inbox,
    live: Server,
}

impl Drop for Run {
    fn drop(&mut self) {
        self.live.close();
    }
}

impl Run {
    fn lock(path: &Path) -> Result<Option<Self>> {
        let file = OpenOptions::new().read(true).append(true).open(path)?;
        match file.try_lock() {
            Ok(()) => {}
            Err(TryLockError::WouldBlock) => return Ok(None),
            Err(TryLockError::Error(e)) => return Err(e.into()),
        }
        let mut bytes = vec![];
        (&file).read_to_end(&mut bytes)?;
        let complete = bytes.iter().rposition(|&b| b == b'\n').map_or(0, |end| end + 1);
        if complete < bytes.len() {
            file.set_len(complete as u64)?;
        }
        let text = String::from_utf8_lossy(&bytes[..complete]);
        let inbox = Inbox::of(path);
        inbox.create()?;
        Ok(Some(Run {
            path: path.into(),
            dir: crate::dir(path).into(),
            file,
            lines: text.lines().filter_map(session::parse).collect(),
            inbox,
            live: Server::bind(path)?,
        }))
    }

    fn write(&mut self, lines: Vec<Value>) -> Result<()> {
        let mut bytes = vec![];
        for line in &lines {
            serde_json::to_writer(&mut bytes, line)?;
            bytes.push(b'\n');
        }
        (&self.file).write_all(&bytes)?;
        self.file.sync_data()?;
        self.lines.extend(lines);
        Ok(())
    }

    fn commit(&mut self, items: Vec<Value>, mut step: Value) -> Result<()> {
        step["type"] = "well.step".into();
        step["time"] = clock::now().into();
        self.write(items.into_iter().chain([step]).collect())
    }

    fn close_unfinished(&mut self) -> Result<()> {
        match session::committed(&self.lines).len() < self.lines.len() {
            true => self.commit(vec![], json!({})),
            false => Ok(()),
        }
    }

    fn answer(&mut self, output: &str, ran: Value) -> Result<()> {
        let open: Vec<_> = session::open_calls(&self.lines).into_iter().map(call_id).collect();
        for call_id in open {
            self.close(&call_id, output.into(), ran.clone())?;
        }
        Ok(())
    }

    fn close(&mut self, call_id: &str, output: Value, ran: Value) -> Result<()> {
        self.commit(vec![json!({"type": "function_call_output", "call_id": call_id, "output": output})], ran)
    }

    fn drain(&mut self) -> Result<()> {
        let mut names = self.inbox.entries("cur");
        for name in self.inbox.entries("new") {
            match fs::rename(self.inbox.dir.join("new").join(&name), self.inbox.dir.join("cur").join(&name)) {
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => continue,
                result => result?,
            }
            names.push(name);
        }
        for name in names {
            self.take(&name)?;
        }
        Ok(())
    }

    fn take(&mut self, name: &str) -> Result<()> {
        match self.inbox.read("cur", name) {
            Some(Entry::Set { set }) => self.write(vec![set])?,
            Some(Entry::Message { text, from }) if !text.trim().is_empty() => {
                let exts = session::settings(&self.lines)?.exts;
                let message = message(&text, &self.dir, exts.as_deref());
                match from {
                    Some(from) => self.commit(vec![sender(&from), message], json!({"from": from}))?,
                    None => self.commit(vec![message], json!({}))?,
                }
            }
            _ => {}
        }
        Ok(fs::remove_file(self.inbox.dir.join("cur").join(name))?)
    }

    fn work(&mut self, brief: &mut Option<Brief>) -> Result<()> {
        while !process::stopped() && session::state(&self.lines) == State::Owed {
            let step = self.step(brief);
            self.live.clear();
            if process::stopped() {
                break;
            }
            if let Err(e) = step {
                return self.commit(vec![], json!({"failed": e.to_string()}));
            }
            if session::open_calls(&self.lines).is_empty() {
                self.drain()?;
            }
        }
        if !process::stopped() {
            return Ok(());
        }
        self.answer("[cancelled by user]", json!({"stopped": true}))?;
        match session::state(&self.lines) {
            State::Owed => self.commit(vec![], json!({"stopped": true})),
            _ => Ok(()),
        }
    }

    fn step(&mut self, brief: &mut Option<Brief>) -> Result<()> {
        let settings = session::settings(&self.lines)?;
        if brief.is_none() {
            *brief = Some(self.brief(&settings)?);
        }
        let brief = brief.as_ref().unwrap();
        let calls: Vec<_> = session::open_calls(&self.lines).into_iter().cloned().collect();
        if !calls.is_empty() {
            return self.calls(calls, &brief.programs, settings.exts.as_deref());
        }
        let reply = model::reply(&self.lines, &brief.instructions, &brief.tools, &settings, &self.live)?;
        self.commit(reply.items, reply.usage)
    }

    fn calls(&mut self, calls: Vec<Value>, programs: &BTreeMap<String, PathBuf>, exts: Option<&str>) -> Result<()> {
        let session = self.path.clone();
        let (tx, rx) = mpsc::channel();
        thread::scope(|scope| {
            for (slot, call) in calls.into_iter().enumerate() {
                let id = call_id(&call);
                let program = programs.get(call["name"].as_str().unwrap_or(""));
                if program.is_some() {
                    self.live.start(Stream::Output, &id);
                }
                let (tx, session) = (tx.clone(), &session);
                scope.spawn(move || {
                    let (output, ran) = run_call(&call, program, session, slot, exts, |text| {
                        _ = tx.send((id.clone(), Heard::Output(text.into())))
                    });
                    _ = tx.send((id, Heard::Answer(output, ran)));
                });
            }
            drop(tx);
            for (id, heard) in rx {
                match heard {
                    Heard::Output(text) => self.live.push(&id, &text),
                    Heard::Answer(output, ran) => self.close(&id, output, ran)?,
                }
            }
            Ok(())
        })
    }

    fn brief(&self, settings: &Settings) -> Result<Brief> {
        let (mut tools, mut programs) = (vec![], BTreeMap::new());
        for (name, program) in tools::find() {
            let mut describe = Command::new(&program);
            describe.arg("describe");
            let described = self.program(describe, settings)?;
            if described.trim().is_empty() {
                continue;
            }
            let Ok(Value::Object(mut tool)) = serde_json::from_str(&described) else {
                return Err(format!("{} describe: not a JSON object", program.display()).into());
            };
            tool.insert("type".into(), "function".into());
            tool.insert("name".into(), name.as_str().into());
            tools.push(tool.into());
            programs.insert(name, program);
        }
        Ok(Brief { instructions: self.instructions(settings)?, tools, programs })
    }

    fn instructions(&self, settings: &Settings) -> Result<String> {
        let entries = fs::read_dir(crate::config("agents.d")).into_iter().flatten().flatten();
        let mut programs: Vec<_> = entries
            .filter(|entry| !entry.file_name().to_string_lossy().starts_with('.'))
            .map(|entry| entry.path())
            .filter(|path| path.is_file())
            .collect();
        programs.sort();
        let mut parts = programs.iter().map(|file| self.agent(file, settings)).collect::<Result<Vec<_>>>()?;
        let mut project: Vec<_> =
            self.dir.ancestors().filter_map(|dir| fs::read_to_string(dir.join("AGENTS.md")).ok()).collect();
        project.reverse();
        parts.extend(project);
        parts.push(format!("cwd:{}", self.dir.display()));
        parts.push(format!("session:{}", self.path.display()));
        let parts: Vec<_> = parts.iter().map(|part| part.trim()).filter(|part| !part.is_empty()).collect();
        Ok(parts.join("\n\n"))
    }

    fn agent(&self, file: &Path, settings: &Settings) -> Result<String> {
        if fs::metadata(file)?.permissions().mode() & 0o111 == 0 {
            return Ok(fs::read_to_string(file)?);
        }
        self.program(Command::new(file), settings)
    }

    fn program(&self, mut command: Command, settings: &Settings) -> Result<String> {
        command.current_dir(&self.dir).env("WELL_SESSION", &self.path);
        let context = settings.context.map(|n| n.to_string());
        for (name, value) in [
            ("WELL_MODEL", &settings.model),
            ("WELL_EFFORT", &settings.effort),
            ("WELL_CONTEXT", &context),
            ("WELL_EXTS", &settings.exts),
        ] {
            match value {
                Some(value) => command.env(name, value),
                None => command.env_remove(name),
            };
        }
        let (mut stdout, mut stderr) = (vec![], vec![]);
        let exit = process::run(&mut command, None, Duration::from_secs(10), |error, bytes| {
            (if error { &mut stderr } else { &mut stdout }).extend_from_slice(bytes);
            Ok(())
        })?;
        match exit {
            Exit::Code(0) => Ok(String::from_utf8(stdout)?),
            Exit::Stopped => Err("stopped".into()),
            _ => {
                let program = Path::new(command.get_program()).display();
                Err(format!("{program} failed: {}", String::from_utf8_lossy(&stderr).trim()).into())
            }
        }
    }
}

fn run_call(
    call: &Value,
    program: Option<&PathBuf>,
    session: &Path,
    slot: usize,
    exts: Option<&str>,
    live: impl FnMut(&str),
) -> (Value, Value) {
    let Some(program) = program else {
        let name = call["name"].as_str().unwrap_or("");
        return (format!("[unknown tool: {name}]").into(), json!({"error": format!("unknown tool: {name}")}));
    };
    let arguments = call["arguments"].as_str().unwrap_or("");
    let (mut text, viewed, exit) = tools::run(program, arguments, session, slot, exts, live);
    let ran = match exit {
        Ok(Exit::Code(code)) => json!({"code": code}),
        Ok(Exit::Stopped | Exit::TimedOut) => json!({"stopped": true}),
        Err(error) => json!({"error": error.to_string()}),
    };
    let mut parts = vec![];
    for path in viewed {
        let label = path.display().to_string();
        if parts.len() == 2 * MEDIA {
            text += &format!("\n[{label} is past the {MEDIA} files a call can view]");
            continue;
        }
        let fits = fs::metadata(&path).is_ok_and(|meta| meta.is_file() && meta.len() <= 20 * MIB);
        match fs::read(&path).ok().filter(|_| fits).and_then(|bytes| media(&label, &bytes, exts)) {
            Some(media) => parts.extend(media),
            None => {
                let list = exts.unwrap_or("none").replace(',', ", ");
                text += &format!("\n[{label} is no viewable file of up to 20 MiB ({list})]");
            }
        }
    }
    if parts.is_empty() {
        return (text.into(), ran);
    }
    parts.insert(0, json!({"type": "input_text", "text": text}));
    (parts.into(), ran)
}

fn image(bytes: &[u8]) -> Option<&'static str> {
    match bytes {
        [0x89, b'P', b'N', b'G', ..] => Some("image/png"),
        [0xff, 0xd8, 0xff, ..] => Some("image/jpeg"),
        [b'G', b'I', b'F', b'8', ..] => Some("image/gif"),
        [b'R', b'I', b'F', b'F', _, _, _, _, b'W', b'E', b'B', b'P', ..] => Some("image/webp"),
        _ => None,
    }
}

fn audio(path: &str, bytes: &[u8]) -> Option<&'static str> {
    let name = Path::new(path).extension().and_then(|ext| ext.to_str());
    let is = |want: &str| name.is_some_and(|name| name.eq_ignore_ascii_case(want));
    match bytes {
        [b'R', b'I', b'F', b'F', _, _, _, _, b'W', b'A', b'V', b'E', ..] => Some("audio/wav"),
        [b'I', b'D', b'3', ..] => Some("audio/mpeg"),
        [0xff, b, ..] if b & 0xe0 == 0xe0 && (b >> 1) & 3 != 0 => Some("audio/mpeg"),
        [b'O', b'g', b'g', b'S', ..] => Some("audio/ogg"),
        [0x1a, 0x45, 0xdf, 0xa3, ..] if is("webm") => Some("audio/webm"),
        [_, _, _, _, b'f', b't', b'y', b'p', ..] if is("m4a") => Some("audio/mp4"),
        _ => None,
    }
}

fn extension(mime: &str) -> Option<&'static str> {
    match mime {
        "image/png" => Some("png"),
        "image/jpeg" => Some("jpeg"),
        "image/gif" => Some("gif"),
        "image/webp" => Some("webp"),
        "audio/wav" => Some("wav"),
        "audio/mpeg" => Some("mp3"),
        "audio/ogg" => Some("ogg"),
        "audio/mp4" => Some("m4a"),
        "audio/webm" => Some("webm"),
        _ => None,
    }
}

fn media(label: &str, bytes: &[u8], exts: Option<&str>) -> Option<[Value; 2]> {
    let image = image(bytes);
    let mime = image.or_else(|| audio(label, bytes))?;
    let ext = extension(mime)?;
    if !exts.is_some_and(|list| list.split(',').any(|allowed| allowed == ext)) {
        return None;
    }
    let url = format!("data:{mime};base64,{}", BASE64_STANDARD.encode(bytes));
    let (name, part) = match image.is_some() {
        true => ("Image", json!({"type": "input_image", "image_url": url, "detail": "auto"})),
        false => ("Audio", json!({"type": "input_audio", "audio_url": url})),
    };
    Some([json!({"type": "input_text", "text": format!("{name}: {label}")}), part])
}

fn call_id(call: &Value) -> String {
    call["call_id"].as_str().unwrap_or("").into()
}

fn sender(from: &str) -> Value {
    let note = format!(
        "Sent by the session {from}. Your final answer will not reach the session directly. \
         Reply to the session by running `well {from} MESSAGE` (or `CMD | well {from}`)"
    );
    json!({"type": "message", "role": "developer", "content": [{"type": "input_text", "text": note}]})
}

fn message(text: &str, dir: &Path, exts: Option<&str>) -> Value {
    let mut content = vec![json!({"type": "input_text", "text": text})];
    let (mut views, mut room, mut seen) = (0, 4 * MIB, HashSet::new());
    for path in mention::parse(text) {
        let file = mention::resolve(&path, dir);
        let Ok(meta) = fs::metadata(&file) else { continue };
        if !meta.is_file() || meta.len() > 20 * MIB || !seen.insert(file.canonicalize().unwrap_or(file.clone())) {
            continue;
        }
        let Ok(bytes) = fs::read(&file) else { continue };
        if let Some(parts) = media(&path, &bytes, exts) {
            if views < MEDIA {
                views += 1;
                content.extend(parts);
            }
        } else if meta.len() <= MIB.min(room)
            && !bytes.contains(&0)
            && let Ok(body) = String::from_utf8(bytes)
        {
            room -= meta.len();
            content.push(json!({"type": "input_text", "text": format!("File: {path}\n{body}")}));
        }
    }
    json!({"type": "message", "role": "user", "content": content})
}

pub fn run(path: &Path) -> Result<bool> {
    let (mut ran, mut brief) = (false, None);
    loop {
        let Some(mut run) = Run::lock(path)? else { return Ok(ran) };
        ran = true;
        run.close_unfinished()?;
        run.answer("[interrupted]", json!({"error": "interrupted"}))?;
        run.drain()?;
        run.work(&mut brief)?;
        drop(run);
        if process::stopped() || !Inbox::of(path).pending() {
            return Ok(true);
        }
    }
}
