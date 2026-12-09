use crate::{
    Result,
    process::{self, Exit},
    runner::{Kind, Server},
    session::{self, Settings},
    var,
};
use serde_json::{Value, json};
use std::{collections::BTreeMap, collections::HashSet, process::Command, time::Duration};

pub struct Reply {
    pub items: Vec<Value>,
    pub usage: Value,
}

fn input(lines: &[Value]) -> Vec<&Value> {
    let (mut input, mut held, mut open) = (vec![], vec![], HashSet::new());
    for line in lines.iter().filter(|line| !session::is_well(line)) {
        match session::kind(line) {
            "function_call" => _ = open.insert(&line["call_id"]),
            "function_call_output" => _ = open.remove(&line["call_id"]),
            _ => {}
        }
        if session::is_user(line) && !open.is_empty() {
            held.push(line);
        } else {
            input.push(line);
        }
        if open.is_empty() {
            input.append(&mut held);
        }
    }
    input.extend(held);
    input
}

fn body(lines: &[Value], instructions: &str, model: &str, settings: &Settings) -> Value {
    let mut body = json!({
        "model": model, "instructions": instructions, "input": input(lines),
        "stream": true, "store": false, "include": ["reasoning.encrypted_content"],
        "reasoning": {"summary": "auto"}, "parallel_tool_calls": true,
        "tools": [{"type": "function", "name": "bash", "description": "view_image PATH… shows you images", "strict": false,
            "parameters": {"type": "object", "properties": {"command": {"type": "string"}, "timeoutMs": {"type": "integer"}},
                "required": ["command"], "additionalProperties": false}}]
    });
    if let Some(effort) = &settings.effort {
        body["reasoning"]["effort"] = effort.as_str().into();
    }
    body
}

fn curl() -> Result<Command> {
    let base = var("BASE_URL")?.ok_or("WELL_BASE_URL is not set")?;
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

pub fn reply(lines: &[Value], instructions: &str, settings: &Settings, live: &Server) -> Result<Reply> {
    let model = settings.model.as_deref().ok_or("the session has no model; set WELL_MODEL")?;
    let mut curl = curl()?;
    let (mut pending, mut data, mut errors) = (vec![], String::new(), vec![]);
    let (mut done, mut completed) = (BTreeMap::new(), None);
    let mut event = |mut event: Value| -> Result<()> {
        let item = &event["item"];
        match event["type"].as_str().unwrap_or("") {
            "response.output_item.added" => {
                let id = item["id"].as_str().unwrap_or("");
                match item["type"].as_str() {
                    Some("reasoning") => live.start(Kind::Thought, id),
                    Some("message") => live.start(Kind::Agent, id),
                    Some("function_call") => live.start(Kind::Call, id),
                    _ => {}
                }
            }
            "response.output_item.done" => {
                if item["type"] == "function_call" {
                    live.push(&session::command(item));
                }
                done.insert(event["output_index"].as_u64().unwrap_or(0), item.clone());
            }
            "response.reasoning_summary_part.added" if event["summary_index"].as_u64() > Some(0) => live.push("\n\n"),
            "response.output_text.delta"
            | "response.refusal.delta"
            | "response.reasoning_summary_text.delta"
            | "response.reasoning_text.delta" => live.push(event["delta"].as_str().unwrap_or("")),
            "response.completed" => completed = Some(event["response"].take()),
            "response.failed" | "response.incomplete" | "error" => return Err(format!("Responses API: {event}").into()),
            _ => {}
        }
        Ok(())
    };
    let request = serde_json::to_vec(&body(lines, instructions, model, settings))?;
    let exit = process::run(&mut curl, Some(request), Duration::from_secs(610), |stderr, bytes| {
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
        "type": "well.usage",
        "model": response["model"].as_str().unwrap_or(model),
        "input_tokens": tokens["input_tokens"],
        "output_tokens": tokens["output_tokens"],
    });
    if let Some(cached) = tokens["input_tokens_details"]["cached_tokens"].as_u64() {
        usage["cached_tokens"] = cached.into();
    }
    Ok(Reply { items, usage })
}
