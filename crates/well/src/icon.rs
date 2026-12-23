use crate::{dig, dir};
use serde::{Deserialize, Serialize};
use std::{
    fs, io,
    path::{Path, PathBuf},
};

pub(crate) const FILE: &str = "icon.json";

#[derive(Serialize, Deserialize, Clone, PartialEq)]
pub struct Icon {
    pub name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tint: Option<u32>,
}

pub(crate) fn beside(session: &Path) -> PathBuf {
    dir(session).join(".well")
}

pub(crate) fn of(session: &Path) -> Option<Icon> {
    serde_json::from_slice(&fs::read(beside(session).join(FILE)).ok()?).ok()
}

pub fn depict(dir: &Path, icon: Option<&Icon>) -> io::Result<()> {
    let well = dir.join(".well");
    let path = well.join(FILE);
    let Some(icon) = icon else {
        return match fs::remove_file(path) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
            _ => Ok(()),
        };
    };
    dig(&well)?;
    let mut file = tempfile::NamedTempFile::new_in(&well)?;
    serde_json::to_writer(&mut file, icon)?;
    file.persist(path)?;
    Ok(())
}
