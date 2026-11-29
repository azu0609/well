use crate::Result;
use serde_json::{Value, json};
use std::{collections::HashSet, fs, io::Write, path::Path};

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind {
    User,
    Thought,
    Agent,
    Call,
    Output,
    Error,
}

pub enum Next {
    Call(Value),
    Reply,
    Idle,
}

pub fn load(path: &Path) -> Result<Vec<Value>> {
    let text = fs::read_to_string(path)?;
    let items = text.lines().filter(|line| !line.trim().is_empty()).map(serde_json::from_str);
    Ok(items.collect::<serde_json::Result<_>>()?)
}

pub fn append(path: &Path, item: &Value) -> Result<()> {
    let mut line = serde_json::to_vec(item)?;
    line.push(b'\n');
    let mut file = fs::OpenOptions::new().create(true).append(true).open(path)?;
    file.write_all(&line)?;
    Ok(file.sync_data()?)
}

pub fn user(text: &str) -> Value {
    json!({"role": "user", "content": text})
}

pub fn output(call: &Value, text: &str) -> Value {
    json!({"type": "function_call_output", "call_id": call["call_id"], "output": text})
}

pub fn next(items: &[Value]) -> Next {
    let answered: HashSet<_> =
        items.iter().filter(|item| item["type"] == "function_call_output").map(|item| &item["call_id"]).collect();
    if let Some(call) =
        items.iter().find(|item| item["type"] == "function_call" && !answered.contains(&item["call_id"]))
    {
        return Next::Call(call.clone());
    }
    match items.last() {
        Some(item) if item["role"] == "user" || item["type"] == "function_call_output" => Next::Reply,
        _ => Next::Idle,
    }
}

pub fn command(call: &Value) -> String {
    let arguments = call["arguments"].as_str().unwrap_or("");
    let parsed: Value = serde_json::from_str(arguments).unwrap_or_default();
    parsed["command"].as_str().unwrap_or(arguments).to_owned()
}

pub fn blocks(items: &[Value]) -> Vec<(Kind, String)> {
    let texts = |parts: &Value, typ: &str| {
        let parts = parts.as_array().into_iter().flatten().filter(|part| part["type"] == typ);
        parts.filter_map(|part| part["text"].as_str()).collect::<Vec<_>>().join("\n\n")
    };
    let block = |item: &Value| match item["type"].as_str() {
        _ if item["role"] == "user" => Some((
            Kind::User,
            item["content"].as_str().map_or_else(|| texts(&item["content"], "input_text"), Into::into),
        )),
        Some("message") => Some((Kind::Agent, texts(&item["content"], "output_text"))),
        Some("reasoning") => Some((Kind::Thought, texts(&item["summary"], "summary_text"))),
        Some("function_call") => Some((Kind::Call, command(item))),
        Some("function_call_output") => Some((Kind::Output, item["output"].as_str().unwrap_or("").into())),
        _ => None,
    };
    items.iter().filter_map(block).filter(|(_, text)| !text.trim().is_empty()).collect()
}
