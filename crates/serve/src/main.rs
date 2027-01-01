mod home;
mod http;
mod invocation;

use http::{Reply, Request};
use serde_json::{Map, Value, json};
use std::{
    env, fs,
    io::{self, Write},
    net::{TcpListener, TcpStream},
    path::{Component, Path, PathBuf},
    process::{self, Command},
    sync::Mutex,
    thread,
    time::{Duration, Instant},
};
use well::{Entry, Event, Icon, Listed, Listing, Session, command};

const REMEMBERED: usize = 1000;
const MENTIONS: usize = 100;
const HEARTBEAT: Duration = Duration::from_secs(15);

static DELIVERIES: Mutex<()> = Mutex::new(());
static HOST: Mutex<()> = Mutex::new(());

enum Action<'a> {
    View,
    Image,
    Deliver,
    Tree,
    Fork,
    Recall(&'a str),
    Stop,
}

fn split(rest: &str) -> (&str, Action<'_>) {
    let suffixes = [
        ("/image", Action::Image),
        ("/inbox", Action::Deliver),
        ("/tree", Action::Tree),
        ("/fork", Action::Fork),
        ("/stop", Action::Stop),
    ];
    for (suffix, action) in suffixes {
        if let Some(session) = rest.strip_suffix(suffix) {
            return (session, action);
        }
    }
    match rest.rsplit_once("/inbox/") {
        Some((session, name)) if session.ends_with(".well") => (session, Action::Recall(name)),
        _ => (rest, Action::View),
    }
}

fn plain(name: &str) -> bool {
    !name.is_empty() && !name.contains('/') && !name.starts_with('.')
}

fn session(rest: &str, create: bool) -> Option<Session> {
    let normal = Path::new(rest).components().all(|part| matches!(part, Component::Normal(_)));
    if !normal || !rest.ends_with(".well") {
        return None;
    }
    let path = Path::new("/").join(rest);
    if let Some(session) = Session::existing(&path) {
        return Some(session);
    }
    let dir = path.parent()?;
    (create && dir.canonicalize().ok()? == dir).then(|| Session::create(&path).ok()).flatten()
}

fn wake(session: &Session) -> Reply {
    let names = env::vars_os().filter_map(|(name, _)| name.into_string().ok());
    let ours = names.filter(|name| name.starts_with("WELL_") || name.starts_with("OPENAI_"));
    let mut command = Command::new("systemd-run");
    command.args(["--user", "--collect", "--quiet"]).args(ours.map(|name| format!("--setenv={name}")));
    command.arg("well").arg(&session.path);
    match command.status() {
        Ok(status) if status.success() => Reply::done(),
        Ok(status) => Reply::text(500, format!("systemd-run: {status}")),
        Err(e) => Reply::text(500, format!("systemd-run: {e}")),
    }
}

fn id(request: &Request) -> Result<&str, Reply> {
    let id = request.query.get("id").map_or("", String::as_str);
    match !id.is_empty() && id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_') {
        true => Ok(id),
        false => Err(Reply::text(400, "id must be letters, digits, - and _")),
    }
}

fn deliver(session: &Session, request: &Request) -> io::Result<Reply> {
    let id = match id(request) {
        Ok(id) => id,
        Err(reply) => return Ok(reply),
    };
    let json = request.headers.get("content-type").is_some_and(|kind| kind.starts_with("application/json"));
    let entry = match json {
        true => match Entry::parse(&String::from_utf8_lossy(&request.body)) {
            Some(entry) => entry,
            None => return Ok(Reply::text(400, "expected a JSON inbox entry")),
        },
        false => Entry::text(String::from_utf8_lossy(&request.body)),
    };
    let guard = DELIVERIES.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let record = well::state("well-serve", &session.path).join("delivered");
    let text = fs::read_to_string(&record).unwrap_or_default();
    let mut ids: Vec<_> = text.lines().collect();
    if !ids.contains(&id) {
        session.send(&entry, Some(&format!("serve-{id}")))?;
        ids.push(id);
        let kept = ids[ids.len().saturating_sub(REMEMBERED)..].join("\n");
        fs::create_dir_all(record.parent().unwrap())?;
        let tmp = record.with_extension("tmp");
        fs::write(&tmp, kept + "\n")?;
        fs::rename(tmp, record)?;
    }
    drop(guard);
    Ok(wake(session))
}

fn directory(request: &Request) -> Option<PathBuf> {
    let dir = request.query.get("dir")?;
    let dir = if dir == "~" { well::home() } else { well::mention::resolve(dir, Path::new("/")) };
    dir.canonicalize().ok().filter(|dir| dir.is_dir())
}

