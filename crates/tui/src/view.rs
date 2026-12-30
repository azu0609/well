use crate::picture;
use serde_json::Value;
use std::mem;
use well::{
    Live, Stream,
    session::{self, State, kind},
};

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
    Image(usize, usize),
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

struct Call {
    item: Value,
    answer: Option<(Status, String)>,
    images: Vec<Block>,
}

impl Call {
    fn blocks(&self, live: &[Live]) -> Vec<Block> {
        let (status, output) = match &self.answer {
            Some((status, output)) => (*status, vec![(Kind::Output(*status), output.clone())]),
            None => {
                let output: Vec<_> = live.iter().filter(|live| self.streams(live)).map(streaming).collect();
                (if output.is_empty() { Status::Waiting } else { Status::Running }, output)
            }
        };
        [(Kind::Call(status), session::summary(&self.item))].into_iter().chain(output).collect()
    }

    fn streams(&self, live: &Live) -> bool {
        self.item["call_id"] == live.id.as_str()
    }
}

#[derive(Default)]
pub struct View {
    pub state: State,
    pub usage: Option<Usage>,
    pub sets: Vec<Value>,
    pub unread: bool,
    calls: Vec<Call>,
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
        let stray = live.iter().filter(|live| !self.calls.iter().any(|call| call.streams(live)));
        self.calls.iter().flat_map(|call| call.blocks(live)).chain(stray.map(streaming)).collect()
    }

    pub fn finish(&mut self) -> Vec<Block> {
        self.release(self.calls.len())
    }

    fn release(&mut self, count: usize) -> Vec<Block> {
        self.calls.drain(..count).flat_map(|call| call.blocks(&[]).into_iter().chain(call.images)).collect()
    }

    fn commit(&mut self, step: &Value) -> Vec<Block> {
        let status = if step["code"] == 0 { Status::Passed } else { Status::Failed };
        let mut blocks = vec![];
        for item in mem::take(&mut self.step).into_iter().filter(|item| !session::is_well(item)) {
            self.owes = session::owes(&item);
            match kind(&item) {
                "function_call" => self.calls.push(Call { item, answer: None, images: vec![] }),
                "function_call_output" => {
                    let output = session::output(&item);
                    let images = images(&item["output"]);
                    match self.calls.iter_mut().find(|call| call.item["call_id"] == item["call_id"]) {
                        Some(call) => {
                            call.answer = Some((status, output));
                            call.images = images.collect();
                        }
                        None => {
                            blocks.push((Kind::Output(status), output));
                            blocks.extend(images);
                        }
                    }
                    let answered = self.calls.iter().take_while(|call| call.answer.is_some()).count();
                    blocks.extend(self.release(answered));
                }
                _ => blocks.extend(blocks_of(&item, step)),
            }
        }
        if step.get("input_tokens").is_some() {
            self.count(step);
        }
        let owed = !self.calls.is_empty() || self.owes;
        self.state = State::ended(step).unwrap_or(if owed { State::Owed } else { State::Idle });
        blocks.extend(step["failed"].as_str().map(|failed| (Kind::Error, failed.into())));
        if !self.calls.is_empty() {
            return blocks;
        }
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
        Stream::Call => session::joined(&live.name, &live.text),
        _ => live.text.clone(),
    };
    (kind, text)
}

pub fn describe(set: &Value) -> String {
    let keys = ["model", "effort", "context", "exts"].into_iter();
    let given = keys.filter_map(|key| match set.get(key)? {
        Value::Null => Some(format!("no {key}")),
        value => Some(format!("{key} {}", value.as_str().map_or_else(|| value.to_string(), Into::into))),
    });
    given.collect::<Vec<_>>().join(", ")
}

fn hue(session: &str) -> u8 {
    1 + (session::fnv(session.as_bytes()) % 6) as u8
}

fn brought(file: &Value) -> String {
    let path = file["path"].as_str().unwrap_or("");
    match file["lines"].as_u64() {
        Some(lines) => format!("{path} · {lines} line{}", if lines == 1 { "" } else { "s" }),
        None => path.into(),
    }
}

fn images(parts: &Value) -> impl Iterator<Item = Block> {
    parts.as_array().into_iter().flatten().filter_map(|part| picture::prepare(part["image_url"].as_str()?))
}

fn blocks_of(line: &Value, step: &Value) -> Vec<Block> {
    match kind(line) {
        _ if session::is_user(line) => {
            let from = step["from"].as_str();
            let hue = from.map(hue);
            let brought: Vec<_> = step["brought"].as_array().into_iter().flatten().map(brought).collect();
            let brought = (!brought.is_empty()).then(|| (Kind::Brought(hue), brought.join("\n")));
            let sender = from.zip(hue).map(|(from, hue)| (Kind::From(hue), from.into()));
            sender
                .into_iter()
                .chain([(Kind::User(hue), session::text(line))])
                .chain(brought)
                .chain(images(&line["content"]))
                .collect()
        }
        "message" if session::is_agent(line) => {
            [(Kind::Agent, session::text(line))].into_iter().chain(images(&line["content"])).collect()
        }
        "reasoning" => vec![(Kind::Thought, session::texts(&line["summary"], "summary_text"))],
        _ => vec![],
    }
}
