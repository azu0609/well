use serde::Serialize;
use serde_json::Value;
use std::{
    collections::HashMap,
    env,
    fs::File,
    io::{BufRead, BufReader},
    process::ExitCode,
};
use well::{Result, session};

const USAGE: &str = "usage: well-steps [--tsv] SESSION [STEP]";

#[derive(Serialize)]
struct Step {
    start: u64,
    end: u64,
    user: bool,
    text: String,
}

fn first(text: &str) -> &str {
    text.lines().map(str::trim).find(|line| !line.is_empty()).unwrap_or("")
}

fn describe(items: &[Value], done: &Value, commands: &mut HashMap<String, String>) -> String {
    let said = items.iter().rfind(|item| session::is_user(item) || session::is_agent(item)).map(session::text);
    let mut calls = vec![];
    for item in items {
        let id = item["call_id"].as_str().unwrap_or_default();
        match session::kind(item) {
            "function_call" => {
                let call = first(&session::summary(item)).to_owned();
                calls.push(format!("$ {call}"));
                commands.insert(id.to_owned(), call);
            }
            "function_call_output" => {
                let mark = if done["code"] == 0 { '✓' } else { '✗' };
                calls.push(format!("{mark} {}", commands.remove(id).unwrap_or_default()));
            }
            _ => {}
        }
    }
    said.filter(|said| !said.trim().is_empty())
        .or_else(|| (!calls.is_empty()).then(|| calls.join("  ")))
        .or_else(|| done["failed"].as_str().map(|failed| format!("! {}", first(failed))))
        .or_else(|| (done["stopped"] == true).then(|| "stopped".into()))
        .unwrap_or_default()
}

fn run() -> Result<()> {
    let mut args = env::args().skip(1).peekable();
    let tsv = args.next_if_eq("--tsv").is_some();
    let path = args.next().ok_or(USAGE)?;
    let wanted = args.next().map(|step| step.parse::<usize>()).transpose()?;
    if (tsv && wanted.is_some()) || args.next().is_some() {
        return Err(USAGE.into());
    }
    let mut file = BufReader::new(File::open(path)?);
    let mut line = Vec::new();
    let mut items = vec![];
    let mut commands = HashMap::new();
    let mut rows = vec![];
    let mut last = None;
    let (mut start, mut end, mut number) = (0, 0, 0);
    loop {
        line.clear();
        end += file.read_until(b'\n', &mut line)? as u64;
        if !line.ends_with(b"\n") {
            break;
        }
        let Ok(item) = serde_json::from_slice(&line) else { continue };
        if session::kind(&item) != "well.step" {
            items.push(item);
            continue;
        }
        number += 1;
        let user = items.iter().any(session::is_user);
        let text = describe(&items, &item, &mut commands);
        if tsv {
            let mark = if user { "▌ " } else { "  " };
            let label: String = first(&text).replace('\t', " ").chars().take(160).collect();
            rows.push(format!("{number}\t{mark}{label}"));
        } else {
            last = Some(Step { start, end, user, text });
            if wanted == Some(number) {
                break;
            }
        }
        items.clear();
        start = end;
    }
    if tsv {
        for row in rows.iter().rev() {
            println!("{row}");
        }
    } else {
        if let Some(step) = wanted
            && (step == 0 || step != number)
        {
            return Err(format!("no step {step} in this session").into());
        }
        println!("{}", serde_json::to_string(&last.ok_or("no steps yet")?)?);
    }
    Ok(())
}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("well-steps: {error}");
            ExitCode::FAILURE
        }
    }
}
