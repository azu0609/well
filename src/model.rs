use crate::{
    Result,
    process::{self, Exit},
    session::{self, Kind},
};
use serde_json::{Value, json};
use std::{collections::BTreeMap, env, fs, process::Command, sync::atomic::AtomicBool, time::Duration};

pub enum Live {
    Start(Kind),
    Text(String),
}

pub fn var(name: &str) -> Result<Option<String>> {
    for name in [format!("WELL_{name}"), format!("OPENAI_{name}")] {
        if let Some(value) = env::var(&name).ok().filter(|value| !value.is_empty()) {
            return Ok(Some(value));
        }
        if let Ok(file) = env::var(format!("{name}_FILE")) {
            let value = fs::read_to_string(&file).map_err(|e| format!("{name}_FILE={file}: {e}"))?;
            return Ok(Some(value.trim().to_owned()));
        }
    }
    Ok(None)
}

fn body(items: &[Value], instructions: &str) -> Result<Value> {
    let mut body = json!({
        "model": var("MODEL")?.ok_or("WELL_MODEL is not set")?,
        "instructions": instructions, "input": session::input(items),
        "stream": true, "store": false, "include": ["reasoning.encrypted_content"],
        "reasoning": {"summary": "auto"}, "parallel_tool_calls": true,
        "tools": [{"type": "function", "name": "bash", "strict": false,
            "parameters": {"type": "object", "properties": {"command": {"type": "string"}, "timeoutMs": {"type": "integer"}},
                "required": ["command"], "additionalProperties": false}}]
    });
    if let Some(effort) = var("EFFORT")? {
        body["reasoning"]["effort"] = effort.into();
    }
    Ok(body)
}

fn curl() -> Result<Command> {
    let base = var("BASE_URL")?.unwrap_or_else(|| "http://127.0.0.1:8317/v1".into());
    let mut curl = Command::new("curl");
    curl.args(["--disable", "--silent", "--show-error", "--fail-with-body", "--no-buffer"]);
    curl.args(["--connect-timeout", "15", "--max-time", "600", "--data-binary", "@-"]);
    curl.args(["--header", "Content-Type: application/json", "--header", "Accept: text/event-stream"]);
    curl.args(["--url", &format!("{}/responses", base.trim_end_matches('/'))]);
    if let Some(key) = var("API_KEY")? {
        curl.env("WELL_KEY", key);
        curl.args(["--variable", "%WELL_KEY", "--expand-header", "Authorization: Bearer {{WELL_KEY}}"]);
    }
    Ok(curl)
}

pub fn reply(
    items: &[Value],
    instructions: &str,
    cancel: &AtomicBool,
    mut live: impl FnMut(Live),
) -> Result<Vec<Value>> {
    let (mut pending, mut data, mut errors) = (vec![], String::new(), vec![]);
    let (mut done, mut completed) = (BTreeMap::new(), None);
    let mut event = |mut event: Value| -> Result<()> {
        let index = event["output_index"].as_u64().unwrap_or(0);
        let item = &event["item"];
        match event["type"].as_str().unwrap_or("") {
            "response.output_item.added" => match item["type"].as_str() {
                Some("reasoning") => live(Live::Start(Kind::Thought)),
                Some("message") => live(Live::Start(Kind::Agent)),
                Some("function_call") => live(Live::Start(Kind::Call)),
                _ => {}
            },
            "response.output_item.done" => {
                if item["type"] == "function_call" {
                    live(Live::Text(session::command(item)));
                }
                done.insert(index, item.clone());
            }
            "response.reasoning_summary_part.added" if event["summary_index"].as_u64() > Some(0) => {
                live(Live::Text("\n\n".into()))
            }
            "response.output_text.delta"
            | "response.refusal.delta"
            | "response.reasoning_summary_text.delta"
            | "response.reasoning_text.delta" => live(Live::Text(event["delta"].as_str().unwrap_or("").into())),
            "response.completed" => completed = Some(event["response"].take()),
            "response.failed" | "response.incomplete" | "error" => return Err(format!("Responses API: {event}").into()),
            _ => {}
        }
        Ok(())
    };
    let exit = process::run(
        &mut curl()?,
        Some(serde_json::to_vec(&body(items, instructions)?)?),
        Duration::from_secs(610),
        cancel,
        |stderr, bytes| {
            if stderr {
                errors.extend_from_slice(bytes);
                return Ok(());
            }
            pending.extend_from_slice(bytes);
            while let Some(end) = pending.iter().position(|&b| b == b'\n') {
                let line = String::from_utf8(pending.drain(..=end).collect())?;
                let line = line.trim_end();
                if let Some(chunk) = line.strip_prefix("data:") {
                    data.push_str(chunk.strip_prefix(' ').unwrap_or(chunk));
                } else if line.is_empty() && !data.is_empty() {
                    let raw = std::mem::take(&mut data);
                    if raw != "[DONE]" {
                        event(serde_json::from_str(&raw)?)?;
                    }
                }
            }
            Ok(())
        },
    )?;
    match exit {
        Exit::Code(0) => {}
        Exit::Cancelled => return Err("Cancelled".into()),
        Exit::TimedOut => return Err("The request timed out".into()),
        Exit::Code(code) => {
            let tail = String::from_utf8_lossy(&pending);
            return Err(format!("curl exited {code}: {}{tail}", String::from_utf8_lossy(&errors)).into());
        }
    }
    let output = completed.ok_or("The stream ended without response.completed")?["output"].take();
    Ok(match output {
        Value::Array(output) if !output.is_empty() => output,
        _ => done.into_values().collect(),
    })
}
