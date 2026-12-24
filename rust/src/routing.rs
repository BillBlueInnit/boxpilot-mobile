//! Rules, base schemes, rule-sets and the route test. Matching, validation and
//! compilation stay in the core; this file maps drafts and explains results.

use std::collections::BTreeSet;
use std::net::IpAddr;
use std::sync::Arc;

use boxpilot_core::config::{TAG_AUTO, TAG_PROXY};
use boxpilot_core::engine::Engine;
use boxpilot_core::geo;
use boxpilot_core::routing::{Candidate, Condition, Kind, Output, Pool, Routing, Rule, SERVICES};
use boxpilot_core::rules::{
    self, CustomRuleKind, RuleMatchLayer, RuleMatchResult, RuleProvider, SERVICE_PRESETS,
};

use crate::catalog::{Catalog, Entry};
use crate::error::{EngineError, InvalidInput, Result, ascii_punctuation, redact};
use crate::host::Host;
use crate::model::*;
use crate::overlay::takes_failure_policy;
use crate::state::{DynamicPool, Fallback};

impl MatchKind {
    fn routed(self) -> Option<Kind> {
        Some(match self {
            Self::Service => Kind::Service,
            Self::DomainSuffix => Kind::Suffix,
            Self::Domain => Kind::Exact,
            Self::DomainKeyword => Kind::Keyword,
            Self::Address => Kind::Ip,
            Self::Port => Kind::Port,
            Self::App => Kind::Process,
            _ => return None,
        })
    }

    fn text(self) -> Option<CustomRuleKind> {
        Some(match self {
            Self::DomainRegex => CustomRuleKind::DomainRegex,
            Self::GeoSite => CustomRuleKind::GeoSite,
            Self::GeoIp => CustomRuleKind::GeoIp,
            Self::SourceAddress => CustomRuleKind::SrcIpCidr,
            Self::Network => CustomRuleKind::Network,
            _ => return None,
        })
    }
}

impl From<Kind> for MatchKind {
    fn from(kind: Kind) -> Self {
        match kind {
            Kind::Service => Self::Service,
            Kind::Suffix => Self::DomainSuffix,
            Kind::Exact => Self::Domain,
            Kind::Keyword => Self::DomainKeyword,
            Kind::Ip => Self::Address,
            Kind::Port => Self::Port,
            Kind::Process => Self::App,
        }
    }
}

/// Services the rule editor offers, in the core's order.
pub(crate) fn service_names() -> Vec<String> {
    SERVICES
        .iter()
        .map(|(name, _)| (*name).to_owned())
        .collect()
}

/// Where a rule's candidates are kept: its own pool, or the shared one.
fn pool_key(rule: &Rule) -> String {
    if rule.pool_id.is_empty() {
        rule.key()
    } else {
        rule.pool_id.clone()
    }
}

fn invalid(kind: InvalidInput) -> EngineError {
    EngineError::Invalid { kind }
}

fn candidate(engine: &Engine, entry: &Entry) -> Candidate {
    Candidate {
        country: engine
            .country(&entry.tag)
            .map(|c| c.code)
            .unwrap_or_default(),
        key: entry.key.clone(),
        name: entry.name.clone(),
        source: entry.source.clone(),
        protocol: entry.protocol.clone(),
    }
}

/// Whether the core itself can hold this filter and follow node changes.
fn native_pool(pool: &CandidatePool) -> Option<Pool> {
    if let Some(members) = &pool.members {
        return Some(Pool {
            selected: Some(members.iter().cloned().collect()),
            ..Pool::default()
        });
    }
    (pool.labels.is_empty()
        && pool.regions.len() <= 1
        && pool.sources.len() <= 1
        && pool.protocols.len() <= 1)
        .then(|| Pool {
            selected: None,
            region: pool.regions.first().cloned().unwrap_or_default(),
            keyword: pool.keyword.trim().to_owned(),
            protocol: pool.protocols.first().cloned().unwrap_or_default(),
            source: pool.sources.first().cloned().unwrap_or_default(),
        })
}

impl Host {
    fn split_pool(
        &self,
        engine: &Engine,
        catalog: &Catalog,
        pool: &CandidatePool,
    ) -> Result<(Pool, Option<DynamicPool>)> {
        if let Some(native) = native_pool(pool) {
            return Ok((native, None));
        }
        let filter = DynamicPool {
            sources: pool.sources.clone(),
            protocols: pool.protocols.clone(),
            regions: pool.regions.clone(),
            labels: pool.labels.clone(),
            keyword: pool.keyword.trim().to_owned(),
        };
        let resolved = self.resolve_pool(engine, catalog, &filter);
        if resolved.selected.as_ref().is_none_or(BTreeSet::is_empty) {
            return Err(EngineError::NoEligibleNode);
        }
        Ok((resolved, Some(filter)))
    }

