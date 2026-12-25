//! Looks for a newer release of the app and, on Android, downloads it.
//!
//! The checksum list of the latest release answers both questions: its file
//! names carry the version, its lines what the download must hash to. GitHub's
//! API says the same but answers sixty questions an hour for each address, and
//! behind a popular node somebody else has always asked them already.

use std::io::Write as _;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use anyhow::{Context as _, Result, anyhow, bail, ensure};
use boxpilot_core::config::CoreVersion;
use boxpilot_core::engine::Engine;
use boxpilot_core::fetch::{self, Route};
use serde::{Deserialize, Serialize};
use sha2::{Digest as _, Sha256};
use tokio::task::AbortHandle;

use crate::model::{AppUpdate, UpdateDownload};

pub(crate) const CURRENT: &str = env!("CARGO_PKG_VERSION");

/// Set when building to try an update against a server of one's own.
pub(crate) const REPOSITORY: &str = match option_env!("BOXPILOT_UPDATE_SOURCE") {
    Some(source) => source,
    None => "https://github.com/BillBlueInnit/boxpilot-mobile",
};

/// Between two automatic checks, in seconds.
const INTERVAL: i64 = 24 * 3600;
const MAX_TEXT: usize = 64 * 1024;
const MAX_FILE: u64 = 256 * 1024 * 1024;
/// A download without a byte for this long goes on by another way.
const STALLED: Duration = Duration::from_secs(30);

/// The file is not the one that was published.
#[derive(Debug, thiserror::Error)]
#[error("the checksum is wrong")]
pub(crate) struct Damaged;

/// What is remembered between two starts.
#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Memory {
    pub off: bool,
    pub last_check: i64,
    /// The version the user does not want to hear about again.
    pub skipped: String,
    pub latest: Option<Release>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Release {
    pub version: String,
    /// The release notes as published, Markdown.
    pub notes: String,
    pub file: Option<File>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct File {
    pub name: String,
    pub sha256: String,
}

impl Memory {
    /// The newest release, unless this app has caught up with it since.
    pub fn newer(&self) -> Option<&Release> {
        self.latest.as_ref().filter(|r| is_newer(&r.version))
    }

    pub fn due(&self, now: i64) -> bool {
        // A clock set back must not silence this for years.
        !self.off && !(0..INTERVAL).contains(&(now - self.last_check))
    }
}

/// The part that lasts as long as the process.
#[derive(Default)]
pub(crate) struct Updates {
    pub checking: Mutex<bool>,
    pub download: Mutex<Download>,
}

#[derive(Default)]
pub(crate) struct Download {
    pub state: UpdateDownload,
    pub task: Option<AbortHandle>,
}

fn is_newer(version: &str) -> bool {
    CoreVersion::compare_semver(version, CURRENT).is_some_and(|order| order.is_gt())
}

/// The ending of the file made for this phone. iOS installs nothing itself.
fn file_suffix() -> Option<&'static str> {
    if cfg!(target_os = "ios") {
        return None;
    }
    match std::env::consts::ARCH {
        "aarch64" => Some("-android-arm64-v8a.apk"),
        "arm" => Some("-android-armeabi-v7a.apk"),
        "x86_64" => Some("-android-x86_64.apk"),
        _ => None,
    }
}

/// Reads `SHA256SUMS.txt`: a checksum and `BoxPilot-<version>-<platform>` a line.
fn parse_checksums(text: &str, suffix: Option<&str>) -> Option<Release> {
    let files: Vec<(&str, &str)> = text
        .lines()
        .filter_map(|line| {
            let (sum, name) = line.split_once(char::is_whitespace)?;
            let name = name.trim_start_matches([' ', '*']).trim_end();
            let valid = sum.len() == 64 && sum.bytes().all(|b| b.is_ascii_hexdigit());
            (valid && name.starts_with("BoxPilot-")).then_some((sum, name))
        })
        .collect();
    let version = files
        .first()?
        .1
        .strip_prefix("BoxPilot-")?
        .split('-')
        .next()?;
    // It becomes part of an address and of a file name.
    let plain = version.split('.').count() == 3
        && version
            .split('.')
            .all(|part| !part.is_empty() && part.bytes().all(|b| b.is_ascii_digit()));
    if !plain {
        return None;
    }
    let file = suffix.and_then(|suffix| {
        let wanted = format!("BoxPilot-{version}{suffix}");
        files
            .iter()
            .find(|(_, name)| *name == wanted)
            .map(|(sum, name)| File {
                name: (*name).to_owned(),
                sha256: sum.to_ascii_lowercase(),
            })
    });
    Some(Release {
        version: version.to_owned(),
        notes: String::new(),
        file,
    })
}

