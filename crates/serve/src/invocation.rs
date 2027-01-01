use crate::{HEARTBEAT, event, http};
use serde_json::json;
use std::{
    collections::BTreeMap,
    io::{self, Write},
    path::PathBuf,
    sync::{Arc, Mutex},
    time::Duration,
};
use well::Invocation;

const KEPT: Duration = Duration::from_secs(60 * 60);
static INVOCATIONS: Mutex<BTreeMap<String, Arc<Invocation>>> = Mutex::new(BTreeMap::new());

fn current(invocation: &Invocation) -> bool {
    invocation.finished().is_none_or(|end| end.at.elapsed() < KEPT)
}

pub fn start(id: &str, dir: PathBuf, session: Option<PathBuf>, text: String) {
    let mut invocations = INVOCATIONS.lock().unwrap();
    invocations.retain(|_, invocation| current(invocation));
    invocations.entry(id.into()).or_insert_with(|| Invocation::start(dir, session, text));
}

pub fn find(id: &str) -> Option<Arc<Invocation>> {
    INVOCATIONS.lock().unwrap().get(id).filter(|i| current(i)).cloned()
}

pub fn watch(invocation: &Invocation, out: &mut impl Write) -> io::Result<()> {
    http::head(out, 200, "text/event-stream")?;
    out.write_all(b"\r\n")?;
    let mut sent = 0;
    loop {
        out.flush()?;
        let (output, end) = invocation.wait(sent, HEARTBEAT);
        if !output.is_empty() {
            sent += output.len();
            event(out, "output", None, &json!(output).to_string())?;
        } else if end.is_none() {
            out.write_all(b": still here\n\n")?;
        }
        if let Some(end) = end {
            let effect = match &end.result {
                Ok(effect) => effect,
                Err(error) => return event(out, "failed", None, &json!(error).to_string()),
            };
            let data = json!({
                "open": effect.open,
                "inbox": effect.inbox.iter().cloned().map(well::Entry::into_json).collect::<Vec<_>>(),
                "input": effect.input,
                "clipboard": effect.clipboard,
                "quit": effect.quit,
            });
            return event(out, "done", None, &data.to_string());
        }
    }
}
