//! The node list the apps browse: every enabled node with its identity, the
//! tag the core uses, annotations and measurements. Available before the core
//! ever starts, unlike the engine's live groups.

use std::cmp::Ordering;
use std::collections::{BTreeSet, HashMap, VecDeque};
use std::sync::{Arc, Mutex};

use boxpilot_core::config::{TAG_AUTO, TAG_DIRECT, TAG_PROXY, is_probe_tag};
use boxpilot_core::engine::Engine;
use boxpilot_core::geo::Origin;
use boxpilot_core::model::{LOCAL_NODES_ID, LOCAL_NODES_NAME, Node};
use boxpilot_core::routing::Candidate;
use serde_json::Value;

use crate::error::EngineError;
use crate::host::Host;
use crate::model::*;
use crate::state::{DynamicPool, Scope};

#[derive(Debug, Clone)]
pub(crate) struct Entry {
    pub key: String,
    pub tag: String,
    pub name: String,
    pub protocol: String,
    pub server: String,
    pub port: u16,
    pub source_id: String,
    pub source: String,
    /// Position inside its subscription, for sharing and removal.
    pub index: usize,
}

#[derive(Default)]
struct Metrics {
    revision: u64,
    /// Last value handed out per node, with the revision it changed at.
    known: HashMap<String, (NodeMetric, u64)>,
}

/// A group as the configuration defines it, for choosing before the core runs.
#[derive(Debug, Clone)]
pub(crate) struct PlannedGroup {
    tag: String,
    default: String,
    members: Vec<String>,
}

struct Built {
    entries: Arc<Vec<Entry>>,
    groups: Arc<Vec<PlannedGroup>>,
}

#[derive(Default)]
pub(crate) struct Catalog {
    built: Mutex<Option<Built>>,
    metrics: Mutex<Metrics>,
    revision: Mutex<u64>,
}

