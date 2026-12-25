//! `mobile.json`: what the phone apps remember and the core has no field for.
//!
//! One writer (this crate, under one lock), replaced atomically. An unreadable
//! file is set aside rather than overwritten.

use std::collections::{BTreeMap, BTreeSet};
use std::path::PathBuf;
use std::sync::Mutex;

use anyhow::Result;
use serde::{Deserialize, Serialize};

pub const FILE: &str = "mobile.json";
const VERSION: u32 = 1;

/// Which automatic groups may use a node.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Scope {
    /// Never picked automatically; still available by hand.
    ManualOnly,
    /// Only these groups (`auto`, `route:<id>`, `rule:<id>`, `custom:<id>`) may pick it.
    Groups(BTreeSet<String>),
}

impl Scope {
    pub fn allows(&self, group: &str) -> bool {
        match self {
            Self::ManualOnly => false,
            Self::Groups(groups) => groups.contains(group),
        }
    }
}

/// A candidate filter the core's `Pool` cannot express: labels, or several
/// regions, sources or protocols. It is resolved into an
/// explicit member list whenever the nodes change.
#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(default)]
pub struct DynamicPool {
    pub sources: Vec<String>,
    pub protocols: Vec<String>,
    pub regions: Vec<String>,
    pub labels: Vec<String>,
    pub keyword: String,
}

/// Where a rule's traffic goes while its own exit is unavailable. Blocking is
/// the default and is stored as no entry.
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Fallback {
    DefaultExit,
    Direct,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct MobileState {
    pub version: u32,
    /// Node identities (`Candidate::key`), stable across renames.
    pub favorites: BTreeSet<String>,
    pub labels: BTreeMap<String, BTreeSet<String>>,
    pub scopes: BTreeMap<String, Scope>,
    /// The part of `Settings::auto_excluded` that `scopes` put there, so an
    /// exclusion the user made for one group is never removed with it.
    pub applied: BTreeMap<String, BTreeSet<String>>,
    pub pools: BTreeMap<String, DynamicPool>,
    pub fallbacks: BTreeMap<String, Fallback>,
    /// Last choice per group, applied when the core starts.
    pub selection: BTreeMap<String, String>,
    /// The user's last intent, so a restarted service can resume.
    pub wants_connection: bool,
    pub updates: crate::updates::Memory,
}

pub struct StateFile {
    path: PathBuf,
    state: Mutex<MobileState>,
}

impl StateFile {
    pub fn open(root: &std::path::Path) -> Self {
        let path = root.join(FILE);
        let state = match std::fs::read(&path) {
            Ok(bytes) => serde_json::from_slice(&bytes).unwrap_or_else(|error| {
                let kept = path.with_extension("broken.json");
                log::error!(
                    "mobile.json is unreadable ({error}); kept as {}",
                    kept.display()
                );
                if let Err(error) = std::fs::rename(&path, &kept) {
                    log::error!("could not set mobile.json aside: {error}");
                }
                MobileState::default()
            }),
            Err(_) => MobileState::default(),
        };
        Self {
            path,
            state: Mutex::new(state),
        }
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, MobileState> {
        self.state
            .lock()
            .unwrap_or_else(|poison| poison.into_inner())
    }

    pub fn read<R>(&self, f: impl FnOnce(&MobileState) -> R) -> R {
        f(&self.lock())
    }

    /// Saves first, then publishes: a failed write leaves the state as it was.
    /// Returns whether anything changed.
    pub fn update(&self, f: impl FnOnce(&mut MobileState)) -> Result<bool> {
        let mut state = self.lock();
        let mut next = state.clone();
        f(&mut next);
        next.version = VERSION;
        next.labels.retain(|_, labels| !labels.is_empty());
        next.applied.retain(|_, tags| !tags.is_empty());
        if next == *state {
            return Ok(false);
        }
        boxpilot_core::store::write_atomic(&self.path, &serde_json::to_vec_pretty(&next)?)?;
        *state = next;
        Ok(true)
    }
}
