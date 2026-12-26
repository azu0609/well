use base64::{Engine, prelude::BASE64_STANDARD};
use std::{
    env,
    io::{self, Write},
    process::{Command, Stdio},
};

fn tools<'a>(wayland: &'a [&'a str], x11: &'a [&'a str]) -> impl Iterator<Item = Command> + 'a {
    [("WAYLAND_DISPLAY", wayland), ("DISPLAY", x11)]
        .into_iter()
        .filter(|(display, _)| env::var_os(display).is_some())
        .map(|(_, argv)| {
            let mut tool = Command::new(argv[0]);
            tool.args(&argv[1..]).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
            tool
        })
}

pub fn copy(text: &str) -> io::Result<()> {
    for mut tool in tools(&["wl-copy"], &["xclip", "-selection", "clipboard"]) {
        let Ok(mut child) = tool.stdin(Stdio::piped()).spawn() else { continue };
        let written = child.stdin.take().unwrap().write_all(text.as_bytes());
        if child.wait()?.success() && written.is_ok() {
            return Ok(());
        }
    }
    let mut out = io::stdout();
    write!(out, "\x1b]52;c;{}\x07", BASE64_STANDARD.encode(text))?;
    out.flush()
}

pub fn image() -> Option<Vec<u8>> {
    tools(
        &["wl-paste", "--no-newline", "--type", "image/png"],
        &["xclip", "-selection", "clipboard", "-target", "image/png", "-out"],
    )
    .filter_map(|mut tool| tool.stdout(Stdio::piped()).output().ok())
    .find(|output| output.status.success() && !output.stdout.is_empty())
    .map(|output| output.stdout)
}