    pub fn pool(&self, routing: &Routing, key: &str) -> CandidatePool {
        if let Some(filter) = self.state.read(|s| s.pools.get(key).cloned()) {
            return CandidatePool {
                members: None,
                regions: filter.regions,
                sources: filter.sources,
                protocols: filter.protocols,
                labels: filter.labels,
                keyword: filter.keyword,
            };
        }
        let one = |value: &str| {
            if value.is_empty() {
                Vec::new()
            } else {
                vec![value.to_owned()]
            }
        };
        routing
            .pools
            .get(key)
            .map(|pool| CandidatePool {
                members: pool
                    .selected
                    .as_ref()
                    .map(|set| set.iter().cloned().collect()),
                regions: one(&pool.region),
                sources: one(&pool.source),
                protocols: one(&pool.protocol),
                keyword: pool.keyword.clone(),
                ..CandidatePool::default()
            })
            .unwrap_or_default()
    }

    pub fn set_group_pool(
        &self,
        engine: &Arc<Engine>,
        catalog: &Catalog,
        key: &str,
        pool: &CandidatePool,
    ) -> Result<()> {
        let (native, dynamic) = self.split_pool(engine, catalog, pool)?;
        engine.set_pool(key, native)?;
        self.state
            .update(|s| {
                match dynamic {
                    Some(filter) => s.pools.insert(key.to_owned(), filter),
                    None => s.pools.remove(key),
                };
            })
            .map_err(EngineError::storage)?;
        Ok(())
    }

    /// How many nodes a pool would hold, for the editor.
    pub fn preview_pool(
        &self,
        engine: &Engine,
        catalog: &Catalog,
        pool: &CandidatePool,
        rule_id: &str,
    ) -> Vec<String> {
        let routing = engine.settings().routing;
        let native = native_pool(pool);
        let filter = DynamicPool {
            sources: pool.sources.clone(),
            protocols: pool.protocols.clone(),
            regions: pool.regions.clone(),
            labels: pool.labels.clone(),
            keyword: pool.keyword.clone(),
        };
        catalog
            .entries(engine)
            .iter()
            .filter(|e| routing.owner(&e.key).is_none_or(|o| o.id == rule_id))
            .filter(|e| match &native {
                Some(native) => native.accepts(&candidate(engine, e)),
                None => self.accepts(engine, e, &filter),
            })
            .map(|e| e.key.clone())
            .collect()
    }

    // ---------------------------------------------------------------- rules

    pub fn save_rule(
        &self,
        engine: &Arc<Engine>,
        catalog: &Catalog,
        draft: &RuleDraft,
    ) -> Result<String> {
        if draft.conditions.is_empty() {
            return Err(invalid(InvalidInput::Condition));
        }
        if draft.conditions.iter().any(|c| c.kind.routed().is_none()) {
            return self.save_text_rule(engine, catalog, draft);
        }
        let mut rule = Rule {
            enabled: draft.enabled,
            all: draft.match_all,
            conditions: draft
                .conditions
                .iter()
                .map(|c| Condition {
                    kind: c.kind.routed().expect("checked above"),
                    value: match c.kind {
                        MatchKind::Service | MatchKind::App => c.value.trim().to_owned(),
                        _ => ascii_punctuation(&c.value),
                    },
                })
                .collect(),
            ..Rule::default()
        };
        if !draft.id.is_empty() {
            rule.id = draft.id.clone();
        }
        // A port list or an address range is easier to correct than to explain,
        // so the kind of the first bad value is what the editor reports.
        for (condition, source) in rule.conditions.iter().zip(&draft.conditions) {
            if condition.normalized().is_err() {
                return Err(invalid(match source.kind {
                    MatchKind::Domain | MatchKind::DomainSuffix => InvalidInput::Domain,
                    MatchKind::Address => InvalidInput::Address,
                    MatchKind::Port => InvalidInput::Port,
                    _ => InvalidInput::Condition,
                }));
            }
        }
        let mut pool = Pool::default();
        let mut dynamic = None;
        match &draft.exit {
            ExitPolicy::Node { key, dedicated } => {
                rule.output = Output::Fixed;
                rule.fixed = key.clone();
                rule.exclusive = *dedicated;
            }
            ExitPolicy::Automatic {
                strategy,
                pool: wanted,
            } => {
                rule.output = Output::Auto;
                rule.strategy = (*strategy).into();
                (pool, dynamic) = self.split_pool(engine, catalog, wanted)?;
            }
            ExitPolicy::SharedPool { strategy, pool_key } => {
                rule.output = Output::Auto;
                rule.strategy = (*strategy).into();
                rule.pool_id = pool_key.clone();
            }
            ExitPolicy::Group { id } => {
                rule.output = Output::Group;
                rule.pool_id = id.clone();
            }
            ExitPolicy::Proxy => rule.output = Output::Proxy,
            ExitPolicy::Direct => rule.output = Output::Direct,
            ExitPolicy::Block => rule.output = Output::Reject,
        }
        let (id, key) = (rule.id.clone(), rule.key());
        let fallback = match draft.on_failure {
            FailurePolicy::Block => None,
            FailurePolicy::DefaultExit => Some(Fallback::DefaultExit),
            FailurePolicy::Direct => Some(Fallback::Direct),
        }
        .filter(|_| takes_failure_policy(rule.output));
        engine.save_priority_rule(rule, pool)?;
        // Only the overlay reads these, so the core would not see a change.
        let overlay_changed = self
            .state
            .update(|s| {
                match dynamic {
                    Some(filter) => s.pools.insert(key, filter),
                    None => s.pools.remove(&key),
                };
                match fallback {
                    Some(policy) => s.fallbacks.insert(id.clone(), policy),
                    None => s.fallbacks.remove(&id),
                };
            })
            .map_err(EngineError::storage)?;
        if overlay_changed && engine.status().is_running() {
            engine.restart();
        }
        Ok(id)
    }

