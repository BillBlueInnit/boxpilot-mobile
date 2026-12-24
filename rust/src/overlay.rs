//! Mobile additions to the configuration the core generated: app matching and
//! the network stack on Android, failure policies, and the tunnel limits of a
//! network extension.
//!
//! The core compares its own file when deciding whether to reload, so nothing
//! here can cause a reload loop. A rule that cannot be located keeps the core's
//! own behaviour, which blocks.

use std::collections::{BTreeMap, HashMap};
use std::sync::Mutex;

use anyhow::Result;
use boxpilot_core::config::{TAG_DIRECT, TAG_PROXY};
use boxpilot_core::routing::{Kind, Output, Routing, Rule};
use serde_json::{Value, json};

use crate::host::Platform;
use crate::state::Fallback;

/// Above 4064 bytes utun throughput collapses inside a network extension.
pub(crate) const IOS_MAX_MTU: u32 = 4064;

/// A selector in front of one rule's exit that a failure can switch.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Guard {
    pub rule_id: String,
    pub tag: String,
    pub primary: String,
    pub fallback: String,
}

#[derive(Default)]
pub struct Overlay {
    guards: Mutex<Vec<Guard>>,
    /// Rules whose traffic currently takes the fallback.
    failed_over: Mutex<HashMap<String, bool>>,
}

impl Overlay {
    pub fn guards(&self) -> Vec<Guard> {
        self.guards
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .clone()
    }

    pub fn is_failed_over(&self, rule_id: &str) -> bool {
        self.failed_over
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .get(rule_id)
            .copied()
            .unwrap_or(false)
    }

    /// Returns whether this changed anything.
    pub fn set_failed_over(&self, rule_id: &str, failed: bool) -> bool {
        self.failed_over
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .insert(rule_id.to_owned(), failed)
            .unwrap_or(false)
            != failed
    }

    pub fn clear(&self) {
        self.guards
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .clear();
        self.failed_over
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .clear();
    }

    pub fn apply(
        &self,
        config: &str,
        platform: Platform,
        routing: &Routing,
        fallbacks: &BTreeMap<String, Fallback>,
    ) -> Result<String> {
        let mut config: Value = serde_json::from_str(config)?;
        let guards = add_guards(&mut config, routing, fallbacks);
        self.clear();
        *self.guards.lock().unwrap_or_else(|p| p.into_inner()) = guards;
        match platform {
            Platform::Android => {
                if let Some(rules) = config.pointer_mut("/route/rules") {
                    match_packages(rules);
                }
                use_own_network_stack(&mut config);
            }
            Platform::Ios => limit_mtu(&mut config),
        }
        Ok(config.to_string())
    }
}

/// Android identifies an app by its package; sing-box never sees a process name
/// there. The core's process condition therefore holds package names.
fn match_packages(value: &mut Value) {
    match value {
        Value::Array(items) => items.iter_mut().for_each(match_packages),
        Value::Object(map) => {
            if let Some(names) = map.remove("process_name") {
                map.insert("package_name".into(), names);
            }
            if let Some(rules) = map.get_mut("rules") {
                match_packages(rules);
            }
        }
        _ => {}
    }
}

/// The system and mixed stacks let the kernel carry TCP between the tunnel and
/// a socket of this app. That needs the app inside its own VPN, and Android
/// breaks such an app when it is updated while connected (see `PerApp.kt`). The
/// app stays outside, so TCP has to end in the core itself.
fn use_own_network_stack(config: &mut Value) {
    for inbound in config["inbounds"].as_array_mut().into_iter().flatten() {
        if inbound["type"] == "tun" {
            inbound["stack"] = json!("gvisor");
        }
    }
}

fn limit_mtu(config: &mut Value) {
    for inbound in config["inbounds"].as_array_mut().into_iter().flatten() {
        if inbound["type"] == "tun"
            && inbound["mtu"]
                .as_u64()
                .is_some_and(|m| m > IOS_MAX_MTU.into())
        {
            inbound["mtu"] = json!(IOS_MAX_MTU);
        }
    }
}