fn lock<T>(mutex: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

impl Catalog {
    /// Nodes, subscriptions or their names changed.
    pub fn invalidate(&self) {
        self.replan();
        *lock(&self.revision) += 1;
        // Tags may now mean other nodes.
        lock(&self.metrics).known.clear();
    }

    /// Rules or groups changed, which changes the configuration but no node.
    pub fn replan(&self) {
        *lock(&self.built) = None;
    }

    /// Annotations changed; the nodes themselves did not.
    pub fn touch(&self) {
        *lock(&self.revision) += 1;
    }

    pub fn revision(&self) -> u64 {
        *lock(&self.revision)
    }

    pub fn entries(&self, engine: &Engine) -> Arc<Vec<Entry>> {
        self.built(engine, |b| b.entries.clone())
    }

    fn planned(&self, engine: &Engine) -> Arc<Vec<PlannedGroup>> {
        self.built(engine, |b| b.groups.clone())
    }

    fn built<T>(&self, engine: &Engine, read: impl Fn(&Built) -> T) -> T {
        if let Some(built) = lock(&self.built).as_ref() {
            return read(built);
        }
        // Built outside the lock: rendering the configuration takes the engine's.
        let built = build(engine);
        let value = read(&built);
        *lock(&self.built) = Some(built);
        value
    }

    pub fn by_key(&self, engine: &Engine, key: &str) -> Option<Entry> {
        self.entries(engine).iter().find(|e| e.key == key).cloned()
    }

    pub fn by_tag(&self, engine: &Engine, tag: &str) -> Option<Entry> {
        self.entries(engine).iter().find(|e| e.tag == tag).cloned()
    }

    pub fn metrics_since(&self, engine: &Engine, since: u64) -> NodeMetrics {
        let entries = self.entries(engine);
        let mut state = lock(&self.metrics);
        let next = state.revision + 1;
        let mut changed = false;
        for entry in entries.iter() {
            let metric = metric(engine, entry);
            let same = state
                .known
                .get(&entry.key)
                .is_some_and(|(old, _)| *old == metric);
            if !same {
                state.known.insert(entry.key.clone(), (metric, next));
                changed = true;
            }
        }
        if changed {
            state.revision = next;
        }
        let full = since == 0 || since > state.revision;
        NodeMetrics {
            revision: state.revision,
            full,
            changed: entries
                .iter()
                .filter_map(|e| state.known.get(&e.key))
                .filter(|(_, at)| full || *at > since)
                .map(|(metric, _)| metric.clone())
                .collect(),
        }
    }
}

/// Pairs every node with its outbound tag. The core allocates tags while it
/// builds the configuration, so they are read back from there: by endpoint,
/// which stays correct when names repeat.
fn build(engine: &Engine) -> Built {
    let config = engine.preview_config();
    let groups = config["outbounds"]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|o| o["type"] == "selector")
        .filter_map(|o| {
            let tag = o["tag"].as_str().filter(|t| !is_probe_tag(t))?;
            let members: Vec<String> = o["outbounds"]
                .as_array()?
                .iter()
                .filter_map(|m| m.as_str().map(str::to_owned))
                .collect();
            // The core starts a selector without a default on its first member.
            let default = o["default"]
                .as_str()
                .or(members.first().map(String::as_str));
            Some(PlannedGroup {
                tag: tag.to_owned(),
                default: default.unwrap_or_default().to_owned(),
                members,
            })
        })
        .collect();
    let mut tags: HashMap<String, VecDeque<String>> = HashMap::new();
    for list in ["outbounds", "endpoints"] {
        for outbound in config[list].as_array().into_iter().flatten() {
            if let Some(tag) = outbound["tag"].as_str() {
                tags.entry(signature(
                    outbound,
                    outbound["type"].as_str().unwrap_or_default(),
                ))
                .or_default()
                .push_back(tag.to_owned());
            }
        }
    }
    let subscriptions = engine
        .subscriptions()
        .into_iter()
        .chain(engine.local_group())
        .filter(|s| s.enabled);
    let mut entries = Vec::new();
    let mut seen = BTreeSet::new();
    for sub in subscriptions {
        let source = if sub.name.is_empty() {
            "Subscription"
        } else {
            &sub.name
        };
        for (index, node) in engine.nodes(&sub.id).into_iter().enumerate() {
            // Missing here means the embedded core leaves the protocol out.
            let Some(tag) = tags
                .get_mut(&signature(&node.outbound, &node.protocol))
                .and_then(VecDeque::pop_front)
            else {
                continue;
            };
            let key = Candidate::from_node(&node, source).key;
            // The same endpoint from two subscriptions is one node to a rule.
            if !seen.insert(key.clone()) {
                continue;
            }
            let Node {
                name,
                protocol,
                server,
                port,
                ..
            } = node;
            entries.push(Entry {
                key,
                tag,
                name,
                protocol,
                server,
                port,
                source_id: sub.id.clone(),
                source: source.to_owned(),
                index,
            });
        }
    }
    Built {
        entries: Arc::new(entries),
        groups: Arc::new(groups),
    }
}

fn signature(outbound: &Value, protocol: &str) -> String {
    let mut value = outbound.clone();
    if let Some(map) = value.as_object_mut() {
        map.remove("tag");
        map.remove("type");
    }
    value.sort_all_objects();
    format!("{protocol}:{value}")
}

pub(crate) fn latency(value: Option<Option<u32>>, testing: bool) -> Latency {
    match (testing, value) {
        (true, _) => Latency::Testing,
        (_, None) => Latency::Unknown,
        (_, Some(None)) => Latency::Unreachable,
        (_, Some(Some(ms))) => Latency::Measured { ms },
    }
}

fn metric(engine: &Engine, entry: &Entry) -> NodeMetric {
    NodeMetric {
        key: entry.key.clone(),
        latency: latency(engine.delay(&entry.tag), engine.is_testing(&entry.tag)),
        real_latency: latency(
            engine.real_delay(&entry.tag),
            engine.is_real_testing(&entry.tag),
        ),
        speed: engine.speed(&entry.tag).and_then(|s| s.bytes_per_sec),
        speed_testing: engine.is_speed_testing(&entry.tag),
    }
}