    /// Kinds only the text rules know take one condition and a plain exit.
    fn save_text_rule(
        &self,
        engine: &Arc<Engine>,
        catalog: &Catalog,
        draft: &RuleDraft,
    ) -> Result<String> {
        let [condition] = draft.conditions.as_slice() else {
            return Err(invalid(InvalidInput::Condition));
        };
        let kind = condition
            .kind
            .text()
            .ok_or_else(|| invalid(InvalidInput::Condition))?;
        let target = match &draft.exit {
            ExitPolicy::Proxy => "proxy".to_owned(),
            ExitPolicy::Direct => "direct".to_owned(),
            ExitPolicy::Block => "reject".to_owned(),
            ExitPolicy::Automatic { .. } => TAG_AUTO.to_owned(),
            ExitPolicy::Group { id } => engine
                .custom_rule_group_tag_for(id)
                .ok_or(EngineError::NotFound)?,
            ExitPolicy::SharedPool { .. } => return Err(invalid(InvalidInput::Condition)),
            ExitPolicy::Node { key, .. } => {
                catalog
                    .by_key(engine, key)
                    .ok_or(EngineError::MissingNode)?
                    .tag
            }
        };
        let value = text_value(kind, &condition.value)?;
        engine.add_structured_custom_rule(kind, &value, &target)?;
        Ok(String::new())
    }

    /// Saves the candidates of a rule under a name and points the rule at them.
    pub fn share_pool(
        &self,
        engine: &Arc<Engine>,
        catalog: &Catalog,
        rule_id: &str,
        name: &str,
    ) -> Result<()> {
        let settings = engine.settings();
        let rule = settings
            .routing
            .rules
            .iter()
            .find(|r| r.id == rule_id && r.output == Output::Auto && r.pool_id.is_empty())
            .cloned()
            .ok_or(EngineError::NotFound)?;
        if name.trim().is_empty() {
            return Err(invalid(InvalidInput::Name));
        }
        let (native, dynamic) =
            self.split_pool(engine, catalog, &self.pool(&settings.routing, &rule.key()))?;
        let old_key = rule.key();
        engine.save_route(rule, native, name)?;
        let key = engine
            .settings()
            .routing
            .rules
            .iter()
            .find(|r| r.id == rule_id)
            .map(|r| r.pool_id.clone())
            .ok_or(EngineError::NotFound)?;
        self.state
            .update(|s| {
                s.pools.remove(&old_key);
                if let Some(filter) = dynamic {
                    s.pools.insert(key, filter);
                }
            })
            .map_err(EngineError::storage)?;
        Ok(())
    }

    pub fn remove_shared_pool(&self, engine: &Arc<Engine>, key: &str) -> Result<()> {
        engine.remove_named_pool(key)?;
        self.state
            .update(|s| {
                s.pools.remove(key);
            })
            .map_err(EngineError::storage)?;
        Ok(())
    }

    pub fn remove_rule(&self, engine: &Arc<Engine>, id: &str) -> Result<()> {
        engine.remove_priority_rule(id)?;
        let key = format!("route:{id}");
        self.state
            .update(|s| {
                s.pools.remove(&key);
                s.fallbacks.remove(id);
                s.applied.remove(&key);
            })
            .map_err(EngineError::storage)?;
        Ok(())
    }