fn begin(request: &Request) -> io::Result<Reply> {
    let Some(dir) = directory(request) else { return Ok(Reply::text(400, "dir must be a directory")) };
    let session = Session::begin(&dir.join(".well"), &String::from_utf8_lossy(&request.body))?;
    Ok(Reply::text(200, session.path.to_string_lossy()))
}

fn mentions(request: &Request) -> io::Result<Reply> {
    let Some(dir) = directory(request) else { return Ok(Reply::text(400, "dir must be a directory")) };
    let offers = well::mention::offers(&dir, request.query.get("q").map_or("", String::as_str))?;
    Ok(Reply::text(200, offers[..offers.len().min(MENTIONS)].join("\n")))
}

fn bring(request: &Request) -> io::Result<Reply> {
    let Some(dir) = directory(request) else { return Ok(Reply::text(400, "dir must be a directory")) };
    let lines = match request.query.get("session") {
        Some(path) => match session(path.trim_start_matches('/'), false) {
            Some(session) => session.lines()?,
            None => return Ok(Reply::text(404, "no such session")),
        },
        None => vec![],
    };
    let exts = match well::session::settings(&lines) {
        Ok(settings) => settings.exts,
        Err(e) => return Ok(Reply::text(500, e.to_string())),
    };
    let brought = well::brought(&String::from_utf8_lossy(&request.body), &dir, exts.as_deref());
    Ok(ndjson(brought.iter().map(|brought| json!(brought))))
}

fn place(request: &Request) -> Option<(PathBuf, Option<PathBuf>)> {
    let dir = directory(request)?;
    match request.query.get("session") {
        Some(path) => Some((dir, Some(session(path.trim_start_matches('/'), false)?.path))),
        None => Some((dir, None)),
    }
}

fn object(value: Value) -> Reply {
    Reply { status: 200, kind: "application/json", body: value.to_string().into_bytes() }
}

fn complete(request: &Request) -> io::Result<Reply> {
    let Some((dir, session)) = place(request) else { return Ok(Reply::text(400, "no such dir or session")) };
    if let Some(prefix) = request.query.get("prefix") {
        return Ok(match command::candidates(&dir, session.as_deref(), prefix) {
            Ok(lines) => Reply::text(200, lines),
            Err(error) => Reply::text(400, error.to_string()),
        });
    }
    let text = request.query.get("q").map_or("", String::as_str);
    let lines = |_, ask| Ok(command::output(ask)?.lines().map(String::from).collect::<Vec<_>>());
    Ok(match command::complete(&dir, session.as_deref(), text, lines) {
        Ok(found) => object(json!(found)),
        Err(error) => Reply::text(400, error.to_string()),
    })
}

fn invoke(request: &Request) -> Reply {
    let id = match id(request) {
        Ok(id) => id,
        Err(reply) => return reply,
    };
    let Some((dir, session)) = place(request) else { return Reply::text(400, "no such dir or session") };
    invocation::start(id, dir, session, String::from_utf8_lossy(&request.body).into_owned());
    Reply::done()
}

fn upload(request: &Request) -> io::Result<Reply> {
    match request.query.get("name").filter(|name| plain(name)) {
        Some(name) => Ok(Reply::text(200, well::upload(name, &request.body)?.to_string_lossy())),
        None => Ok(Reply::text(400, "name may hold no slash and not start with a dot")),
    }
}

fn models() -> Reply {
    match well::models() {
        Ok(models) => ndjson(models.iter().map(|model| json!(model))),
        Err(e) => Reply::text(502, e.to_string()),
    }
}

fn stored() -> io::Result<Map<String, Value>> {
    match fs::read(well::config("host.json")) {
        Ok(bytes) => serde_json::from_slice(&bytes).map_err(io::Error::other),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(Map::new()),
        Err(e) => Err(e),
    }
}

fn host() -> io::Result<Reply> {
    let mut profile = stored()?;
    let hostname = fs::read_to_string("/proc/sys/kernel/hostname")?.trim().to_owned();
    if profile.get("name").and_then(Value::as_str).is_none_or(str::is_empty) {
        profile.insert("name".into(), hostname.clone().into());
    }
    profile.insert("hostname".into(), hostname.into());
    Ok(object(Value::Object(profile)))
}

