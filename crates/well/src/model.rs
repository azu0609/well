use crate::{
    Result,
    live::Stream,
    process::{self, Exit},
    runner::Server,
    session::{self, Settings},
    var,
};
use serde::Serialize;
use serde_json::{Value, json};
use std::{collections::BTreeMap, collections::HashSet, process::Command, time::Duration};

pub struct Reply {
    pub items: Vec<Value>,
    pub usage: Value,
}

pub fn developer(note: &str) -> Value {
    json!({"type": "message", "role": "developer", "content": [{"type": "input_text", "text": note}]})
}

fn input(lines: &[Value]) -> Vec<Value> {
    let (mut input, mut held, mut open) = (vec![], vec![], HashSet::new());
    for line in session::context(lines) {
        match session::kind(line) {
            "well.compact" => {
                input.push(developer(
                    "Your context was reset, but this is the same session. Look back in your own session file \
                     ($WELL_SESSION, JSON Lines) before the last well.compact to pick up where you left off. \
                     Read only the parts you need.",
                ));
                continue;
            }
            _ if session::is_well(line) => continue,
            "function_call" => _ = open.insert(&line["call_id"]),
            "function_call_output" => _ = open.remove(&line["call_id"]),
            _ => {}
        }
        if session::kind(line) == "message" && !session::is_agent(line) && !open.is_empty() {
            held.push(line.clone());
        } else {
            input.push(line.clone());
        }
        if open.is_empty() {
            input.append(&mut held);
        }
    }
    input.extend(held);
    input
}

fn body(lines: &[Value], instructions: &str, tools: &[Value], model: &str, settings: &Settings) -> Value {
    let mut body = json!({
        "model": model, "instructions": instructions,
        "stream": true, "store": false, "include": ["reasoning.encrypted_content"],
        "reasoning": {"summary": "auto"}, "parallel_tool_calls": true, "tools": tools
    });
    body["input"] = input(lines).into();
    if let Some(effort) = &settings.effort {
        body["reasoning"]["effort"] = effort.as_str().into();
    }
    body
}

fn endpoint(path: &str) -> Result<Command> {
    let base = var("BASE_URL")?.ok_or("WELL_BASE_URL is not set")?;
    let mut curl = Command::new("curl");
    curl.args(["--disable", "--silent", "--show-error", "--fail-with-body", "--connect-timeout", "15"]);
    curl.args(["--url", &format!("{}/{path}", base.trim_end_matches('/'))]);
    if let Some(key) = var("API_KEY")? {
        curl.env("WELL_KEY", key);
        curl.args(["--variable", "%WELL_KEY", "--expand-header", "Authorization: Bearer {{WELL_KEY}}"]);
    }
    Ok(curl)
}

fn curl() -> Result<Command> {
    let mut curl = endpoint("responses")?;
    curl.args(["--no-buffer", "--max-time", "600", "--data-binary", "@-"]);
    curl.args(["--header", "Content-Type: application/json", "--header", "Accept: text/event-stream"]);
    Ok(curl)
}

#[derive(Serialize)]
pub struct Model {
    pub model: String,
    pub context: Option<u64>,
}

pub fn models() -> Result<Vec<Model>> {
    let mut curl = endpoint("models?limit=1000")?;
    let listed = curl.args(["--max-time", "8", "--header", "anthropic-version: 2026-10-21"]).output()?;
    if !listed.status.success() {
        let said = String::from_utf8_lossy(if listed.stdout.is_empty() { &listed.stderr } else { &listed.stdout });
        return Err(format!("curl {}: {}", listed.status, said.trim()).into());
    }
    let listed: Value = serde_json::from_slice(&listed.stdout)?;
    let models = listed["data"].as_array().into_iter().flatten().filter_map(|model| {
        let context = model["max_input_tokens"].as_u64().filter(|&n| n > 0);
        Some(Model { model: model["id"].as_str()?.into(), context })
    });
    let mut models: Vec<_> = models.collect();
    models.sort_by(|a, b| a.model.cmp(&b.model));
    Ok(models)
}

pub fn reply(
    lines: &[Value],
    instructions: &str,
    tools: &[Value],
    settings: &Settings,
    live: &Server,
) -> Result<Reply> {
    let model = settings.model.as_deref().ok_or("the session has no model; use /model or send a well.set")?;
    let mut curl = curl()?;
    let (mut pending, mut data, mut errors) = (vec![], String::new(), vec![]);
    let (mut done, mut completed) = (BTreeMap::new(), None);
    let mut event = |mut event: Value| -> Result<()> {
        let item = &event["item"];
        let id = event["item_id"].as_str().unwrap_or("");
        match event["type"].as_str().unwrap_or("") {
            "response.output_item.added" => {
                let id = item["id"].as_str().unwrap_or("");
                match item["type"].as_str() {
                    Some("reasoning") => live.start(Stream::Thought, id, ""),
                    Some("message") => live.start(Stream::Agent, id, ""),
                    Some("function_call") => live.start(Stream::Call, id, item["name"].as_str().unwrap_or("")),
                    _ => {}
                }
            }
            "response.output_item.done" => {
                if item["type"] == "function_call" {
                    live.push(item["id"].as_str().unwrap_or(""), &session::args(item));
                }
                done.insert(event["output_index"].as_u64().unwrap_or(0), item.clone());
            }
            "response.reasoning_summary_part.added" if event["summary_index"].as_u64() > Some(0) => {
                live.push(id, "\n\n")
            }
            "response.output_text.delta"
            | "response.refusal.delta"
            | "response.reasoning_summary_text.delta"
            | "response.reasoning_text.delta"
            | "response.reasoning.delta" => live.push(id, event["delta"].as_str().unwrap_or("")),
            "response.completed" => completed = Some(event["response"].take()),
            "response.failed" | "response.incomplete" | "error" => return Err(format!("Responses API: {event}").into()),
            _ => {}
        }
        Ok(())
    };
    let request = serde_json::to_vec(&body(lines, instructions, tools, model, settings))?;
    let exit = process::run(&mut curl, Some(request), Duration::from_secs(610), &process::STOP, |stderr, bytes| {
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
    })?;
    match exit {
        Exit::Code(0) => {}
        Exit::Stopped => return Err("stopped".into()),
        Exit::TimedOut => return Err("the request timed out".into()),
        Exit::Code(code) => {
            let tail = String::from_utf8_lossy(&pending);
            return Err(format!("curl exited {code}: {}{tail}", String::from_utf8_lossy(&errors)).into());
        }
    }
    let mut response = completed.ok_or("the stream ended without response.completed")?;
    let items = match response["output"].take() {
        Value::Array(output) if !output.is_empty() => output,
        _ => done.into_values().collect(),
    };
    let tokens = &response["usage"];
    let mut usage = json!({
        "model": response["model"].as_str().unwrap_or(model),
        "input_tokens": tokens["input_tokens"],
        "output_tokens": tokens["output_tokens"],
    });
    if let Some(cached) = tokens["input_tokens_details"]["cached_tokens"].as_u64() {
        usage["cached_tokens"] = cached.into();
    }
    Ok(Reply { items, usage })
}
