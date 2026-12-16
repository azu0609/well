use std::{
    io::{self, Write},
    process::ExitCode,
};

fn main() -> ExitCode {
    let models = match well::models() {
        Ok(models) => models,
        Err(e) => {
            eprintln!("well-models: {e}");
            return ExitCode::FAILURE;
        }
    };
    let mut out = io::stdout().lock();
    for model in models {
        if writeln!(out, "{}\t{}", model.model, model.context.unwrap_or(0)).is_err() {
            break;
        }
    }
    ExitCode::SUCCESS
}