pub(crate) fn region(engine: &Engine, tag: &str) -> Option<Region> {
    let country = engine.country(tag)?;
    let (origin, ip) = match country.origin {
        Origin::Name => (RegionOrigin::Name, None),
        Origin::Ip(ip) => (RegionOrigin::ServerAddress, Some(ip.to_string())),
        Origin::Exit(ip) => (RegionOrigin::MeasuredExit, Some(ip.to_string())),
    };
    Some(Region {
        code: country.code,
        origin,
        ip,
    })
}

/// The best answer to "how quick is it": a real request beats the URL test.
fn best_latency(engine: &Engine, tag: &str) -> Option<Option<u32>> {
    engine.real_delay(tag).or_else(|| engine.delay(tag))
}

impl Host {
    pub fn catalog(&self, engine: &Engine, catalog: &Catalog) -> NodeCatalog {
        let revision = catalog.revision();
        let routing = engine.settings().routing;
        let nodes = catalog
            .entries(engine)
            .iter()
            .map(|entry| {
                let scope = match routing.owner(&entry.key) {
                    Some(rule) => NodeScope::Dedicated {
                        rule_id: rule.id.clone(),
                        rule: rule.label(),
                    },
                    None => self.state.read(|s| match s.scopes.get(&entry.key) {
                        None => NodeScope::Shared,
                        Some(Scope::ManualOnly) => NodeScope::ManualOnly,
                        Some(Scope::Groups(keys)) => NodeScope::Groups {
                            keys: keys.iter().cloned().collect(),
                        },
                    }),
                };
                let (favorite, labels) = self.state.read(|s| {
                    (
                        s.favorites.contains(&entry.key),
                        s.labels
                            .get(&entry.key)
                            .into_iter()
                            .flatten()
                            .cloned()
                            .collect(),
                    )
                });
                NodeInfo {
                    key: entry.key.clone(),
                    tag: entry.tag.clone(),
                    name: entry.name.clone(),
                    protocol: entry.protocol.clone(),
                    server: entry.server.clone(),
                    port: entry.port,
                    source_id: entry.source_id.clone(),
                    source: entry.source.clone(),
                    local: entry.source_id == LOCAL_NODES_ID,
                    region: region(engine, &entry.tag),
                    favorite,
                    labels,
                    scope,
                }
            })
            .collect();
        NodeCatalog { revision, nodes }
    }

    pub fn query(&self, engine: &Engine, catalog: &Catalog, query: &NodeQuery) -> Vec<String> {
        let entries = catalog.entries(engine);
        let words: Vec<String> = query
            .text
            .to_lowercase()
            .split_whitespace()
            .map(str::to_owned)
            .collect();
        let filter = DynamicPool {
            sources: query.sources.clone(),
            protocols: query.protocols.clone(),
            regions: query.regions.clone(),
            labels: query.labels.clone(),
            keyword: String::new(),
        };
        let mut found: Vec<&Entry> = entries
            .iter()
            .filter(|e| {
                if !words.is_empty() {
                    let labels = self.state.read(|s| {
                        s.labels
                            .get(&e.key)
                            .map(|l| l.iter().cloned().collect::<Vec<_>>().join(" "))
                            .unwrap_or_default()
                    });
                    let region = engine.country(&e.tag).map(|c| c.code).unwrap_or_default();
                    let text = format!("{} {} {} {region} {labels}", e.name, e.protocol, e.source)
                        .to_lowercase();
                    if !words.iter().all(|w| text.contains(w.as_str())) {
                        return false;
                    }
                }
                self.accepts(engine, e, &filter)
                    && (!query.favorites || self.state.read(|s| s.favorites.contains(&e.key)))
                    && (!query.reachable || best_latency(engine, &e.tag) != Some(None))
                    && query.max_latency_ms.is_none_or(|max| {
                        best_latency(engine, &e.tag)
                            .flatten()
                            .is_some_and(|ms| ms <= max)
                    })
                    && query.min_speed.is_none_or(|min| {
                        engine
                            .speed(&e.tag)
                            .and_then(|s| s.bytes_per_sec)
                            .is_some_and(|speed| speed >= min)
                    })
            })
            .collect();
        match query.sort {
            NodeSort::Source => {}
            NodeSort::Name => found.sort_by(|a, b| natural(&a.name, &b.name)),
            // Untested nodes come after measured ones, unreachable ones last.
            NodeSort::Latency => found.sort_by_key(|e| match best_latency(engine, &e.tag) {
                Some(Some(ms)) => (0, ms),
                None => (1, 0),
                Some(None) => (2, 0),
            }),
            NodeSort::Speed => found.sort_by_key(|e| {
                std::cmp::Reverse(
                    engine
                        .speed(&e.tag)
                        .and_then(|s| s.bytes_per_sec)
                        .unwrap_or(0),
                )
            }),
        }
        found.into_iter().map(|e| e.key.clone()).collect()
    }