fn add_guards(
    config: &mut Value,
    routing: &Routing,
    fallbacks: &BTreeMap<String, Fallback>,
) -> Vec<Guard> {
    let mut guards = Vec::new();
    let mut selectors = Vec::new();
    // With every node reserved the default exit holds only "direct", and
    // falling back to it would expose traffic the user chose to protect.
    let proxy_usable = config["outbounds"]
        .as_array()
        .into_iter()
        .flatten()
        .find(|o| o["tag"] == TAG_PROXY)
        .and_then(|o| o["outbounds"].as_array())
        .is_some_and(|members| members.iter().any(|m| m != TAG_DIRECT));
    let Some(rules) = config
        .pointer_mut("/route/rules")
        .and_then(Value::as_array_mut)
    else {
        return guards;
    };
    // Equal conditions can appear twice; each rule claims the first free entry.
    let mut from = 0;
    for rule in routing.rules.iter().filter(|r| r.enabled) {
        let Some(wanted) = condition_json(rule) else {
            continue;
        };
        let Some(at) = (from..rules.len()).find(|&i| without_exit(&rules[i]) == wanted) else {
            log::warn!("route {}: not found in the configuration", rule.id);
            continue;
        };
        from = at + 1;
        if !takes_failure_policy(rule.output) {
            continue;
        }
        let Some(fallback) = fallbacks.get(&rule.id) else {
            continue;
        };
        let fallback = match fallback {
            Fallback::DefaultExit if !proxy_usable => continue,
            Fallback::DefaultExit => TAG_PROXY,
            Fallback::Direct => TAG_DIRECT,
        };
        let entry = rules[at].as_object_mut().expect("route rules are objects");
        match entry
            .get("outbound")
            .and_then(Value::as_str)
            .map(str::to_owned)
        {
            Some(primary) => {
                let tag = format!("BoxPilot-guard-{}", rule.id);
                entry.insert("outbound".into(), json!(tag));
                selectors.push(json!({
                    "type": "selector",
                    "tag": tag,
                    "outbounds": [primary, fallback],
                    "default": primary,
                    "interrupt_exist_connections": true,
                }));
                guards.push(Guard {
                    rule_id: rule.id.clone(),
                    tag,
                    primary,
                    fallback: fallback.into(),
                });
            }
            // The core found no usable node and blocks; the user chose otherwise.
            None => {
                entry.remove("action");
                entry.insert("outbound".into(), json!(fallback));
            }
        }
    }
    if let Some(outbounds) = config["outbounds"].as_array_mut() {
        outbounds.extend(selectors);
    }
    guards
}

/// The default exit has no fallback of its own, and direct or blocked traffic
/// needs none.
pub(crate) fn takes_failure_policy(output: Output) -> bool {
    matches!(output, Output::Fixed | Output::Auto | Output::Group)
}

fn without_exit(rule: &Value) -> Value {
    let mut rule = rule.clone();
    if let Some(map) = rule.as_object_mut() {
        map.remove("outbound");
        map.remove("action");
    }
    rule
}

/// The matching half of the entry the core compiles for a rule. The core keeps
/// its compiler private; `overlay_finds_every_kind_of_rule` pins the two together.
fn condition_json(rule: &Rule) -> Option<Value> {
    let mut parts = rule
        .conditions
        .iter()
        .map(|condition| {
            let values = condition.normalized().ok()?;
            Some(match condition.kind {
                Kind::Service | Kind::Suffix => json!({ "domain_suffix": values }),
                Kind::Exact => json!({ "domain": values }),
                Kind::Keyword => json!({ "domain_keyword": values }),
                Kind::Ip => json!({ "ip_cidr": values }),
                Kind::Port => {
                    let ports: Vec<u16> = values.iter().filter_map(|v| v.parse().ok()).collect();
                    json!({ "port": ports })
                }
                Kind::Process => json!({ "process_name": values }),
            })
        })
        .collect::<Option<Vec<_>>>()?;
    match parts.len() {
        0 => None,
        1 => parts.pop(),
        _ => Some(json!({
            "type": "logical",
            "mode": if rule.all { "and" } else { "or" },
            "rules": parts,
        })),
    }
}