/// The list items of the notes in the user's language, as plain text. The notes
/// are English with the Chinese ones folded away below, see docs/releases.
fn changes(notes: &str, language: &str) -> Vec<String> {
    let chinese = notes.split_once("<summary>简体中文</summary>");
    let text = match chinese {
        Some((_, chinese)) if language.starts_with("zh") => chinese,
        Some((english, _)) => english,
        None => notes,
    };
    text.lines()
        .filter_map(|line| line.strip_prefix("- "))
        .map(plain)
        .filter(|line| !line.is_empty())
        .collect()
}

/// Drops the Markdown that a list item of the notes can have.
fn plain(line: &str) -> String {
    let mut out = String::new();
    let mut rest = line.trim();
    // [text](address) keeps its text.
    while let Some(open) = rest.find('[') {
        let Some((label, after)) = rest[open + 1..].split_once("](") else {
            break;
        };
        let Some((_, after)) = after.split_once(')') else {
            break;
        };
        out.push_str(&rest[..open]);
        out.push_str(label);
        rest = after;
    }
    out.push_str(rest);
    out.replace("**", "").replace('`', "")
}

pub(crate) fn describe(release: &Release, language: &str) -> AppUpdate {
    AppUpdate {
        version: release.version.clone(),
        changes: changes(&release.notes, language),
        page: format!("{REPOSITORY}/releases/tag/v{}", release.version),
        downloadable: release.file.is_some(),
    }
}

/// Where to ask for `address`, and the ways to get there: the proxy first while
/// connected, then directly.
fn ways(engine: &Engine, address: &str) -> (String, Vec<Route>) {
    let mirror = engine.settings().github_mirror.trim().to_owned();
    let address = if address.starts_with("https://github.com/") {
        format!("{mirror}{address}")
    } else {
        address.to_owned()
    };
    (address, engine.routes())
}

async fn open(address: &str, route: &Route, timeout: Duration) -> Result<reqwest::Response> {
    let request = fetch::client(route, timeout, "BoxPilot")?
        .get(address)
        .send();
    // `timeout` is for all of it, which for a package is long.
    let Ok(response) = tokio::time::timeout(STALLED, request).await else {
        bail!("no answer");
    };
    Ok(response
        .and_then(reqwest::Response::error_for_status)
        .map_err(reqwest::Error::without_url)?)
}

async fn text(engine: &Engine, address: &str) -> Result<String> {
    let (address, routes) = ways(engine, address);
    let mut last = anyhow!("no route");
    for route in &routes {
        match text_by(&address, route).await {
            Ok(text) => return Ok(text),
            Err(error) => last = error.context(route.label()),
        }
    }
    Err(last)
}

async fn text_by(address: &str, route: &Route) -> Result<String> {
    let mut response = open(address, route, Duration::from_secs(20)).await?;
    let mut body = Vec::new();
    while let Some(chunk) = response
        .chunk()
        .await
        .map_err(reqwest::Error::without_url)?
    {
        ensure!(
            body.len() + chunk.len() <= MAX_TEXT,
            "the answer is too long"
        );
        body.extend_from_slice(&chunk);
    }
    Ok(String::from_utf8(body)?)
}

/// The latest release in `repository`, with its notes when it is a newer one.
pub(crate) async fn latest(engine: &Engine, repository: &str) -> Result<Release> {
    let sums = text(
        engine,
        &format!("{repository}/releases/latest/download/SHA256SUMS.txt"),
    )
    .await?;
    let mut release =
        parse_checksums(&sums, file_suffix()).context("the release has no checksum list")?;
    if is_newer(&release.version) {
        let version = &release.version;
        let notes = text(
            engine,
            &format!("{repository}/raw/v{version}/docs/releases/v{version}.md"),
        )
        .await;
        match notes {
            Ok(notes) => release.notes = notes,
            // Knowing about the update matters more than reading about it.
            Err(error) => log::warn!("release notes: {error:#}"),
        }
    }
    Ok(release)
}

fn hash_of(path: &Path) -> Result<String> {
    let mut hash = Sha256::new();
    std::io::copy(&mut std::fs::File::open(path)?, &mut hash)?;
    Ok(format!("{:x}", hash.finalize()))
}

/// Downloads the file of `release` into `folder` and returns it once its
/// checksum is right. Nothing else stays in the folder.
pub(crate) async fn download(
    engine: &Engine,
    repository: &str,
    release: &Release,
    folder: &Path,
    mut progress: impl FnMut(u64, u64) + Send,
) -> Result<PathBuf> {
    let file = release.file.as_ref().context("nothing to download")?;
    let target = folder.join(&file.name);
    if target.exists() && hash_of(&target).is_ok_and(|hash| hash == file.sha256) {
        return Ok(target);
    }
    let _ = std::fs::remove_dir_all(folder);
    std::fs::create_dir_all(folder)?;
    let part = folder.join("download.part");
    let address = format!(
        "{repository}/releases/download/v{}/{}",
        release.version, file.name
    );
    let (address, routes) = ways(engine, &address);
    let mut last = anyhow!("no route");
    for route in &routes {
        match save(&address, route, &part, &file.sha256, &mut progress).await {
            Ok(()) => {
                std::fs::rename(&part, &target)?;
                return Ok(target);
            }
            Err(error) => last = error.context(route.label()),
        }
    }
    let _ = std::fs::remove_file(&part);
    Err(last)
}