fn valid(key: &str, value: &Value) -> bool {
    let icon = |name: &str| {
        !name.is_empty() && name.len() <= 64 && name.chars().all(|c| c.is_ascii_alphanumeric() || "-_:".contains(c))
    };
    match key {
        "name" => value.as_str().is_some_and(|name| name.chars().count() <= 64 && !name.chars().any(char::is_control)),
        "icon" => {
            value.is_null()
                || value["name"].as_str().is_some_and(icon)
                    && (value["tint"].is_null() || value["tint"].as_u64().is_some_and(|tint| tint <= u32::MAX.into()))
        }
        _ => false,
    }
}

fn set_icon(request: &Request) -> io::Result<Reply> {
    let Some(dir) = directory(request) else { return Ok(Reply::text(400, "dir must be a directory")) };
    let icon = serde_json::from_slice::<Value>(&request.body).ok().filter(|icon| valid("icon", icon));
    let Some(Ok(icon)) = icon.map(serde_json::from_value::<Option<Icon>>) else {
        return Ok(Reply::text(400, "expected an Iconify icon or null"));
    };
    well::depict(&dir, icon.as_ref())?;
    Ok(Reply::done())
}

fn set_host(request: &Request) -> io::Result<Reply> {
    let changes = match serde_json::from_slice(&request.body) {
        Ok(Value::Object(changes)) if changes.iter().all(|(key, value)| valid(key, value)) => changes,
        _ => return Ok(Reply::text(400, "expected a name of up to 64 characters and an Iconify icon")),
    };
    let _guard = HOST.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let mut profile = stored()?;
    profile.extend(changes);
    let path = well::config("host.json");
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let tmp = path.with_extension("tmp");
    fs::write(&tmp, Value::Object(profile).to_string())?;
    fs::rename(tmp, path)?;
    host()
}

fn fork(session: &Session, request: &Request) -> io::Result<Reply> {
    let end = request.query.get("end").and_then(|end| end.parse().ok());
    let ends = well::ends(&session.path)?;
    match end.filter(|end| ends.contains(end)) {
        Some(end) => Ok(Reply::text(200, Session::fork(&session.path, end)?.path.to_string_lossy())),
        None => Ok(Reply::text(400, "end must be where one of the session's turns ends")),
    }
}

fn recall(session: &Session, name: &str) -> io::Result<Reply> {
    if !plain(name) {
        return Ok(Reply::text(400, "bad name"));
    }
    match session.recall(name)? {
        Some(_) => Ok(Reply::done()),
        None => Ok(Reply::text(409, "already taken, or never queued")),
    }
}

fn delete(session: Session) -> io::Result<Reply> {
    for path in session.delete()? {
        let _ = fs::remove_dir_all(well::state("well-serve", &path));
    }
    Ok(Reply::done())
}

fn event(out: &mut impl Write, name: &str, id: Option<&str>, data: &str) -> io::Result<()> {
    let id = id.map_or(String::new(), |id| format!("id{}{id}\n", if id.is_empty() { "" } else { ": " }));
    write!(out, "event: {name}\n{id}data: {data}\n\n")
}

fn view(out: &mut TcpStream, session: &Session, request: &Request) -> io::Result<()> {
    let from = request.headers.get("last-event-id").or(request.query.get("from"));
    let mut follow = session.follow(from.and_then(|from| from.parse().ok()).unwrap_or(0))?;
    http::head(out, 200, "text/event-stream")?;
    out.write_all(b"\r\n")?;
    let mut beat = Instant::now();
    loop {
        for change in follow.poll()? {
            match change {
                Event::Reset => event(out, "reset", Some(""), "null")?,
                Event::Line(end, line) => event(out, "line", Some(&end.to_string()), &line.to_string())?,
                Event::Live(live) => event(out, "live", None, &json!(live).to_string())?,
                Event::Inbox(queued) => event(out, "inbox", None, &json!(queued).to_string())?,
                Event::Runner(pid) => event(out, "running", None, &json!(pid.is_some()).to_string())?,
            }
        }
        out.flush()?;
        well::process::wait(Some(HEARTBEAT.saturating_sub(beat.elapsed())), &follow.fds())?;
        if beat.elapsed() >= HEARTBEAT {
            out.write_all(b": still here\n\n")?;
            beat = Instant::now();
        }
    }
}