    pub fn overview(&self, engine: &Engine, catalog: &Catalog) -> RoutingOverview {
        let settings = engine.settings();
        let entries = catalog.entries(engine);
        let groups = engine.groups();
        let sets = engine.rule_providers();
        let custom = engine.custom_rule_groups();
        let pools = settings
            .routing
            .named_pools
            .iter()
            .map(|(key, name)| SharedPoolInfo {
                key: key.clone(),
                name: name.clone(),
                pool: self.pool(&settings.routing, key),
                candidates: entries
                    .iter()
                    .filter(|e| {
                        settings.routing.owner(&e.key).is_none()
                            && settings
                                .routing
                                .pools
                                .get(key)
                                .is_some_and(|p| p.accepts(&candidate(engine, e)))
                    })
                    .count() as u32,
                used_by: settings
                    .routing
                    .rules
                    .iter()
                    .filter(|r| r.pool_id == *key)
                    .count() as u32,
            })
            .collect();
        let rules = settings
            .routing
            .rules
            .iter()
            .map(|rule| {
                let mut candidates = 0;
                let mut node = None;
                let mut health = RuleHealth::Ready;
                match rule.output {
                    Output::Fixed => {
                        node = entries
                            .iter()
                            .find(|e| e.key == rule.fixed)
                            .map(|e| e.name.clone());
                        if node.is_none() {
                            health = RuleHealth::MissingNode;
                        }
                    }
                    Output::Group => {
                        node = engine
                            .custom_rule_group_tag_for(&rule.pool_id)
                            .and_then(|tag| groups.iter().find(|g| g.name == tag))
                            .map(|g| g.now.clone())
                            .filter(|now| !now.is_empty());
                        if !custom.iter().any(|g| g.id == rule.pool_id && g.enabled) {
                            health = RuleHealth::NoCandidates;
                        }
                    }
                    Output::Auto => {
                        candidates = entries
                            .iter()
                            .filter(|e| settings.routing.eligible(rule, &candidate(engine, e)))
                            .count() as u32;
                        node = groups
                            .iter()
                            .find(|g| {
                                engine
                                    .priority_group(&g.name)
                                    .is_some_and(|r| r.id == rule.id)
                            })
                            .map(|g| g.now.clone())
                            .filter(|now| !now.is_empty());
                        if candidates == 0 {
                            health = RuleHealth::NoCandidates;
                        }
                    }
                    _ => {}
                }
                if self.overlay.is_failed_over(&rule.id) {
                    health = RuleHealth::FailedOver;
                }
                RuleInfo {
                    draft: RuleDraft {
                        id: rule.id.clone(),
                        enabled: rule.enabled,
                        conditions: rule
                            .conditions
                            .iter()
                            .map(|c| MatchCondition {
                                kind: c.kind.into(),
                                // Stored as `a|b`; shown the way it is typed.
                                value: if c.kind == Kind::Service {
                                    c.value.clone()
                                } else {
                                    c.value.replace('|', ", ")
                                },
                            })
                            .collect(),
                        match_all: rule.all,
                        exit: match rule.output {
                            Output::Fixed => ExitPolicy::Node {
                                key: rule.fixed.clone(),
                                dedicated: rule.exclusive,
                            },
                            Output::Auto if !rule.pool_id.is_empty() => ExitPolicy::SharedPool {
                                strategy: rule.strategy.into(),
                                pool_key: rule.pool_id.clone(),
                            },
                            Output::Auto => ExitPolicy::Automatic {
                                strategy: rule.strategy.into(),
                                pool: self.pool(&settings.routing, &rule.key()),
                            },
                            Output::Group => ExitPolicy::Group {
                                id: rule.pool_id.clone(),
                            },
                            Output::Proxy => ExitPolicy::Proxy,
                            Output::Direct => ExitPolicy::Direct,
                            Output::Reject => ExitPolicy::Block,
                        },
                        on_failure: self.failure_policy(&rule.id),
                    },
                    node,
                    candidates,
                    health,
                }
            })
            .collect();
        RoutingOverview {
            mode: settings.mode.into(),
            profile: engine.active_rule_profile().map(Into::into),
            bypass_china: settings.bypass_cn,
            block_ads: settings.block_ads,
            default_direct: settings.final_direct,
            rules,
            pools,
            text_rule_count: engine.custom_rules_parsed().len() as u32,
            rule_set_count: sets.len() as u32,
            rule_sets_enabled: sets.iter().filter(|p| p.enabled).count() as u32,
        }
    }

    fn failure_policy(&self, id: &str) -> FailurePolicy {
        match self.state.read(|s| s.fallbacks.get(id).copied()) {
            None => FailurePolicy::Block,
            Some(Fallback::DefaultExit) => FailurePolicy::DefaultExit,
            Some(Fallback::Direct) => FailurePolicy::Direct,
        }
    }

