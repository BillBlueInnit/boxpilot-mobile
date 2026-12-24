//! Keeps the core's per-group exclusions and candidate pools in step with
//! node scopes and dynamic filters. A group created later is covered without
//! the user opening it.

use std::collections::{BTreeMap, BTreeSet};
use std::sync::Arc;

use anyhow::Result;
use boxpilot_core::engine::Engine;
use boxpilot_core::routing::{Output, Pool};

use crate::catalog::Catalog;
use crate::error::EngineError;
use crate::host::Host;
use crate::state::{DynamicPool, Scope};

/// Every group the engine picks a node for, by its stable key.
pub(crate) fn automatic_groups(engine: &Engine) -> Vec<(String, String)> {
    let mut groups = vec![("auto".to_owned(), String::new())];
    groups.extend(
        engine
            .settings()
            .routing
            .rules
            .iter()
            .filter(|r| r.output == Output::Auto)
            .map(|r| (r.key(), r.label())),
    );
    groups.extend(
        engine
            .custom_rule_groups()
            .into_iter()
            .filter(|g| g.own_group && g.can_own_group())
            .map(|g| (format!("custom:{}", g.id), g.name)),
    );
    groups.extend(
        engine
            .rule_providers()
            .into_iter()
            .filter(|p| p.own_group && p.can_own_group())
            .map(|p| (format!("rule:{}", p.id), p.name)),
    );
    groups
}

impl Host {
    /// Applies scopes and dynamic pools. Safe to call on every change: it
    /// writes only when the outcome differs.
    pub fn reconcile(&self, engine: &Arc<Engine>, catalog: &Catalog) -> Result<()> {
        self.reconcile_pools(engine, catalog);
        self.reconcile_scopes(engine, catalog)
    }

    fn reconcile_scopes(&self, engine: &Arc<Engine>, catalog: &Catalog) -> Result<()> {
        let (scopes, applied) = self.state.read(|s| (s.scopes.clone(), s.applied.clone()));
        if scopes.is_empty() && applied.is_empty() {
            return Ok(());
        }
        let entries = catalog.entries(engine);
        let mut wanted: BTreeMap<String, BTreeSet<String>> = BTreeMap::new();
        for (group, _) in automatic_groups(engine) {
            let out: BTreeSet<String> = entries
                .iter()
                .filter(|e| scopes.get(&e.key).is_some_and(|s| !s.allows(&group)))
                .map(|e| e.tag.clone())
                .collect();
            if !out.is_empty() {
                wanted.insert(group, out);
            }
        }
        let before = engine.settings().auto_excluded;
        let mut next = before.clone();
        for (group, tags) in &applied {
            if let Some(current) = next.get_mut(group) {
                current.retain(|tag| !tags.contains(tag));
            }
        }
        let mut record = BTreeMap::new();
        for (group, tags) in wanted {
            let current = next.entry(group.clone()).or_default();
            // Remember only what this adds, so the user's own exclusions stay theirs.
            let added: BTreeSet<String> = tags
                .into_iter()
                .filter(|tag| current.insert(tag.clone()))
                .collect();
            record.insert(group, added);
        }
        next.retain(|_, tags| !tags.is_empty());
        self.state.update(|s| s.applied = record)?;
        if next != before {
            engine.update_settings(|s| s.auto_excluded = next);
        }
        Ok(())
    }

    fn reconcile_pools(&self, engine: &Arc<Engine>, catalog: &Catalog) {
        let pools = self.state.read(|s| s.pools.clone());
        if pools.is_empty() {
            return;
        }
        let current = engine.settings().routing.pools;
        for (key, filter) in pools {
            let Some(existing) = current.get(&key) else {
                continue;
            };
            let pool = self.resolve_pool(engine, catalog, &filter);
            // While nothing matches (a region not measured yet, a failed
            // update) the previous members stay in force.
            if pool.selected.as_ref().is_some_and(BTreeSet::is_empty) || *existing == pool {
                continue;
            }
            if let Err(error) = engine.set_pool(&key, pool) {
                log::warn!("candidates of {key}: {error:#}");
            }
        }
    }

    pub fn resolve_pool(&self, engine: &Engine, catalog: &Catalog, filter: &DynamicPool) -> Pool {
        Pool {
            selected: Some(
                catalog
                    .entries(engine)
                    .iter()
                    .filter(|e| self.accepts(engine, e, filter))
                    .map(|e| e.key.clone())
                    .collect(),
            ),
            ..Pool::default()
        }
    }

    pub fn set_scope(
        &self,
        engine: &Arc<Engine>,
        catalog: &Catalog,
        keys: &[String],
        scope: Option<Scope>,
    ) -> crate::Result<()> {
        let entries = catalog.entries(engine);
        let routing = engine.settings().routing;
        if keys.iter().any(|k| routing.owner(k).is_some()) {
            return Err(EngineError::NodeReserved);
        }
        if let Some(scope) = &scope {
            // Automatic selection must keep at least one node to pick.
            let left = self.state.read(|s| {
                entries.iter().any(|e| {
                    routing.owner(&e.key).is_none()
                        && if keys.contains(&e.key) {
                            scope.allows("auto")
                        } else {
                            s.scopes.get(&e.key).is_none_or(|s| s.allows("auto"))
                        }
                })
            });
            if !left {
                return Err(EngineError::LastCandidate);
            }
        }
        self.state
            .update(|s| {
                for key in keys {
                    match &scope {
                        Some(scope) => s.scopes.insert(key.clone(), scope.clone()),
                        None => s.scopes.remove(key),
                    };
                }
            })
            .map_err(EngineError::storage)?;
        catalog.touch();
        self.reconcile_scopes(engine, catalog)
            .map_err(EngineError::storage)
    }
}