async fn save(
    address: &str,
    route: &Route,
    part: &Path,
    sha256: &str,
    progress: &mut (impl FnMut(u64, u64) + Send),
) -> Result<()> {
    let mut response = open(address, route, Duration::from_secs(3600)).await?;
    let total = response.content_length().unwrap_or(0);
    ensure!(total <= MAX_FILE, "the file is too large");
    let mut out = std::fs::File::create(part)?;
    let mut hash = Sha256::new();
    let mut received = 0;
    let mut told = Instant::now();
    progress(0, total);
    loop {
        let Ok(chunk) = tokio::time::timeout(STALLED, response.chunk()).await else {
            bail!("the download stalled");
        };
        let Some(chunk) = chunk.map_err(reqwest::Error::without_url)? else {
            break;
        };
        received += chunk.len() as u64;
        ensure!(received <= MAX_FILE, "the file is too large");
        out.write_all(&chunk)?;
        hash.update(&chunk);
        if told.elapsed() >= Duration::from_millis(200) {
            told = Instant::now();
            progress(received, total);
        }
    }
    out.sync_all()?;
    ensure!(format!("{:x}", hash.finalize()) == sha256, Damaged);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    const SUM: &str = "a262f292050d3048b34563447be4569745d50c25e5726e2f0d8d5b0894dc0d39";

    #[test]
    fn the_app_and_this_crate_have_one_version() {
        assert_eq!(include_str!("../../shared/version.txt").trim(), CURRENT);
    }

    #[test]
    fn the_checksum_list_names_the_version_and_the_file() {
        let list = format!(
            "{SUM}  BoxPilot-9.8.7-android-arm64-v8a.apk\n{} *BoxPilot-9.8.7-android-x86_64.apk\n",
            SUM.to_uppercase()
        );
        let release = parse_checksums(&list, Some("-android-x86_64.apk")).unwrap();
        assert_eq!(release.version, "9.8.7");
        let file = release.file.unwrap();
        assert_eq!(file.name, "BoxPilot-9.8.7-android-x86_64.apk");
        assert_eq!(file.sha256, SUM);
        // A phone the release has nothing for still hears about it.
        let release = parse_checksums(&list, Some("-android-riscv64.apk")).unwrap();
        assert_eq!((release.version.as_str(), release.file), ("9.8.7", None));
    }

    #[test]
    fn anything_else_is_not_a_checksum_list() {
        for list in [
            String::new(),
            "<!DOCTYPE html><title>Not found</title>".into(),
            "1234  BoxPilot-9.8.7-android-x86_64.apk".into(),
            format!("{SUM}  BoxPilot-../../evil-android-x86_64.apk"),
            format!("{SUM}  BoxPilot-9.8-android-x86_64.apk"),
        ] {
            assert_eq!(parse_checksums(&list, None), None, "{list}");
        }
    }

    #[test]
    fn the_published_notes_are_read_in_both_languages() {
        let notes = include_str!("../../docs/releases/v2.0.4.md");
        let english = changes(notes, "en-US");
        assert_eq!(english.len(), 7);
        assert!(english[0].starts_with("The Quick Settings tile"));
        let chinese = changes(notes, "zh-Hans-CN");
        assert_eq!(chinese.len(), 7);
        assert!(chinese[0].starts_with("快捷开关"));
        // Languages the notes do not have get the English ones.
        assert_eq!(changes(notes, "ru"), english);
        assert_eq!(
            plain("**Bold**, `code` and [a link](https://a.example/x) here"),
            "Bold, code and a link here"
        );
    }

    #[test]
    fn a_check_is_due_once_a_day() {
        let mut memory = Memory {
            last_check: 1_000_000,
            ..Memory::default()
        };
        assert!(!memory.due(1_000_000 + INTERVAL - 1));
        assert!(memory.due(1_000_000 + INTERVAL));
        assert!(memory.due(5), "the clock was set back");
        memory.off = true;
        assert!(!memory.due(1_000_000 + INTERVAL));
    }

    #[test]
    fn a_release_is_forgotten_once_installed() {
        let mut memory = Memory {
            latest: Some(Release {
                version: "999.0.0".into(),
                ..Release::default()
            }),
            ..Memory::default()
        };
        assert!(memory.newer().is_some());
        memory.latest.as_mut().unwrap().version = CURRENT.into();
        assert!(memory.newer().is_none());
    }
}