    pub fn accepts(&self, engine: &Engine, entry: &Entry, pool: &DynamicPool) -> bool {
        let any = |list: &[String], value: &str| {
            list.is_empty() || list.iter().any(|v| v.eq_ignore_ascii_case(value))
        };
        any(&pool.sources, &entry.source)
            && any(&pool.protocols, &entry.protocol)
            && (pool.regions.is_empty()
                || engine
                    .country(&entry.tag)
                    .is_some_and(|c| any(&pool.regions, &c.code)))
            && (pool.labels.is_empty()
                || self.state.read(|s| {
                    s.labels
                        .get(&entry.key)
                        .is_some_and(|own| pool.labels.iter().any(|l| own.contains(l)))
                }))
            && (pool.keyword.trim().is_empty()
                || entry
                    .name
                    .to_lowercase()
                    .contains(&pool.keyword.trim().to_lowercase()))
    }

    pub fn facets(&self, engine: &Engine, catalog: &Catalog) -> NodeFacets {
        let mut regions = HashMap::new();
        let mut sources = HashMap::new();
        let mut protocols = HashMap::new();
        let mut labels = HashMap::new();
        for entry in catalog.entries(engine).iter() {
            if let Some(country) = engine.country(&entry.tag) {
                *regions.entry(country.code).or_default() += 1;
            }
            *sources.entry(entry.source.clone()).or_default() += 1;
            *protocols.entry(entry.protocol.clone()).or_default() += 1;
            self.state.read(|s| {
                for label in s.labels.get(&entry.key).into_iter().flatten() {
                    *labels.entry(label.clone()).or_default() += 1;
                }
            });
        }
        NodeFacets {
            regions: ranked(regions),
            sources: ranked(sources),
            protocols: ranked(protocols),
            labels: ranked(labels),
        }
    }

    /// Every group with its members: live, or as planned while the core is down.
    fn group_members_now(&self, engine: &Engine, catalog: &Catalog) -> Vec<PlannedGroup> {
        let live = engine.groups();
        if !live.is_empty() {
            return live
                .into_iter()
                .map(|g| PlannedGroup {
                    tag: g.name,
                    default: g.now,
                    members: g.members.into_iter().map(|m| m.name).collect(),
                })
                .collect();
        }
        catalog
            .planned(engine)
            .iter()
            .cloned()
            .map(|mut group| {
                let chosen = self.state.read(|s| s.selection.get(&group.tag).cloned());
                if let Some(tag) = chosen.filter(|t| group.members.contains(t)) {
                    group.default = tag;
                }
                group
            })
            .collect()
    }

