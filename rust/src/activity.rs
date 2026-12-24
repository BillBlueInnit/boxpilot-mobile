//! Live data: traffic history, connections and logs.

use std::collections::{HashMap, VecDeque};
use std::sync::Mutex;
use std::time::Instant;

use boxpilot_core::clash_api::{ConnectionsSnapshot, Traffic};
use boxpilot_core::engine::Engine;
use boxpilot_core::process::LogLevel as CoreLevel;

use crate::error::redact;
use crate::model::*;

/// Two minutes of samples, a little more than the widest chart shows.
const HISTORY: usize = 120;

#[derive(Default)]
struct Session {
    samples: VecDeque<TrafficSample>,
    up_total: u64,
    down_total: u64,
}

/// When a connection list was read, and each connection's bytes up and down.
type ByteCounts = (Instant, HashMap<String, (u64, u64)>);

#[derive(Default)]
pub(crate) struct Activity {
    session: Mutex<Session>,
    /// Byte counts of the previous connection list, for per-connection speed.
    previous: Mutex<Option<ByteCounts>>,
}

impl Activity {
    pub fn record(&self, traffic: Traffic) -> (TrafficSample, u64, u64) {
        let sample = TrafficSample {
            up: traffic.up,
            down: traffic.down,
        };
        let mut session = self.session.lock().unwrap_or_else(|p| p.into_inner());
        if session.samples.len() == HISTORY {
            session.samples.pop_front();
        }
        session.samples.push_back(sample);
        session.up_total += sample.up;
        session.down_total += sample.down;
        (sample, session.up_total, session.down_total)
    }

    pub fn reset(&self) {
        *self.session.lock().unwrap_or_else(|p| p.into_inner()) = Session::default();
        *self.previous.lock().unwrap_or_else(|p| p.into_inner()) = None;
    }

    pub fn history(&self) -> TrafficHistory {
        let session = self.session.lock().unwrap_or_else(|p| p.into_inner());
        TrafficHistory {
            samples: session.samples.iter().copied().collect(),
            up_total: session.up_total,
            down_total: session.down_total,
        }
    }

    pub fn connections(&self, snapshot: ConnectionsSnapshot) -> ConnectionList {
        let now = Instant::now();
        let mut previous = self.previous.lock().unwrap_or_else(|p| p.into_inner());
        let list = snapshot.connections.unwrap_or_default();
        let counts = list
            .iter()
            .map(|c| (c.id.clone(), (c.upload, c.download)))
            .collect();
        let old = previous.replace((now, counts));
        let speed = |id: &str, up: u64, down: u64| {
            let Some((at, counts)) = &old else {
                return (0, 0);
            };
            let seconds = now.duration_since(*at).as_secs_f64();
            // A list opened again after a while would show an average, not a speed.
            if !(0.2..=5.0).contains(&seconds) {
                return (0, 0);
            }
            let Some((old_up, old_down)) = counts.get(id) else {
                return (0, 0);
            };
            (
                (up.saturating_sub(*old_up) as f64 / seconds) as u64,
                (down.saturating_sub(*old_down) as f64 / seconds) as u64,
            )
        };
        ConnectionList {
            up_total: snapshot.upload_total,
            down_total: snapshot.download_total,
            memory: snapshot.memory,
            items: list
                .iter()
                .map(|c| {
                    let (up_speed, down_speed) = speed(&c.id, c.upload, c.download);
                    ConnectionInfo {
                        id: c.id.clone(),
                        target: c.target(),
                        host: c.metadata.host.clone(),
                        address: c.metadata.destination_ip.clone(),
                        network: c.metadata.network.clone(),
                        app: c.process().to_owned(),
                        chain: c.chains.iter().rev().cloned().collect(),
                        rule: if c.rule_payload.is_empty() {
                            c.rule.clone()
                        } else {
                            format!("{} ({})", c.rule, c.rule_payload)
                        },
                        up: c.upload,
                        down: c.download,
                        up_speed,
                        down_speed,
                        started_ms: chrono::DateTime::parse_from_rfc3339(&c.start)
                            .map(|t| t.timestamp_millis())
                            .unwrap_or(0),
                    }
                })
                .collect(),
        }
    }
}

/// Newest last. `limit` keeps a phone from laying out lines nobody scrolls to.
pub(crate) fn logs(engine: &Engine, level: LogLevel, search: &str, limit: usize) -> Vec<LogEntry> {
    let search = search.trim().to_lowercase();
    let mut lines: Vec<LogEntry> = engine
        .logs()
        .into_iter()
        .rev()
        .filter_map(|line| {
            let own = match line.level {
                CoreLevel::Trace | CoreLevel::Debug => LogLevel::Debug,
                CoreLevel::Info => LogLevel::Info,
                CoreLevel::Warn => LogLevel::Warning,
                CoreLevel::Error => LogLevel::Error,
            };
            let keep = own >= level
                && (search.is_empty() || line.message.to_lowercase().contains(&search));
            keep.then(|| LogEntry {
                time: line.clock(),
                level: own,
                message: redact(&line.message),
            })
        })
        .take(limit)
        .collect();
    lines.reverse();
    lines
}
