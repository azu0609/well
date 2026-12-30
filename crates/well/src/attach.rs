use crate::mention;
use base64::{Engine, prelude::BASE64_STANDARD};
use percent_encoding::percent_decode_str;
use rustix::fs::{Mode, OFlags, ResolveFlags, openat2};
use serde::Serialize;
use serde_json::{Value, json};
use std::{
    collections::HashSet,
    fs::{self, File},
    io::Read,
    path::{Path, PathBuf},
};

pub(crate) const MIB: u64 = 1024 * 1024;
pub(crate) const MEDIA: usize = 8;
const HEAD: usize = 8;

// A file a message mentions, and what of it the message brings along, as well(5) MENTIONS has it.
#[derive(Serialize)]
pub struct Brought {
    pub path: String,
    pub file: PathBuf,
    #[serde(flatten)]
    pub kind: Kind,
    #[serde(skip)]
    parts: Vec<Value>,
}

#[derive(Serialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Kind {
    Image,
    Audio,
    Text { lines: usize, head: String },
}

impl Brought {
    pub(crate) fn summary(&self) -> Value {
        let mut summary = json!(self);
        summary.as_object_mut().unwrap().retain(|key, _| !matches!(key.as_str(), "file" | "head"));
        summary
    }
}

pub fn brought(text: &str, dir: &Path, exts: Option<&str>) -> Vec<Brought> {
    let (mut found, mut views, mut room, mut seen) = (vec![], 0, 4 * MIB, HashSet::new());
    for path in mention::parse(text) {
        let file = mention::resolve(&path, dir);
        let Ok(meta) = fs::metadata(&file) else { continue };
        if !meta.is_file() || meta.len() > 20 * MIB || !seen.insert(file.canonicalize().unwrap_or(file.clone())) {
            continue;
        }
        let Ok(bytes) = fs::read(&file) else { continue };
        if let Some(parts) = media(&path, &bytes, exts) {
            if views < MEDIA {
                views += 1;
                let kind = if parts[1]["type"] == "input_image" { Kind::Image } else { Kind::Audio };
                found.push(Brought { path, file, kind, parts: parts.into() });
            }
        } else if meta.len() <= MIB.min(room)
            && !bytes.contains(&0)
            && let Ok(body) = String::from_utf8(bytes)
        {
            room -= meta.len();
            let head = body.lines().take(HEAD).collect::<Vec<_>>().join("\n");
            let parts = vec![json!({"type": "input_text", "text": format!("File: {path}\n{body}")})];
            found.push(Brought { path, file, kind: Kind::Text { lines: body.lines().count(), head }, parts });
        }
    }
    found
}

pub(crate) fn message(text: &str, brought: Vec<Brought>) -> Value {
    let parts = brought.into_iter().flat_map(|brought| brought.parts);
    let content: Vec<_> = [json!({"type": "input_text", "text": text})].into_iter().chain(parts).collect();
    json!({"type": "message", "role": "user", "content": content})
}

pub fn image_file(dir: &Path, link: &str) -> Option<(&'static str, Vec<u8>)> {
    let link = link.strip_prefix('<').and_then(|s| s.strip_suffix('>')).unwrap_or(link);
    let link = link.split(['?', '#']).next()?;
    let path = match link.strip_prefix("file://") {
        Some(path) if path.starts_with('/') => path,
        None if !link.starts_with("//") && !link.split('/').next()?.contains(':') => link,
        _ => return None,
    };
    let path = percent_decode_str(path).decode_utf8().ok()?;
    let path = mention::resolve(&path, dir);
    let root = File::open(dir).ok()?;
    let flags = OFlags::RDONLY | OFlags::CLOEXEC | OFlags::NONBLOCK | OFlags::NOCTTY;
    let fd = openat2(root, path.strip_prefix(dir).ok()?, flags, Mode::empty(), ResolveFlags::BENEATH).ok()?;
    let file = File::from(fd);
    let meta = file.metadata().ok()?;
    if !meta.is_file() || meta.len() > 20 * MIB {
        return None;
    }
    let mut bytes = Vec::new();
    file.take(meta.len()).read_to_end(&mut bytes).ok()?;
    Some((image(&bytes)?, bytes))
}

fn image(bytes: &[u8]) -> Option<&'static str> {
    match bytes {
        [0x89, b'P', b'N', b'G', ..] => Some("image/png"),
        [0xff, 0xd8, 0xff, ..] => Some("image/jpeg"),
        [b'G', b'I', b'F', b'8', ..] => Some("image/gif"),
        [b'R', b'I', b'F', b'F', _, _, _, _, b'W', b'E', b'B', b'P', ..] => Some("image/webp"),
        _ => None,
    }
}

fn audio(path: &str, bytes: &[u8]) -> Option<&'static str> {
    let name = Path::new(path).extension().and_then(|ext| ext.to_str());
    let is = |want: &str| name.is_some_and(|name| name.eq_ignore_ascii_case(want));
    match bytes {
        [b'R', b'I', b'F', b'F', _, _, _, _, b'W', b'A', b'V', b'E', ..] => Some("audio/wav"),
        [b'I', b'D', b'3', ..] => Some("audio/mpeg"),
        [0xff, b, ..] if b & 0xe0 == 0xe0 && (b >> 1) & 3 != 0 => Some("audio/mpeg"),
        [b'O', b'g', b'g', b'S', ..] => Some("audio/ogg"),
        [0x1a, 0x45, 0xdf, 0xa3, ..] if is("webm") => Some("audio/webm"),
        [_, _, _, _, b'f', b't', b'y', b'p', ..] if is("m4a") => Some("audio/mp4"),
        _ => None,
    }
}

fn extension(mime: &str) -> Option<&'static str> {
    match mime {
        "image/png" => Some("png"),
        "image/jpeg" => Some("jpeg"),
        "image/gif" => Some("gif"),
        "image/webp" => Some("webp"),
        "audio/wav" => Some("wav"),
        "audio/mpeg" => Some("mp3"),
        "audio/ogg" => Some("ogg"),
        "audio/mp4" => Some("m4a"),
        "audio/webm" => Some("webm"),
        _ => None,
    }
}

pub(crate) fn media(label: &str, bytes: &[u8], exts: Option<&str>) -> Option<[Value; 2]> {
    let image = image(bytes);
    let mime = image.or_else(|| audio(label, bytes))?;
    let ext = extension(mime)?;
    if !exts.is_some_and(|list| list.split(',').any(|allowed| allowed == ext)) {
        return None;
    }
    let url = format!("data:{mime};base64,{}", BASE64_STANDARD.encode(bytes));
    let (name, part) = match image.is_some() {
        true => ("Image", json!({"type": "input_image", "image_url": url, "detail": "auto"})),
        false => ("Audio", json!({"type": "input_audio", "audio_url": url})),
    };
    Some([json!({"type": "input_text", "text": format!("{name}: {label}")}), part])
}