    // ----------------------------------------------------------- route test

    /// Explains what happens to one connection. Every match comes from the
    /// core's own matcher: after each hit, that rule alone is switched off in a
    /// copy of the settings and the matcher runs again, which yields the rules
    /// the first one hides.
    pub fn test_route(
        &self,
        engine: &Engine,
        catalog: &Catalog,
        query: &str,
        app: Option<&str>,
    ) -> Result<RouteReport> {
        let query = ascii_punctuation(query);
        let query = query.as_str();
        let app = app.map(str::trim).filter(|a| !a.is_empty());
        if query.is_empty() && app.is_none() {
            return Err(invalid(InvalidInput::Domain));
        }
        // With only an app given, nothing about the destination may match.
        let destination = if query.is_empty() {
            "destination.invalid"
        } else {
            query
        };
        let steps = self.trace(engine, destination, app);
        let mut steps = steps.into_iter();
        let mut matched = steps.next().ok_or_else(|| invalid(InvalidInput::Domain))?;
        // The core also knows when reservations leave a target without a node.
        if app.is_none()
            && let Some(result) = engine.test_rule_match(destination)
            && result.target == "reject"
        {
            matched.target = "reject".into();
        }
        let settings = engine.settings();
        let groups = engine.groups();
        let (key, group) = match &matched.layer {
            _ if matched.target == "reject" || matched.target == "direct" => (None, None),
            RouteLayer::Rule { id } => {
                let rule = settings.routing.rules.iter().find(|r| &r.id == id);
                match rule.map(|r| r.output) {
                    Some(Output::Auto) => (
                        rule.map(pool_key),
                        groups
                            .iter()
                            .find(|g| engine.priority_group(&g.name).is_some_and(|r| &r.id == id))
                            .map(|g| g.name.clone()),
                    ),
                    Some(Output::Group) => {
                        let group = rule.map(|r| r.pool_id.as_str()).unwrap_or_default();
                        (
                            Some(format!("custom:{group}")),
                            engine.custom_rule_group_tag_for(group),
                        )
                    }
                    Some(Output::Fixed) => (None, None),
                    _ => (Some("auto".into()), Some(TAG_PROXY.into())),
                }
            }
            RouteLayer::RuleSet { id, .. } if engine.rule_group_tag_for(id).is_some() => {
                (Some(format!("rule:{id}")), engine.rule_group_tag_for(id))
            }
            _ if matched.target.eq_ignore_ascii_case("proxy") => {
                (Some("auto".into()), Some(TAG_PROXY.into()))
            }
            _ => {
                let known = groups.iter().find(|g| g.name == matched.target);
                let key = known.map(|g| match engine.custom_rule_group_for_tag(&g.name) {
                    Some(custom) => format!("custom:{}", custom.id),
                    None => "auto".into(),
                });
                (key, known.map(|g| g.name.clone()))
            }
        };
        let node = match (&group, matched.target.as_str()) {
            (_, "reject" | "direct") => None,
            (Some(tag), _) if tag == TAG_PROXY => self.current_exit(engine, catalog).name,
            (Some(tag), _) => {
                let mut leaf = tag.clone();
                for _ in 0..8 {
                    match groups.iter().find(|g| g.name == leaf) {
                        Some(g) if !g.now.is_empty() => leaf = g.now.clone(),
                        _ => break,
                    }
                }
                Some(
                    catalog
                        .by_tag(engine, &leaf)
                        .map(|e| e.name)
                        .unwrap_or(leaf),
                )
            }
            (None, target) => catalog
                .by_tag(engine, target)
                .or_else(|| catalog.by_key(engine, target))
                .map(|e| e.name),
        };
        let rule_id = match &matched.layer {
            RouteLayer::Rule { id } => id.clone(),
            _ => String::new(),
        };
        Ok(RouteReport {
            query: if query.is_empty() {
                app.unwrap_or_default().to_owned()
            } else {
                query.to_owned()
            },
            candidates: key
                .map(|key| {
                    self.candidate_reports(
                        engine,
                        catalog,
                        &settings.routing,
                        &key,
                        node.as_deref(),
                    )
                })
                .unwrap_or_default(),
            overridden: steps.collect(),
            group,
            node,
            on_failure: self.failure_policy(&rule_id),
            failed_over: self.overlay.is_failed_over(&rule_id),
            matched,
        })
    }

