use serde::Serialize;
use serde_json::Value;
use std::collections::HashSet;

#[derive(Serialize, Clone, Copy, PartialEq, Eq, Debug, Default)]
#[serde(rename_all = "lowercase")]
pub enum State {
    Owed,
    #[default]
    Idle,
    Stopped,
    Failed,
}

impl State {
    pub fn ended(step: &Value) -> Option<State> {
        match step {
            step if step["stopped"] == true => Some(State::Stopped),
            step if step.get("failed").is_some() => Some(State::Failed),
            _ => None,
        }
    }
}

pub fn fnv(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325, |hash, &b| (hash ^ b as u64).wrapping_mul(0x100000001b3))
}

pub fn hue(session: &str) -> u8 {
    1 + (fnv(session.as_bytes()) % 6) as u8
}

pub fn kind(line: &Value) -> &str {
    line["type"].as_str().unwrap_or("")
}

pub fn is_well(line: &Value) -> bool {
    kind(line).starts_with("well.")
}

pub fn is_user(line: &Value) -> bool {
    line["role"] == "user"
}

pub fn is_agent(line: &Value) -> bool {
    line["role"] == "assistant"
}

pub fn id(line: &Value) -> Option<&str> {
    let key = if kind(line) == "function_call_output" { "call_id" } else { "id" };
    line[key].as_str()
}

pub fn context(lines: &[Value]) -> &[Value] {
    let start = lines.iter().rposition(|line| kind(line) == "well.compact").unwrap_or(0);
    &lines[start..]
}

pub fn open_calls(lines: &[Value]) -> Vec<&Value> {
    let lines = context(lines);
    let answered: HashSet<_> =
        lines.iter().filter(|line| kind(line) == "function_call_output").map(|line| &line["call_id"]).collect();
    lines.iter().filter(|line| kind(line) == "function_call" && !answered.contains(&line["call_id"])).collect()
}

pub fn owes(item: &Value) -> bool {
    is_user(item) || kind(item) == "function_call_output"
}

pub fn committed(lines: &[Value]) -> &[Value] {
    let end = lines.iter().rposition(is_well);
    &lines[..end.map_or(0, |end| end + 1)]
}

pub fn state(lines: &[Value]) -> State {
    let lines = committed(lines);
    let ended = lines.iter().rfind(|line| kind(line) == "well.step").and_then(State::ended);
    let owed = !open_calls(lines).is_empty() || lines.iter().rfind(|line| !is_well(line)).is_some_and(owes);
    ended.unwrap_or(if owed { State::Owed } else { State::Idle })
}

pub fn unread(lines: &[Value]) -> bool {
    let mark = lines.iter().rfind(|line| matches!(kind(line), "well.step" | "well.seen"));
    mark.is_some_and(|line| kind(line) == "well.step")
}

pub fn texts(parts: &Value, kind: &str) -> String {
    let parts = parts.as_array().into_iter().flatten().filter(|part| part["type"] == kind);
    parts.filter_map(|part| part["text"].as_str()).collect::<Vec<_>>().join("\n\n")
}

pub fn text(line: &Value) -> String {
    if is_user(line) {
        line["content"][0]["text"].as_str().unwrap_or("").to_owned()
    } else {
        texts(&line["content"], "output_text")
    }
}

pub fn output(line: &Value) -> String {
    match &line["output"] {
        Value::String(text) => text.clone(),
        parts => texts(parts, "input_text"),
    }
}

pub fn args(call: &Value) -> String {
    let arguments = call["arguments"].as_str().unwrap_or("");
    let Ok(parsed) = serde_json::from_str::<Value>(arguments) else { return arguments.to_owned() };
    match &parsed {
        Value::String(text) => text.clone(),
        Value::Object(map) if map.is_empty() => String::new(),
        Value::Object(map) if map.len() == 1 => match map.values().next() {
            Some(Value::String(text)) => text.clone(),
            _ => parsed.to_string(),
        },
        _ => parsed.to_string(),
    }
}

pub fn joined(name: &str, args: &str) -> String {
    format!("{name} {args}").trim().to_owned()
}

pub fn summary(call: &Value) -> String {
    joined(call["name"].as_str().unwrap_or(""), &args(call))
}

pub fn parse(line: &str) -> Option<Value> {
    serde_json::from_str(line).ok().filter(Value::is_object)
}
