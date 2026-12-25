//! Batches engine events. A latency test over a thousand nodes raises a
//! thousand events; the apps get one change notice per batch and read the
//! snapshot they need.

use std::collections::BTreeSet;

use boxpilot_core::engine::{Event, Msg, NoticeKind};

use crate::error::redact;
use crate::model::Traffic;

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, uniffi::Enum)]
pub enum Change {
    /// Connection status, mode, current exit.
    Status,
    Settings,
    Subscriptions,
    /// Nodes were added, removed, renamed or annotated.
    Nodes,
    /// Selections and group membership.
    Groups,
    /// Latency, speed or region measurements.
    Metrics,
    Routing,
    Logs,
    /// A newer version of the app, or its download.
    Updates,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum NoticeLevel {
    Info,
    Success,
    Warning,
    Error,
}

/// A message for the user: a translation key with positional arguments.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Notice {
    pub level: NoticeLevel,
    pub key: String,
    pub args: Vec<String>,
}

/// Called from engine threads. Implementations hand over and return.
#[uniffi::export(with_foreign)]
pub trait EngineListener: Send + Sync {
    fn on_changes(&self, changes: Vec<Change>);
    /// Once a second while connected and the UI is visible.
    fn on_traffic(&self, traffic: Traffic);
    fn on_notice(&self, notice: Notice);
}

/// What one engine event means for the apps' snapshots.
pub(crate) fn changes(event: &Event) -> &'static [Change] {
    match event {
        Event::Status | Event::CoreInfo => &[Change::Status, Change::Groups],
        Event::Log => &[Change::Logs],
        Event::Subscriptions => &[Change::Subscriptions, Change::Nodes, Change::Routing],
        Event::Settings => &[
            Change::Settings,
            Change::Routing,
            Change::Status,
            Change::Nodes,
            Change::Groups,
        ],
        Event::Proxies => &[Change::Groups, Change::Metrics, Change::Status],
        Event::Delays => &[Change::Metrics, Change::Status],
        Event::RuleProviders => &[Change::Routing, Change::Groups],
        Event::Traffic(_) | Event::CoreDownload | Event::Notice(..) => &[],
    }
}

/// Notices about features a phone does not have never reach the UI.
pub(crate) fn notice(kind: NoticeKind, msg: Msg) -> Option<Notice> {
    const DESKTOP_ONLY: [&str; 5] = [
        "notice.sysproxy_failed",
        "notice.tun_dns_failed",
        "notice.login_failed",
        "notice.core_installed",
        "notice.core_download_failed",
    ];
    if DESKTOP_ONLY.contains(&msg.key) {
        return None;
    }
    Some(Notice {
        level: match kind {
            NoticeKind::Info => NoticeLevel::Info,
            NoticeKind::Success => NoticeLevel::Success,
            NoticeKind::Warning => NoticeLevel::Warning,
            NoticeKind::Error => NoticeLevel::Error,
        },
        key: msg
            .key
            .strip_prefix("notice.")
            .unwrap_or(msg.key)
            .to_owned(),
        args: msg.args.iter().map(|a| redact(a)).collect(),
    })
}

#[derive(Default)]
pub(crate) struct Batch(pub BTreeSet<Change>);

impl Batch {
    pub fn add(&mut self, event: &Event) {
        self.0.extend(changes(event));
    }
}