    fn trace(&self, engine: &Engine, query: &str, app: Option<&str>) -> Vec<RouteStep> {
        let mut settings = engine.settings();
        let mut groups = engine.custom_rule_groups();
        let mut sets = engine.rule_providers();
        let rules_dir = engine.paths().rules_dir();
        let geoip = engine.paths().root.join("geoip").join("country.mmdb");
        let china = |ip: IpAddr| {
            geo::lookup(&geoip, &[ip])
                .ok()
                .and_then(|found| found.get(&ip).cloned())
                .is_some_and(|code| code == "CN")
        };
        // The matcher takes one text, so a rule that also names an app is
        // evaluated here, with the same `Rule::matches` it uses.
        let mut by_app: Vec<Rule> = Vec::new();
        if let Some(app) = app {
            let (domain, ip, port) = destination(query);
            by_app = settings
                .routing
                .rules
                .iter()
                .filter(|r| r.matches(domain.as_deref(), ip, port, Some(app)))
                .cloned()
                .collect();
            settings.routing.rules.clear();
        }
        let mut steps = Vec::new();
        // Bounded by the number of rules; the limit only guards a stuck copy.
        for _ in 0..256 {
            let Some(hit) =
                rules::match_rule_query(query, &settings, &groups, &sets, &rules_dir, china)
            else {
                break;
            };
            let layer = layer(&hit);
            let system = matches!(
                layer,
                RouteLayer::PrivateNetwork | RouteLayer::Mode | RouteLayer::System { .. }
            );
            if !system {
                for rule in by_app.drain(..) {
                    steps.push(self.rule_step(&rule));
                }
            }
            let last = matches!(layer, RouteLayer::PrivateNetwork | RouteLayer::DefaultExit);
            match &hit.layer {
                RuleMatchLayer::Priority { id } => {
                    settings.routing.rules.retain(|r| &r.id != id);
                }
                RuleMatchLayer::CustomRule { line_index } => {
                    match rules::set_custom_rule_enabled(&settings.custom_rules, *line_index, false)
                    {
                        Some(text) => settings.custom_rules = text,
                        None => break,
                    }
                }
                RuleMatchLayer::CustomGroup { id, .. } => {
                    groups
                        .iter_mut()
                        .filter(|g| &g.id == id)
                        .for_each(|g| g.enabled = false);
                }
                RuleMatchLayer::RuleSet { id, .. } => sets.retain(|p: &RuleProvider| &p.id != id),
                RuleMatchLayer::BuiltIn { name } => match name.as_str() {
                    "Mode" => settings.mode = boxpilot_core::model::ProxyMode::Rule,
                    "block_ads" => settings.block_ads = false,
                    "bypass_cn" => settings.bypass_cn = false,
                    _ => settings.game_direct_bypass = false,
                },
                RuleMatchLayer::PrivateIp | RuleMatchLayer::Fallback => {}
            }
            steps.push(match &hit.layer {
                RuleMatchLayer::Priority { id } => engine
                    .settings()
                    .routing
                    .rules
                    .iter()
                    .find(|r| &r.id == id)
                    .map(|r| self.rule_step(r))
                    .unwrap_or_else(|| step(layer.clone(), &hit)),
                _ => step(layer, &hit),
            });
            if last {
                break;
            }
        }
        steps
    }

    fn rule_step(&self, rule: &Rule) -> RouteStep {
        RouteStep {
            layer: RouteLayer::Rule {
                id: rule.id.clone(),
            },
            condition: rule.label(),
            target: match rule.output {
                Output::Direct => "direct".into(),
                Output::Reject => "reject".into(),
                Output::Fixed => rule.fixed.clone(),
                Output::Auto => "auto".into(),
                Output::Proxy => "proxy".into(),
                Output::Group => "group".into(),
            },
            approximate: false,
        }
    }

    fn candidate_reports(
        &self,
        engine: &Engine,
        catalog: &Catalog,
        routing: &Routing,
        key: &str,
        node: Option<&str>,
    ) -> Vec<CandidateReport> {
        let excluded = engine
            .settings()
            .auto_excluded
            .get(key)
            .cloned()
            .unwrap_or_default();
        let pool = routing.pools.get(key);
        let mut reports: Vec<CandidateReport> = catalog
            .entries(engine)
            .iter()
            .map(|entry| {
                let verdict = if let Some(owner) = routing.owner(&entry.key) {
                    CandidateVerdict::Reserved {
                        rule: owner.label(),
                    }
                } else if pool.is_some_and(|p| !p.accepts(&candidate(engine, entry))) {
                    CandidateVerdict::OutsidePool
                } else if node == Some(entry.name.as_str()) {
                    CandidateVerdict::Selected
                } else if excluded.contains(&entry.tag) {
                    CandidateVerdict::Excluded
                } else if engine.delay(&entry.tag) == Some(None) {
                    CandidateVerdict::Unreachable
                } else {
                    CandidateVerdict::Eligible
                };
                CandidateReport {
                    node_key: entry.key.clone(),
                    name: entry.name.clone(),
                    verdict,
                }
            })
            .collect();
        reports.sort_by_key(|r| match r.verdict {
            CandidateVerdict::Selected => 0,
            CandidateVerdict::Eligible => 1,
            CandidateVerdict::Unreachable => 2,
            CandidateVerdict::Reserved { .. } => 3,
            CandidateVerdict::Excluded => 4,
            CandidateVerdict::OutsidePool => 5,
        });
        reports
    }
}

