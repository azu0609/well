use crate::{
    clock, config,
    inbox::Inbox,
    process::{self, Exit},
    runner,
};
use std::{
    collections::{BTreeMap, VecDeque},
    env,
    fs::{self, File},
    io::{self, Write},
    os::unix::fs::PermissionsExt,
    path::{Path, PathBuf},
    process::Command,
    time::Duration,
};

const LIMIT: usize = 64 * 1024;

pub fn find() -> BTreeMap<String, PathBuf> {
    let data = env::var("XDG_DATA_DIRS").ok().filter(|dirs| !dirs.is_empty());
    let data = data.unwrap_or_else(|| "/usr/local/share:/usr/share".into());
    let dirs = [config("tools.d")].into_iter().chain(data.split(':').map(|dir| Path::new(dir).join("well/tools.d")));
    let mut found = BTreeMap::new();
    for entry in dirs.flat_map(fs::read_dir).flatten().flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        if !name.starts_with('.') {
            found.entry(name).or_insert(entry.path());
        }
    }
    found.retain(|_, path| {
        fs::metadata(path).is_ok_and(|meta| meta.is_file() && meta.permissions().mode() & 0o111 != 0)
    });
    found
}

pub fn run(program: &Path, arguments: &str, session: &Path, mut live: impl FnMut(&str)) -> (String, Vec<PathBuf>) {
    let view = runner::socket(session).with_extension("view");
    let _ = fs::remove_file(&view);
    let mut tool = Command::new(program);
    tool.current_dir(session.parent().unwrap()).env("WELL_SESSION", session).env("WELL_VIEW", &view);
    tool.envs([("TERM", "dumb"), ("NO_COLOR", "1")]);
    let (mut head, mut tail, mut total) = (vec![], VecDeque::new(), 0);
    let mut whole = None;
    let exit = process::run(&mut tool, Some(arguments.into()), Duration::MAX, |_, bytes| {
        if total <= LIMIT && total + bytes.len() > LIMIT {
            whole = keep(session, &[&head, tail.make_contiguous()]).ok();
        }
        if let Some((path, file)) = &mut whole
            && file.write_all(bytes).is_err()
        {
            let _ = fs::remove_file(path);
            whole = None;
        }
        if total < LIMIT {
            live(&String::from_utf8_lossy(&bytes[..bytes.len().min(LIMIT - total)]));
        }
        total += bytes.len();
        let n = bytes.len().min(LIMIT / 2 - head.len());
        head.extend_from_slice(&bytes[..n]);
        tail.extend(&bytes[n..]);
        tail.drain(..tail.len().saturating_sub(LIMIT / 2));
        Ok(())
    });
    let mut text = String::from_utf8_lossy(&head).into_owned();
    if total > LIMIT {
        let left = total - LIMIT;
        text.push_str(&match &whole {
            Some((path, _)) => format!("\n[… {left} bytes left out; all of the output is in {}]\n", path.display()),
            None => format!("\n[… {left} bytes left out …]\n"),
        });
    }
    text.push_str(&String::from_utf8_lossy(tail.make_contiguous()));
    match exit {
        Ok(Exit::Code(0)) => {}
        Ok(Exit::Code(code)) => text.push_str(&format!("\n[exit {code}]")),
        Ok(Exit::Stopped | Exit::TimedOut) => text.push_str("\n[stopped by user; process group killed]"),
        Err(e) => text.push_str(&format!("\n[error: {e}]")),
    }
    let viewed = fs::read_to_string(&view).unwrap_or_default().lines().map(PathBuf::from).collect();
    let _ = fs::remove_file(view);
    (text, viewed)
}

fn keep(session: &Path, kept: &[&[u8]]) -> io::Result<(PathBuf, File)> {
    let name = clock::format(clock::now(), c"%F-%H%M%S.txt");
    let (path, mut file) = Inbox::of(session).new_file("output", &name)?;
    kept.iter().try_for_each(|bytes| file.write_all(bytes))?;
    Ok((path, file))
}
