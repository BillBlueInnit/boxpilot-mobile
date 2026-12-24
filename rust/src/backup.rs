//! Backup files, and the restore that survives being interrupted.
//!
//! A restore is first staged as one file. Applying it happens while no engine
//! is open, and the staged file goes last, so a crash at any point repeats the
//! same restore on the next launch instead of leaving half of one.

use std::collections::BTreeMap;
use std::path::{Component, Path, PathBuf};

use anyhow::{Context, Result, ensure};
use base64::Engine as _;
use base64::engine::general_purpose::STANDARD;
use boxpilot_core::store::{Paths, write_atomic};
use serde::{Deserialize, Serialize};

const FORMAT: &str = "boxpilot-backup";
const VERSION: u32 = 1;
const STAGED: &str = "restore.json";
const FILES: [&str; 6] = [
    "settings.json",
    "subscriptions.json",
    "rule_providers.json",
    "custom_rule_groups.json",
    "CustomRule.list",
    crate::state::FILE,
];
/// Subscription caches and rule files the user imported from storage.
const FOLDERS: [&str; 2] = ["subs", "imported"];

#[derive(Serialize, Deserialize)]
struct Backup {
    format: String,
    version: u32,
    created: i64,
    files: BTreeMap<String, String>,
}

fn data_files(root: &Path) -> Vec<(String, PathBuf)> {
    let mut found: Vec<(String, PathBuf)> = FILES
        .iter()
        .map(|name| ((*name).to_owned(), root.join(name)))
        .filter(|(_, path)| path.is_file())
        .collect();
    for folder in FOLDERS {
        for entry in std::fs::read_dir(root.join(folder))
            .into_iter()
            .flatten()
            .flatten()
        {
            let path = entry.path();
            if path.is_file()
                && path.extension().is_none_or(|e| e != "tmp")
                && let Some(name) = entry.file_name().to_str()
            {
                found.push((format!("{folder}/{name}"), path));
            }
        }
    }
    found
}

fn allowed(name: &str) -> bool {
    let path = Path::new(name);
    let parts: Vec<_> = path.components().collect();
    match parts.as_slice() {
        [Component::Normal(_)] => FILES.contains(&name),
        [Component::Normal(folder), Component::Normal(_)] => {
            FOLDERS.iter().any(|f| *folder == *f) && !name.contains('\\')
        }
        _ => false,
    }
}

pub(crate) fn export(root: &Path) -> Result<Vec<u8>> {
    let mut files = BTreeMap::new();
    for (name, path) in data_files(root) {
        let bytes = std::fs::read(&path).with_context(|| format!("read {name}"))?;
        files.insert(name, STANDARD.encode(bytes));
    }
    Ok(serde_json::to_vec(&Backup {
        format: FORMAT.into(),
        version: VERSION,
        created: boxpilot_core::model::now_unix(),
        files,
    })?)
}

fn parse(bytes: &[u8]) -> Result<BTreeMap<String, Vec<u8>>> {
    let backup: Backup = serde_json::from_slice(bytes)?;
    ensure!(backup.format == FORMAT, "not a BoxPilot backup");
    ensure!(backup.version <= VERSION, "made by a newer version");
    ensure!(!backup.files.is_empty(), "empty backup");
    let mut files = BTreeMap::new();
    for (name, data) in backup.files {
        ensure!(allowed(&name), "unexpected file");
        let data = STANDARD.decode(data)?;
        if name.ends_with(".json") && FILES.contains(&name.as_str()) {
            serde_json::from_slice::<serde_json::Value>(&data)
                .with_context(|| format!("{name} is damaged"))?;
        }
        files.insert(name, data);
    }
    Ok(files)
}

/// Checks the backup completely before anything is replaced.
pub(crate) fn stage(root: &Path, bytes: &[u8]) -> Result<()> {
    parse(bytes)?;
    write_atomic(&root.join(STAGED), bytes)
}

/// Applies a staged restore, if there is one. Runs before the engine opens.
pub(crate) fn apply_staged(paths: &Paths) -> Result<bool> {
    let staged = paths.root.join(STAGED);
    let bytes = match std::fs::read(&staged) {
        Ok(bytes) => bytes,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(false),
        Err(e) => return Err(e.into()),
    };
    let files = parse(&bytes)?;
    for folder in FOLDERS {
        std::fs::create_dir_all(paths.root.join(folder))?;
    }
    // New files first: until the indexes change, old entries keep their data.
    for (name, data) in files.iter().rev() {
        write_atomic(&paths.root.join(name), data)?;
    }
    for (name, path) in data_files(&paths.root) {
        if !files.contains_key(&name) {
            std::fs::remove_file(path)?;
        }
    }
    std::fs::remove_file(staged)?;
    Ok(true)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn filled(root: &Path) -> Paths {
        let paths = Paths::at(root.into());
        paths.ensure().unwrap();
        std::fs::write(root.join("settings.json"), br#"{"mixed_port":7891}"#).unwrap();
        std::fs::write(root.join("CustomRule.list"), b"DOMAIN,a.test,direct\n").unwrap();
        std::fs::write(paths.subs_dir.join("a.1.cache"), b"nodes").unwrap();
        paths
    }

    #[test]
    fn a_restore_replaces_everything_and_removes_what_the_backup_lacks() {
        let from = tempfile::tempdir().unwrap();
        filled(from.path());
        let bytes = export(from.path()).unwrap();

        let to = tempfile::tempdir().unwrap();
        let paths = filled(to.path());
        std::fs::write(to.path().join("settings.json"), b"{}").unwrap();
        std::fs::write(paths.subs_dir.join("b.1.cache"), b"old").unwrap();
        stage(to.path(), &bytes).unwrap();
        // Interrupted halfway: the first file is written, the marker remains.
        std::fs::write(paths.subs_dir.join("a.1.cache"), b"half").unwrap();
        assert!(apply_staged(&paths).unwrap());
        assert_eq!(
            std::fs::read(to.path().join("settings.json")).unwrap(),
            br#"{"mixed_port":7891}"#
        );
        assert_eq!(
            std::fs::read(paths.subs_dir.join("a.1.cache")).unwrap(),
            b"nodes"
        );
        assert!(!paths.subs_dir.join("b.1.cache").exists());
        assert!(!apply_staged(&paths).unwrap());
    }

    #[test]
    fn a_backup_cannot_write_outside_the_data_folder() {
        for name in [
            "../x",
            "/etc/x",
            "run/config.json",
            "subs/../../x",
            "other.json",
            "subs/a/b",
        ] {
            assert!(!allowed(name), "{name}");
        }
        let root = tempfile::tempdir().unwrap();
        let bad = serde_json::json!({
            "format": FORMAT, "version": 1, "created": 0, "files": { "../x": "" }
        });
        assert!(stage(root.path(), bad.to_string().as_bytes()).is_err());
        assert!(!root.path().join(STAGED).exists());
    }
}