fn step(layer: RouteLayer, hit: &RuleMatchResult) -> RouteStep {
    RouteStep {
        layer,
        condition: hit.rule.clone(),
        target: hit.target.clone(),
        approximate: hit.approximate,
    }
}

fn layer(hit: &RuleMatchResult) -> RouteLayer {
    match &hit.layer {
        RuleMatchLayer::Priority { id } => RouteLayer::Rule { id: id.clone() },
        RuleMatchLayer::PrivateIp => RouteLayer::PrivateNetwork,
        RuleMatchLayer::CustomRule { line_index } => RouteLayer::TextRule {
            line: *line_index as u32,
        },
        RuleMatchLayer::CustomGroup { name, .. } => RouteLayer::TextGroup { name: name.clone() },
        RuleMatchLayer::RuleSet { id, name } => RouteLayer::RuleSet {
            id: id.clone(),
            name: name.clone(),
        },
        RuleMatchLayer::BuiltIn { name } => match name.as_str() {
            "Mode" => RouteLayer::Mode,
            "block_ads" => RouteLayer::BlockAds,
            "bypass_cn" => RouteLayer::BypassChina,
            _ => RouteLayer::System { name: name.clone() },
        },
        RuleMatchLayer::Fallback => RouteLayer::DefaultExit,
    }
}

/// Host and port of what the user typed: an address, a domain or a whole URL.
fn destination(query: &str) -> (Option<String>, Option<IpAddr>, Option<u16>) {
    if let Ok(ip) = query.parse::<IpAddr>() {
        return (None, Some(ip), None);
    }
    let text = if query.contains("://") {
        query.to_owned()
    } else {
        format!("none://{query}")
    };
    let Ok(url) = url::Url::parse(&text) else {
        return (None, None, None);
    };
    let host = url.host_str().unwrap_or_default().trim_matches(['[', ']']);
    match host.parse::<IpAddr>() {
        Ok(ip) => (None, Some(ip), url.port()),
        Err(_) => (Some(host.to_ascii_lowercase()), None, url.port()),
    }
}

// ----------------------------------------------------------------- rule-sets

pub(crate) fn rule_sets(engine: &Engine) -> Vec<RuleSetInfo> {
    engine
        .rule_providers()
        .into_iter()
        .map(|p| RuleSetInfo {
            updating: engine.is_updating(&p.id),
            editable: engine.rule_provider_text_file(&p.id).is_some(),
            remote: p.is_remote(),
            format: p.format.into(),
            rule_count: p
                .stored
                .filter(|format| *format != rules::RuleFormat::SingBoxBinary)
                .map(|_| p.rule_count as u32),
            last_error: p.last_error.as_deref().map(redact),
            strategy: p.pick.map(Into::into),
            id: p.id,
            name: p.name,
            source: p.source,
            target: p.target,
            enabled: p.enabled,
            interval_hours: p.interval_hours,
            last_update: p.last_update,
            own_group: p.own_group,
            region: p.region,
            preset: p.preset,
        })
        .collect()
}

pub(crate) fn save_rule_set(engine: &Arc<Engine>, draft: &RuleSetDraft) -> Result<String> {
    if draft.name.trim().is_empty() {
        return Err(invalid(InvalidInput::Name));
    }
    let source = draft.source.trim();
    let remote = source.starts_with("https://") || source.starts_with("http://");
    if remote && url::Url::parse(source).is_err()
        || !remote && !std::path::Path::new(source).is_file()
    {
        return Err(invalid(InvalidInput::Url));
    }
    let mut provider = engine
        .rule_providers()
        .into_iter()
        .find(|p| p.id == draft.id)
        .unwrap_or_default();
    provider.name = draft.name.trim().to_owned();
    provider.source = source.to_owned();
    provider.format = draft.format.into();
    provider.target = draft.target.clone();
    provider.interval_hours = draft.interval_hours;
    provider.own_group = draft.own_group && provider.can_own_group();
    Ok(engine.try_save_rule_provider(provider)?)
}

pub(crate) fn services(engine: &Engine) -> Vec<ServiceInfo> {
    SERVICE_PRESETS
        .iter()
        .map(|p| ServiceInfo {
            id: p.id.into(),
            name: p.name.into(),
            category: p.category.into(),
            default_target: p.default_target.into(),
            added: engine.has_service_preset(p.id),
        })
        .collect()
}