fn list(out: &mut TcpStream, mut listing: Listing) -> io::Result<()> {
    http::head(out, 200, "text/event-stream")?;
    out.write_all(b"\r\n")?;
    event(out, "sessions", None, &json!(listing.sessions()).to_string())?;
    let mut beat = Instant::now();
    loop {
        out.flush()?;
        for change in listing.wait(HEARTBEAT.saturating_sub(beat.elapsed()))? {
            match change {
                Listed::Session(summary) => event(out, "session", None, &json!(summary).to_string())?,
                Listed::Gone(path) => event(out, "gone", None, &json!(path).to_string())?,
            }
        }
        if beat.elapsed() >= HEARTBEAT {
            out.write_all(b": still here\n\n")?;
            beat = Instant::now();
        }
    }
}

fn ndjson(values: impl Iterator<Item = Value>) -> Reply {
    let lines: Vec<_> = values.map(|value| value.to_string() + "\n").collect();
    Reply { status: 200, kind: "application/x-ndjson", body: lines.concat().into_bytes() }
}

fn route(request: &Request, out: &mut TcpStream) -> io::Result<Option<Reply>> {
    let method = request.method.as_str();
    Ok(Some(match (method, request.path.as_str()) {
        ("GET", "/home") => {
            let _ = home::watch(out);
            return Ok(None);
        }
        ("GET", "/sessions") => {
            let _ = list(out, Listing::new()?);
            return Ok(None);
        }
        ("POST", "/sessions") => begin(request)?,
        ("GET", "/mentions") => mentions(request)?,
        ("POST", "/mentions") => bring(request)?,
        ("GET", "/commands") => complete(request)?,
        ("POST", "/commands") => invoke(request),
        ("POST", "/files") => upload(request)?,
        ("GET", "/models") => models(),
        ("GET", "/host") => host()?,
        ("PUT", "/host") => set_host(request)?,
        ("PUT", "/icon") => set_icon(request)?,
        (_, "/home" | "/sessions" | "/mentions" | "/commands" | "/files" | "/models" | "/host" | "/icon") => {
            Reply::text(405, "method not allowed")
        }
        (_, path) if let Some(id) = path.strip_prefix("/commands/") => {
            let Some(invocation) = invocation::find(id) else {
                return Ok(Some(Reply::text(404, "the host no longer knows this command")));
            };
            match method {
                "GET" => {
                    let _ = invocation::watch(&invocation, out);
                    return Ok(None);
                }
                "DELETE" => {
                    invocation.stop();
                    Reply::done()
                }
                _ => Reply::text(405, "method not allowed"),
            }
        }
        (_, path) => {
            let Some(rest) = path.strip_prefix("/session/") else { return Ok(Some(Reply::text(404, "not found"))) };
            let (rest, action) = split(rest);
            let create = method == "POST" && matches!(action, Action::Deliver);
            let Some(session) = session(rest, create) else { return Ok(Some(Reply::text(404, "no such session"))) };
            match (method, action) {
                ("GET", Action::View) => {
                    let _ = view(out, &session, request);
                    return Ok(None);
                }
                ("GET", Action::Image) => {
                    match request.query.get("src").and_then(|src| well::image_file(session.dir(), src)) {
                        Some((kind, body)) => Reply { status: 200, kind, body },
                        None => Reply::text(404, "no such image"),
                    }
                }
                ("DELETE", Action::View) => delete(session)?,
                ("POST", Action::Deliver) => deliver(&session, request)?,
                ("GET", Action::Tree) => ndjson(well::tree(&session.path)?.iter().map(|node| json!(node))),
                ("POST", Action::Fork) => fork(&session, request)?,
                ("DELETE", Action::Recall(name)) => recall(&session, name)?,
                ("POST", Action::Stop) if session.stop()? => match session.pending() {
                    true => wake(&session),
                    false => Reply::done(),
                },
                ("POST", Action::Stop) => Reply::text(409, "nobody is running it"),
                _ => Reply::text(405, "method not allowed"),
            }
        }
    }))
}

fn serve(mut stream: TcpStream) {
    let reply = match http::read(&stream) {
        Ok(request) => route(&request, &mut stream).unwrap_or_else(|e| Some(Reply::text(500, e.to_string()))),
        Err(e) => Some(Reply::text(400, e.to_string())),
    };
    if let Some(reply) = reply {
        let _ = http::send(&mut stream, reply);
    }
}

fn main() {
    let address = env::args().nth(1).unwrap_or_else(|| "127.0.0.1:7070".into());
    let listener = TcpListener::bind(&address).unwrap_or_else(|e| {
        eprintln!("well-serve: {address}: {e}");
        process::exit(1);
    });
    let _awake = well::process::stay_awake("well-serve", "Serving sessions");
    for stream in listener.incoming().flatten() {
        thread::spawn(move || serve(stream));
    }
}
