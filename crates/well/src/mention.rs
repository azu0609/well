use std::{
    fs,
    io::{self, Read},
    ops::Range,
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

pub fn words(text: &str) -> Vec<Range<usize>> {
    let (mut words, mut chars) = (vec![], text.char_indices().peekable());
    while let Some(&(start, c)) = chars.peek() {
        if c.is_whitespace() {
            chars.next();
            continue;
        }
        let quoted = text[start..].starts_with("@\"");
        let (mut end, mut escaped) = (start, false);
        if quoted {
            chars.nth(1);
            end += 2;
        }
        while let Some(&(i, c)) = chars.peek() {
            if !quoted && c.is_whitespace() {
                break;
            }
            chars.next();
            end = i + c.len_utf8();
            match c {
                _ if escaped => escaped = false,
                '\\' => escaped = quoted,
                '"' if quoted => break,
                _ => {}
            }
        }
        words.push(start..end);
    }
    words
}

fn unquote(quoted: &str) -> (String, bool) {
    let (mut path, mut chars) = (String::new(), quoted.chars());
    while let Some(c) = chars.next() {
        match c {
            '"' => return (path, true),
            '\\' => match chars.next() {
                Some(c @ ('"' | '\\')) => path.push(c),
                Some(c) => path.extend(['\\', c]),
                None => path.push('\\'),
            },
            c => path.push(c),
        }
    }
    (path, false)
}

pub fn mention(word: &str) -> Option<String> {
    let path = word.strip_prefix('@')?;
    match path.strip_prefix('"') {
        Some(quoted) => {
            Some(unquote(quoted)).filter(|(path, closed)| *closed && !path.is_empty()).map(|(path, _)| path)
        }
        None => Some(path.to_owned()).filter(|path| !path.is_empty()),
    }
}

pub fn parse(text: &str) -> Vec<String> {
    words(text).into_iter().filter_map(|word| mention(&text[word])).collect()
}

pub fn resolve(path: &str, dir: &Path) -> PathBuf {
    match path.strip_prefix("~/") {
        Some(rest) => crate::home().join(rest),
        None => dir.join(path),
    }
}

pub fn quote(path: &str) -> String {
    if !path.contains(|c: char| c.is_whitespace() || c == '"' || c == '\\') {
        return path.into();
    }
    format!("\"{}\"", path.replace('\\', "\\\\").replace('"', "\\\""))
}

pub struct Offer {
    pub text: String,
    pub dir: bool,
}

pub fn files(dir: &Path) -> Command {
    let mut rg = Command::new("rg");
    rg.arg("--files").current_dir(dir).stdin(Stdio::null()).stderr(Stdio::null());
    rg
}

pub fn query(typed: &str) -> String {
    match typed.strip_prefix('"') {
        Some(quoted) => unquote(quoted).0,
        None => typed.into(),
    }
}

pub fn pathlike(query: &str) -> bool {
    ["/", "~/", "./", "../"].iter().any(|prefix| query.starts_with(prefix))
}

pub const INDEX: u64 = 8 << 20;

pub fn offers(dir: &Path, typed: &str) -> io::Result<Vec<String>> {
    let query = query(typed);
    let files = match pathlike(&query) {
        true => vec![],
        false => index(dir)?,
    };
    let offers = complete(&query, dir, &files).into_iter().map(|offer| offer.text);
    Ok(offers.filter(|text| !text.contains('\n')).collect())
}

fn index(dir: &Path) -> io::Result<Vec<String>> {
    let mut rg = files(dir).stdout(Stdio::piped()).spawn()?;
    let mut listed = vec![];
    let read = rg.stdout.take().unwrap().take(INDEX + 1).read_to_end(&mut listed);
    let _ = rg.kill();
    let _ = rg.wait();
    read?;
    if listed.len() as u64 > INDEX {
        let error = format!("{} exceeds 8 MiB; mention a narrower path like @./src/", dir.display());
        return Err(io::Error::other(error));
    }
    Ok(String::from_utf8_lossy(&listed).lines().map(Into::into).collect())
}

pub fn complete(query: &str, dir: &Path, files: &[String]) -> Vec<Offer> {
    let offers = if pathlike(query) { listing(query, dir) } else { loose(query, files) };
    let offer = |(path, dir): (String, bool)| {
        let text = quote(&path);
        let text = if dir { text.strip_suffix('"').map_or(text.clone(), Into::into) } else { text };
        Offer { text, dir }
    };
    offers.into_iter().map(offer).collect()
}

fn listing(query: &str, dir: &Path) -> Vec<(String, bool)> {
    let (head, prefix) = query.rsplit_once('/').map(|(head, prefix)| (format!("{head}/"), prefix)).unwrap();
    let entries = fs::read_dir(resolve(&head, dir)).into_iter().flatten().flatten();
    let mut offers: Vec<_> = entries
        .filter_map(|entry| Some((entry.file_name().into_string().ok()?, entry.path().is_dir())))
        .filter(|(name, _)| name.starts_with(prefix) && (prefix.starts_with('.') || !name.starts_with('.')))
        .map(|(name, dir)| (format!("{head}{name}{}", if dir { "/" } else { "" }), dir))
        .collect();
    offers.sort();
    offers
}

pub fn rank(query: &str, path: &str) -> Option<(bool, bool)> {
    let (query, path) = (query.to_lowercase(), path.to_lowercase());
    let mut rest = path.chars();
    query.chars().all(|c| rest.any(|p| p == c)).then_some(())?;
    let name = path.trim_end_matches('/').rsplit('/').next().unwrap_or(&path);
    Some((!name.contains(&query), !path.contains(&query)))
}

fn loose(query: &str, files: &[String]) -> Vec<(String, bool)> {
    let mut ranked: Vec<_> = files.iter().filter_map(|file| Some((rank(query, file)?, file.len(), file))).collect();
    ranked.sort();
    ranked.into_iter().map(|(_, _, file)| (file.clone(), false)).collect()
}