/// A text rule's value as the core stores it.
fn text_value(kind: CustomRuleKind, value: &str) -> Result<String> {
    let value = match kind {
        CustomRuleKind::DomainRegex => value.trim().to_owned(),
        _ => ascii_punctuation(value),
    };
    let value = rules::normalize_custom_value(kind, &value);
    rules::validate_custom_value(kind, &value).map_err(|_| {
        invalid(match kind {
            CustomRuleKind::DomainRegex => InvalidInput::Regex,
            CustomRuleKind::Domain | CustomRuleKind::DomainSuffix => InvalidInput::Domain,
            CustomRuleKind::IpCidr | CustomRuleKind::SrcIpCidr => InvalidInput::Address,
            CustomRuleKind::DstPort => InvalidInput::Port,
            _ => InvalidInput::Condition,
        })
    })?;
    Ok(value)
}

pub(crate) fn text_rule_groups(engine: &Engine) -> Vec<TextRuleGroup> {
    engine
        .custom_rule_groups()
        .into_iter()
        .map(|g| TextRuleGroup {
            id: g.id,
            name: g.name,
            target: g.target,
            enabled: g.enabled,
            own_group: g.own_group,
        })
        .collect()
}

pub(crate) fn save_text_rule(engine: &Arc<Engine>, draft: &TextRuleDraft) -> Result<()> {
    let kind: CustomRuleKind = draft.kind.into();
    let value = text_value(kind, &draft.value)?;
    let group = draft.group.as_deref();
    let Some(line) = draft.line else {
        engine.add_structured_custom_rule_in_group(kind, &value, &draft.target, group)?;
        return Ok(());
    };
    let before = text_rules(engine)
        .into_iter()
        .find(|r| r.line == line)
        .ok_or(EngineError::NotFound)?;
    let line = line as usize;
    // Out of a group it takes the exit asked for, inside one the group's.
    let target = match text_rule_groups(engine)
        .into_iter()
        .find(|g| Some(g.id.as_str()) == group)
    {
        Some(_) if before.group == draft.group => before.target,
        _ => draft.target.clone(),
    };
    engine.update_custom_rule(line, kind, &value, &target, draft.enabled)?;
    if before.group != draft.group {
        // Last, because it changes the line.
        engine.move_custom_rule_to_group(line, group)?;
    }
    Ok(())
}

pub(crate) fn save_text_rule_group(engine: &Arc<Engine>, wanted: &TextRuleGroup) -> Result<String> {
    let name = wanted.name.trim();
    let groups = text_rule_groups(engine);
    let taken = |g: &TextRuleGroup| g.id != wanted.id && g.name.eq_ignore_ascii_case(name);
    if name.is_empty() || groups.iter().any(taken) {
        return Err(invalid(InvalidInput::Name));
    }
    let id = if wanted.id.is_empty() {
        engine.create_custom_rule_group(name.into(), wanted.target.clone(), wanted.own_group)?
    } else {
        wanted.id.clone()
    };
    let now = text_rule_groups(engine)
        .into_iter()
        .find(|g| g.id == id)
        .ok_or(EngineError::NotFound)?;
    if now.name != name {
        engine.rename_custom_rule_group(&id, name.into())?;
    }
    if now.target != wanted.target || now.own_group != wanted.own_group {
        engine.set_custom_rule_group_target(&id, wanted.target.clone(), wanted.own_group);
    }
    if now.enabled != wanted.enabled {
        engine.set_custom_rule_group_enabled(&id, wanted.enabled);
    }
    Ok(id)
}

/// Its rules stay, outside any group. A group that is the exit of a custom
/// rule cannot go.
pub(crate) fn remove_text_rule_group(engine: &Arc<Engine>, id: &str) -> Result<()> {
    let used = |r: &Rule| r.output == Output::Group && r.pool_id == id;
    if engine.settings().routing.rules.iter().any(used) {
        return Err(EngineError::InUse);
    }
    engine.remove_custom_rule_group(id);
    Ok(())
}

pub(crate) fn text_rules(engine: &Engine) -> Vec<TextRule> {
    let groups = engine.custom_rule_groups();
    let id = |name: String| {
        groups
            .iter()
            .find(|g| g.name.eq_ignore_ascii_case(&name))
            .map(|g| g.id.clone())
    };
    engine
        .custom_rules_parsed()
        .into_iter()
        .map(|r| TextRule {
            line: r.line_index as u32,
            kind: r.kind.map(Into::into),
            value: r.value,
            target: r.target,
            enabled: r.enabled,
            raw: r.raw,
            error: r.error,
            group: r.group.and_then(id),
        })
        .collect()
}