    pub fn groups(&self, engine: &Engine, catalog: &Catalog) -> Vec<GroupInfo> {
        let settings = engine.settings();
        let live = !engine.groups().is_empty();
        let mut infos: Vec<GroupInfo> = self
            .group_members_now(engine, catalog)
            .into_iter()
            .map(|group| {
                let mut info = GroupInfo {
                    key: String::new(),
                    kind: GroupKind::Subscription,
                    name: group.tag.clone(),
                    now: group.default,
                    now_key: None,
                    selectable: true,
                    strategy: None,
                    region: String::new(),
                    member_count: group.members.len() as u32,
                    tag: group.tag,
                };
                if info.tag == TAG_PROXY {
                    info.kind = GroupKind::Main;
                } else if info.tag == TAG_AUTO {
                    info.kind = GroupKind::Auto;
                    info.key = "auto".into();
                    info.strategy = Some(settings.auto_strategy.into());
                    info.region = settings.auto_region.clone();
                } else if let Some(rule) = engine.priority_group(&info.tag) {
                    info.kind = GroupKind::Rule;
                    info.key = rule.key();
                    info.name = rule.label();
                    info.strategy = Some(rule.strategy.into());
                } else if let Some(set) = engine.rule_group(&info.tag) {
                    info.kind = GroupKind::RuleSet;
                    info.key = format!("rule:{}", set.id);
                    info.strategy = set.pick.map(Into::into);
                    info.region = set.region;
                } else if let Some(text) = engine.custom_rule_group_for_tag(&info.tag) {
                    info.kind = GroupKind::TextRules;
                    info.key = format!("custom:{}", text.id);
                    info.strategy = text.pick.map(Into::into);
                    info.region = text.region;
                } else if info.tag == LOCAL_NODES_NAME {
                    info.kind = GroupKind::LocalNodes;
                }
                // With a strategy the engine chooses, not the user, and it
                // has not chosen before the core runs.
                info.selectable = info.strategy.is_none();
                if !live && !info.selectable {
                    info.now.clear();
                }
                info
            })
            .collect();
        let now: HashMap<String, String> = infos
            .iter()
            .map(|g| (g.tag.clone(), g.now.clone()))
            .collect();
        let entries = catalog.entries(engine);
        for info in &mut infos {
            let leaf = leaf(&info.now, |tag| now.get(tag).map(String::as_str));
            info.now_key = entries
                .iter()
                .find(|e| e.tag == leaf)
                .map(|e| e.key.clone());
        }
        infos
    }

    pub fn group_members(&self, engine: &Engine, catalog: &Catalog, tag: &str) -> Vec<GroupMember> {
        let entries = catalog.entries(engine);
        let keys: HashMap<&str, &str> = entries
            .iter()
            .map(|e| (e.tag.as_str(), e.key.as_str()))
            .collect();
        let excluded = engine.auto_exclusions(tag).unwrap_or_default();
        // A usage scope limits what is picked automatically, not what the user picks.
        let picked = self
            .groups(engine, catalog)
            .into_iter()
            .find(|g| g.tag == tag && g.strategy.is_some());
        let scopes = self.state.read(|s| s.scopes.clone());
        let out_of_scope = |key: &str| {
            picked
                .as_ref()
                .is_some_and(|g| scopes.get(key).is_some_and(|s| !s.allows(&g.key)))
        };
        self.group_members_now(engine, catalog)
            .into_iter()
            .find(|g| g.tag == tag)
            .into_iter()
            .flat_map(|g| g.members)
            .map(|member| {
                let key = keys.get(member.as_str()).copied();
                GroupMember {
                    node_key: key.map(str::to_owned),
                    excluded: excluded.contains(&member),
                    out_of_scope: key.is_some_and(out_of_scope),
                    tag: member,
                }
            })
            .collect()
    }

    /// Keeps a node out of a group's automatic selection, or lets it back in.
    /// The core offers this only for a live group; here it also works before
    /// connecting. The last candidate cannot leave.
    pub fn set_excluded(
        &self,
        engine: &Arc<Engine>,
        catalog: &Catalog,
        tag: &str,
        member: &str,
        exclude: bool,
    ) -> crate::Result<()> {
        let group = self
            .groups(engine, catalog)
            .into_iter()
            .find(|g| g.tag == tag && g.strategy.is_some())
            .ok_or(EngineError::NotFound)?;
        let members = self.group_members(engine, catalog, tag);
        let mut nodes = members.iter().filter(|m| m.node_key.is_some());
        if !nodes.clone().any(|m| m.tag == member) {
            return Err(EngineError::NotFound);
        }
        if exclude && !nodes.any(|m| m.tag != member && !m.excluded) {
            return Err(EngineError::LastCandidate);
        }
        engine.update_settings(|s| {
            if exclude {
                s.auto_excluded
                    .entry(group.key)
                    .or_default()
                    .insert(member.to_owned());
            } else if let Some(tags) = s.auto_excluded.get_mut(&group.key) {
                tags.remove(member);
                if tags.is_empty() {
                    s.auto_excluded.remove(&group.key);
                }
            }
        });
        Ok(())
    }

