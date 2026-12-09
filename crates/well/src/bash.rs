use crate::{
    clock,
    inbox::Inbox,
    process::{self, Exit},
    runner,
};
use serde::Deserialize;
use std::{
    collections::VecDeque,
    fs::{self, File},
    io::{self, Write},
    path::{Path, PathBuf},
    process::Command,
    time::Duration,
};

const LIMIT: usize = 64 * 1024;

const PREAMBLE: &str = r#"export -n WELL_COMMAND
command -v direnv >/dev/null && eval "$(DIRENV_LOG_FORMAT= direnv export bash)"
view_image() { realpath -e -- "$@" >>"$WELL_VIEW"; }
export -f view_image
exec 2>&1
eval "$WELL_COMMAND""#;

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Args {
    command: String,
    #[serde(rename = "timeoutMs")]
    timeout_ms: Option<u64>,
}

pub fn run(arguments: &str, session: &Path, mut live: impl FnMut(&str)) -> (String, Vec<PathBuf>) {
    let args: Args = match serde_json::from_str(arguments) {
        Ok(args) => args,
        Err(e) => return (format!("[invalid arguments: {e}]"), vec![]),
    };
    let view = runner::socket(session).with_extension("view");
    let _ = fs::remove_file(&view);
    let timeout = args.timeout_ms.unwrap_or(120_000);
    let mut bash = Command::new("bash");
    bash.args(["-c", PREAMBLE]).current_dir(session.parent().unwrap());
    bash.env("WELL_COMMAND", &args.command).env("WELL_SESSION", session).env("WELL_VIEW", &view);
    bash.envs([("TERM", "dumb"), ("NO_COLOR", "1")]);
    let (mut head, mut tail, mut total) = (vec![], VecDeque::new(), 0);
    let mut whole = None;
    let exit = process::run(&mut bash, None, Duration::from_millis(timeout), |stderr, bytes| {
        if stderr {
            return Ok(());
        }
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
        Ok(Exit::TimedOut) => text.push_str(&format!("\n[timed out after {timeout} ms; process group killed]")),
        Ok(Exit::Stopped) => text.push_str("\n[stopped by user; process group killed]"),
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
