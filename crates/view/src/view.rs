use crate::{
    Live, Stream,
    line::{self, State, kind},
};
use serde_json::Value;
use std::mem;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Status {
    Waiting,
    Running,
    Passed,
    Failed,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind {
    From(u8),
    User(Option<u8>),
    Brought(Option<u8>),
    Queued,
    Command(Status),
    Said(Status),
    Agent,
    Thought,
    Call(Status),
    Output(Status),
    Error,
    Note,
    Ended(u64),
}

pub type Block = (Kind, String);

#[derive(Clone, Copy, Debug)]
pub struct Usage {
    pub input: u64,
    pub output: u64,
    pub cached: Option<u64>,
    pub context: u64,
}

#[derive(Default)]
pub struct View {
    pub state: State,
    pub usage: Option<Usage>,
    pub sets: Vec<Value>,
    pub unread: bool,
    calls: Vec<Value>,
    step: Vec<Value>,
    owes: bool,
}

impl View {
    pub fn push(&mut self, line: Value) -> Vec<Block> {
        match kind(&line) {
            "well.set" => self.sets.push(line),
            "well.seen" => self.unread = false,
            "well.compact" => {
                if let Some(usage) = &mut self.usage {
                    usage.context = 0;
                }
                return vec![(Kind::Note, "context compacted".into())];
            }
            "well.step" => {
                self.unread = true;
                return self.commit(&line);
            }
            _ => self.step.push(line),
        }
        vec![]
    }

    pub fn pending(&self, live: &[Live]) -> Vec<Block> {
        let call = |live: &Live| self.calls.iter().position(|call| call["call_id"] == live.id.as_str());
        let mut blocks = vec![];
        for (i, held) in self.calls.iter().enumerate() {
            let output: Vec<_> = live.iter().filter(|live| call(live) == Some(i)).map(streaming).collect();
            let status = if output.is_empty() { Status::Waiting } else { Status::Running };
            blocks.push(call_block(held, status));
            blocks.extend(output);
        }
        blocks.extend(live.iter().filter(|live| call(live).is_none()).map(streaming));
        blocks
    }

    pub fn finish(&mut self) -> Vec<Block> {
        self.calls.drain(..).map(|call| call_block(&call, Status::Waiting)).collect()
    }

    fn commit(&mut self, step: &Value) -> Vec<Block> {
        let status = if step["code"] == 0 { Status::Passed } else { Status::Failed };
        let mut blocks = vec![];
        for item in mem::take(&mut self.step).into_iter().filter(|item| !line::is_well(item)) {
            self.owes = line::owes(&item);
            match kind(&item) {
                "function_call" => self.calls.push(item),
                "function_call_output" => {
                    let call = self.calls.iter().position(|call| call["call_id"] == item["call_id"]);
                    blocks.extend(call.map(|i| call_block(&self.calls.remove(i), status)));
                    blocks.push((Kind::Output(status), line::output(&item)));
                }
                _ => blocks.extend(blocks_of(&item, step["from"].as_str())),
            }
        }
        if step.get("input_tokens").is_some() {
            self.count(step);
        }
        let owed = !self.calls.is_empty() || self.owes;
        self.state = State::ended(step).unwrap_or(if owed { State::Owed } else { State::Idle });
        blocks.extend(step["failed"].as_str().map(|failed| (Kind::Error, failed.into())));
        if step["stopped"] == true {
            blocks.push((Kind::Note, "stopped".into()));
        }
        if self.state != State::Owed
            && let Some(time) = step["time"].as_u64()
        {
            blocks.push((Kind::Ended(time), String::new()));
        }
        blocks
    }

    fn count(&mut self, reply: &Value) {
        let tokens = |key: &str| reply[key].as_u64();
        let so_far = self.usage.unwrap_or(Usage { input: 0, output: 0, cached: Some(0), context: 0 });
        self.usage = Some(Usage {
            input: so_far.input + tokens("input_tokens").unwrap_or(0),
            output: so_far.output + tokens("output_tokens").unwrap_or(0),
            cached: so_far.cached.zip(tokens("cached_tokens")).map(|(sum, cached)| sum + cached),
            context: tokens("input_tokens").unwrap_or(0),
        });
    }
}

fn streaming(live: &Live) -> Block {
    let kind = match live.kind {
        Stream::Thought => Kind::Thought,
        Stream::Agent => Kind::Agent,
        Stream::Call => Kind::Call(Status::Waiting),
        Stream::Output => Kind::Output(Status::Running),
    };
    let text = match live.kind {
        Stream::Call => line::joined(&live.name, &live.text),
        _ => live.text.clone(),
    };
    (kind, text)
}

fn call_block(call: &Value, status: Status) -> Block {
    (Kind::Call(status), line::summary(call))
}

pub fn describe(set: &Value) -> String {
    let keys = ["model", "effort", "context", "exts"].into_iter();
    let given = keys.filter_map(|key| match set.get(key)? {
        Value::Null => Some(format!("no {key}")),
        value => Some(format!("{key} {}", value.as_str().map_or_else(|| value.to_string(), Into::into))),
    });
    given.collect::<Vec<_>>().join(", ")
}

fn brought(part: &Value) -> Option<String> {
    let text = part["text"].as_str()?;
    if let Some(path) = text.strip_prefix("Image: ").or_else(|| text.strip_prefix("Audio: ")) {
        return Some(path.into());
    }
    let (head, body) = text.split_once('\n').unwrap_or((text, ""));
    let lines = body.lines().count();
    Some(format!("{} · {lines} line{}", head.strip_prefix("File: ")?, if lines == 1 { "" } else { "s" }))
}

fn blocks_of(line: &Value, from: Option<&str>) -> Vec<Block> {
    match kind(line) {
        _ if line::is_user(line) => {
            let hue = from.map(line::hue);
            let parts = line["content"].as_array().into_iter().flatten().skip(1);
            let brought: Vec<_> = parts.filter_map(brought).collect();
            let brought = (!brought.is_empty()).then(|| (Kind::Brought(hue), brought.join("\n")));
            let sender = from.zip(hue).map(|(from, hue)| (Kind::From(hue), from.into()));
            sender.into_iter().chain([(Kind::User(hue), line::text(line))]).chain(brought).collect()
        }
        "message" if line::is_agent(line) => vec![(Kind::Agent, line::text(line))],
        "reasoning" => vec![(Kind::Thought, line::texts(&line["summary"], "summary_text"))],
        _ => vec![],
    }
}