    /// What unmatched traffic uses: live while the core runs, else the choice
    /// that will apply when it starts.
    pub fn current_exit(&self, engine: &Engine, catalog: &Catalog) -> CurrentExit {
        let groups = engine.groups();
        let chosen = groups
            .iter()
            .find(|g| g.name == TAG_PROXY)
            .map(|g| g.now.clone())
            .or_else(|| self.state.read(|s| s.selection.get(TAG_PROXY).cloned()))
            .filter(|tag| !tag.is_empty())
            .unwrap_or_else(|| TAG_AUTO.into());
        let leaf = leaf(&chosen, |tag| {
            groups
                .iter()
                .find(|g| g.name == tag)
                .map(|g| g.now.as_str())
                .filter(|now| !now.is_empty())
        })
        .to_owned();
        let entry = catalog.by_tag(engine, &leaf);
        CurrentExit {
            automatic: chosen == TAG_AUTO,
            latency: match &entry {
                Some(e) => latency(
                    best_latency(engine, &e.tag),
                    engine.is_testing(&e.tag) || engine.is_real_testing(&e.tag),
                ),
                None => Latency::Unknown,
            },
            region: entry.as_ref().and_then(|e| region(engine, &e.tag)),
            name: entry
                .as_ref()
                .map(|e| e.name.clone())
                .or_else(|| (leaf != TAG_AUTO && leaf != TAG_DIRECT).then(|| leaf.clone()))
                .or_else(|| (leaf == TAG_DIRECT).then(|| TAG_DIRECT.to_owned())),
            protocol: entry.as_ref().map(|e| e.protocol.clone()),
            node_key: entry.map(|e| e.key),
        }
    }
}

/// Follows nested groups to what they end in. The limit guards against a loop.
fn leaf<'a>(start: &'a str, now: impl Fn(&str) -> Option<&'a str>) -> &'a str {
    (0..8)
        .try_fold(start, |tag, _| now(tag).ok_or(tag))
        .unwrap_or_else(|leaf| leaf)
}

fn ranked(counts: HashMap<String, u32>) -> Vec<Facet> {
    let mut facets: Vec<Facet> = counts
        .into_iter()
        .map(|(value, count)| Facet { value, count })
        .collect();
    facets.sort_by(|a, b| {
        b.count
            .cmp(&a.count)
            .then_with(|| natural(&a.value, &b.value))
    });
    facets
}

/// "HK 2" before "HK 10".
fn natural(a: &str, b: &str) -> Ordering {
    let (mut a, mut b) = (a.chars().peekable(), b.chars().peekable());
    loop {
        match (a.peek().copied(), b.peek().copied()) {
            (None, None) => return Ordering::Equal,
            (None, _) => return Ordering::Less,
            (_, None) => return Ordering::Greater,
            (Some(x), Some(y)) if x.is_ascii_digit() && y.is_ascii_digit() => {
                let number = |it: &mut std::iter::Peekable<std::str::Chars<'_>>| {
                    let mut value = 0u64;
                    while let Some(digit) = it.peek().and_then(|c| c.to_digit(10)) {
                        value = value.saturating_mul(10).saturating_add(digit.into());
                        it.next();
                    }
                    value
                };
                match number(&mut a).cmp(&number(&mut b)) {
                    Ordering::Equal => {}
                    other => return other,
                }
            }
            (Some(x), Some(y)) => {
                let order = x.to_lowercase().cmp(y.to_lowercase());
                if order != Ordering::Equal {
                    return order;
                }
                a.next();
                b.next();
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_sort_by_their_numbers() {
        let mut names = vec!["HK 10", "hk 2", "HK 1", "JP", "HK"];
        names.sort_by(|a, b| natural(a, b));
        assert_eq!(names, ["HK", "HK 1", "hk 2", "HK 10", "JP"]);
    }
}
