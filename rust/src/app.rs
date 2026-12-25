//! The one object the apps hold: opens the engine, runs the background tasks
//! and exposes every operation with its own type.

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use boxpilot_core::config::{CoreVersion, TAG_AUTO, TAG_PROXY};
use boxpilot_core::engine::{CoreStatus, Engine, Event};
use boxpilot_core::model::now_unix;
use boxpilot_core::store::Paths;
use tokio::runtime::{Handle, Runtime};
use tokio::sync::mpsc::UnboundedReceiver;

use crate::activity::{self, Activity};
use crate::backup;
use crate::catalog::Catalog;
use crate::error::{EngineError, InvalidInput, Result, redact};
use crate::events::{Batch, Change, EngineListener, notice};
use crate::host::{Host, HostHandle, Platform, PlatformHost, StopReason};
use crate::model::*;
use crate::overlay::Overlay;
use crate::state::{Scope, StateFile};
use crate::updates::{self, Updates};
use crate::{diagnose, routing, scopes, settings, subscriptions};

/// Events arriving within this window become one notice to the UI.
const BATCH: Duration = Duration::from_millis(120);
/// How often a rule with a failure policy has its exit checked.
const GUARD_INTERVAL: Duration = Duration::from_secs(20);
/// Checks in a row before a rule switches, so one lost packet does not.
const GUARD_THRESHOLD: u32 = 2;

#[derive(uniffi::Record)]
pub struct OpenOptions {
    /// The data folder, shared with the VPN extension on iOS.
    pub data_dir: String,
    /// Version of the embedded core.
    pub core_version: String,
    pub platform: Platform,
}

/// How the tunnel looks from outside, which outlives a core reload.
#[derive(Default)]
struct Session {
    since_ms: Option<i64>,
    /// The user asked to stop; the engine is still winding down.
    leaving: bool,
}

struct Shared {
    engine: Arc<Engine>,
    host: Arc<Host>,
    catalog: Catalog,
    activity: Activity,
    listener: Arc<dyn EngineListener>,
    session: Mutex<Session>,
    /// The UI is on screen; measurements and traffic are only sent then.
    visible: AtomicBool,
    /// Holds the newest reload hold, so an older timer cannot release it.
    hold: AtomicU64,
    updates: Updates,
}

#[derive(uniffi::Object)]
pub struct BoxPilot {
    shared: Arc<Shared>,
    handle: Handle,
    runtime: Mutex<Option<Runtime>>,
}

fn init_logging() {
    static ONCE: OnceLock<()> = OnceLock::new();
    ONCE.get_or_init(|| {
        #[cfg(target_os = "android")]
        android_logger::init_once(
            android_logger::Config::default()
                .with_tag("BoxPilot")
                .with_max_level(log::LevelFilter::Info),
        );
        #[cfg(target_os = "ios")]
        let _ = oslog::OsLogger::new("io.github.billblueinnit.boxpilot")
            .level_filter(log::LevelFilter::Info)
            .init();
    });
}

#[uniffi::export]
impl BoxPilot {
    /// Opens the data folder and starts the engine's schedulers. A restore that
    /// was staged earlier is applied first.
    #[uniffi::constructor]
    pub fn open(
        options: OpenOptions,
        host: Arc<dyn PlatformHost>,
        listener: Arc<dyn EngineListener>,
    ) -> Result<Arc<Self>> {
        init_logging();
        let paths = Paths::at(options.data_dir.into());
        paths.ensure().map_err(EngineError::storage)?;
        let restored = backup::apply_staged(&paths).unwrap_or_else(|error| {
            // The staged file stays for another attempt; current data still opens.
            log::error!("restore: {error:#}");
            false
        });
        let first_run = !paths.settings_file().exists();
        let state = Arc::new(StateFile::open(&paths.root));
        if restored {
            // The backup was made while connected; that says nothing about now.
            state
                .update(|s| s.wants_connection = false)
                .map_err(EngineError::storage)?;
        }
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .enable_all()
            .thread_name("boxpilot")
            .build()
            .map_err(EngineError::failed)?;
        let host = Arc::new(Host {
            platform: options.platform,
            version: CoreVersion::parse(&options.core_version).unwrap_or(CoreVersion {
                major: 1,
                minor: 14,
                patch: 0,
            }),
            foreign: host,
            engine: OnceLock::new(),
            state,
            overlay: Arc::new(Overlay::default()),
            disconnecting: AtomicBool::new(false),
            held: AtomicBool::new(false),
            revision: AtomicU64::new(0),
        });
        let (engine, events) = Engine::with_host(
            runtime.handle().clone(),
            paths,
            Arc::new(HostHandle(host.clone())),
        )
        .map_err(EngineError::storage)?;
        let _ = host.engine.set(Arc::downgrade(&engine));
        if first_run {
            // Opening an app to look around must not change the network.
            engine.update_settings(|s| s.auto_start_core = false);
        }
        let shared = Arc::new(Shared {
            engine: engine.clone(),
            host,
            catalog: Catalog::default(),
            activity: Activity::default(),
            listener,
            session: Mutex::default(),
            visible: AtomicBool::new(false),
            hold: AtomicU64::new(0),
            updates: Updates::default(),
        });
        runtime.spawn(shared.clone().pump(events));
        runtime.spawn(shared.clone().guard());
        engine.startup();
        shared.refetch_missing_rule_sets();
        Ok(Arc::new(Self {
            shared,
            handle: runtime.handle().clone(),
            runtime: Mutex::new(Some(runtime)),
        }))
    }

    pub fn capabilities(&self) -> Capabilities {
        let android = self.shared.host.platform == Platform::Android;
        Capabilities {
            match_apps: android,
            background_engine: android,
            choose_stack: !android,
        }
    }

    /// The UI came on screen or left it.
    pub fn set_visible(&self, visible: bool) {
        self.shared.visible.store(visible, Ordering::Relaxed);
        if visible {
            self.shared.listener.on_changes(vec![
                Change::Status,
                Change::Settings,
                Change::Subscriptions,
                Change::Nodes,
                Change::Groups,
                Change::Metrics,
                Change::Routing,
                Change::Updates,
            ]);
            self.shared.look_for_update();
        }
    }

    // ----------------------------------------------------------- connection

    pub fn overview(&self) -> Overview {
        let engine = &self.shared.engine;
        let settings = engine.settings();
        let (status, applying) = self.shared.status();
        Overview {
            status,
            applying,
            mode: settings.mode.into(),
            exit: self.shared.host.current_exit(engine, &self.shared.catalog),
            strategy: settings.auto_strategy.into(),
            region_filter: settings.auto_region,
            profile: engine.active_rule_profile().map(Into::into),
            node_count: self.shared.catalog.entries(engine).len() as u32,
            subscription_count: engine.subscriptions().len() as u32,
            core_version: engine.core_version_display().unwrap_or_default(),
            recovery: engine
                .recovery_messages()
                .iter()
                .map(|m| redact(m))
                .collect(),
        }
    }

    /// Connects. The platform asks for VPN permission before calling this.
    pub fn connect(&self) -> Result<()> {
        if self.shared.catalog.entries(&self.shared.engine).is_empty() {
            return Err(EngineError::NoEligibleNode);
        }
        self.shared.lock_session().leaving = false;
        self.shared
            .host
            .disconnecting
            .store(false, Ordering::SeqCst);
        self.remember(|s| s.wants_connection = true)?;
        self.shared.engine.start();
        Ok(())
    }

    /// Reconnects after the system restarted the service, if that was the
    /// user's last intent. `always_on` is the system's own request.
    pub fn resume(&self, always_on: bool) -> bool {
        let wanted = always_on || self.shared.host.state.read(|s| s.wants_connection);
        wanted && self.connect().is_ok()
    }

    pub fn disconnect(&self) {
        let shared = self.shared.clone();
        let status = shared.engine.status();
        if let Err(error) = self.remember(|s| s.wants_connection = false) {
            log::warn!("{error}");
        }
        if matches!(status, CoreStatus::Stopped | CoreStatus::Failed(_))
            && !shared.host.held.load(Ordering::SeqCst)
        {
            return;
        }
        shared.lock_session().leaving = true;
        shared.host.disconnecting.store(true, Ordering::SeqCst);
        shared.engine.cancel_speed_test();
        shared.listener.on_changes(vec![Change::Status]);
        self.handle.spawn(async move {
            match status {
                // Ends the wait for readiness instead of sitting it out.
                CoreStatus::Starting => shared.engine.core_exited("stopped"),
                CoreStatus::Running => {
                    // Long-lived QUIC and HTTP/2 streams would delay the stop.
                    let api = shared.engine.api();
                    let _ = tokio::time::timeout(
                        Duration::from_millis(300),
                        api.close_all_connections(),
                    )
                    .await;
                }
                _ => {}
            }
            shared.engine.stop();
        });
    }

    /// Applies a change the platform made to the tunnel itself, such as which
    /// apps use it.
    pub fn reload(&self) {
        if self.shared.engine.status().is_running() {
            self.shared.engine.restart();
        }
    }

    /// The platform's VPN ended without the engine asking: permission revoked,
    /// another VPN app, or the service was killed.
    pub fn tunnel_lost(&self, reason: String) {
        self.shared.host.held.store(false, Ordering::SeqCst);
        if let Err(error) = self.remember(|s| s.wants_connection = false) {
            log::warn!("{error}");
        }
        self.shared.engine.core_exited(reason);
    }

    pub fn set_mode(&self, mode: ProxyMode) {
        self.shared.engine.set_mode(mode.into());
    }

    pub fn traffic(&self) -> Traffic {
        self.shared.activity.traffic()
    }

    // ---------------------------------------------------------------- nodes

    pub fn node_catalog(&self) -> NodeCatalog {
        self.shared
            .host
            .catalog(&self.shared.engine, &self.shared.catalog)
    }

    /// Measurements that changed since `revision`; pass 0 for all of them.
    pub fn node_metrics(&self, revision: u64) -> NodeMetrics {
        self.shared
            .catalog
            .metrics_since(&self.shared.engine, revision)
    }

    /// Keys of the matching nodes, in order.
    pub fn query_nodes(&self, query: NodeQuery) -> Vec<String> {
        self.shared
            .host
            .query(&self.shared.engine, &self.shared.catalog, &query)
    }

    pub fn node_facets(&self) -> NodeFacets {
        self.shared
            .host
            .facets(&self.shared.engine, &self.shared.catalog)
    }

    pub fn groups(&self) -> Vec<GroupInfo> {
        self.shared
            .host
            .groups(&self.shared.engine, &self.shared.catalog)
    }

    pub fn group_members(&self, tag: String) -> Vec<GroupMember> {
        self.shared
            .host
            .group_members(&self.shared.engine, &self.shared.catalog, &tag)
    }

    /// Chooses the node unmatched traffic uses; `None` is automatic selection.
    /// Works before connecting: the choice applies when the core starts.
    pub fn select_node(&self, key: Option<String>) -> Result<()> {
        let tag = match key {
            None => TAG_AUTO.to_owned(),
            Some(key) => {
                let routing = self.shared.engine.settings().routing;
                if routing.owner(&key).is_some() {
                    return Err(EngineError::NodeReserved);
                }
                self.entry(&key)?.tag
            }
        };
        self.select(TAG_PROXY, tag)
    }

    /// Chooses a member of one group by tag.
    pub fn select_in_group(&self, group: String, member: String) -> Result<()> {
        self.select(&group, member)
    }

    pub fn test_latency(&self, keys: Vec<String>) {
        self.shared.engine.test_delays(self.tags(&keys));
    }

    /// Latency of a complete HTTPS request through each node.
    pub fn test_real_latency(&self, keys: Vec<String>) {
        self.shared.engine.test_real_latency(self.tags(&keys));
    }

    pub fn test_speed(&self, keys: Vec<String>) {
        self.shared.engine.speed_test(self.tags(&keys));
    }

    pub fn cancel_speed_test(&self) {
        self.shared.engine.cancel_speed_test();
    }

    pub fn set_favorite(&self, keys: Vec<String>, favorite: bool) -> Result<()> {
        self.annotate(|s| {
            for key in keys {
                if favorite {
                    s.favorites.insert(key);
                } else {
                    s.favorites.remove(&key);
                }
            }
        })
    }

    pub fn set_label(&self, keys: Vec<String>, label: String, on: bool) -> Result<()> {
        let label = label.trim().to_owned();
        if label.is_empty() || label.chars().count() > 24 {
            return Err(EngineError::Invalid {
                kind: InvalidInput::Name,
            });
        }
        self.annotate(|s| {
            for key in keys {
                let labels = s.labels.entry(key).or_default();
                if on {
                    labels.insert(label.clone());
                } else {
                    labels.remove(&label);
                }
            }
        })?;
        self.reconcile()
    }

    /// Limits which automatic groups may pick these nodes. A dedicated node is
    /// set on the rule that owns it.
    pub fn set_node_scope(&self, keys: Vec<String>, scope: NodeScope) -> Result<()> {
        let scope = match scope {
            NodeScope::Shared => None,
            NodeScope::ManualOnly => Some(Scope::ManualOnly),
            NodeScope::Groups { keys } => Some(Scope::Groups(keys.into_iter().collect())),
            NodeScope::Dedicated { .. } => return Err(EngineError::NodeReserved),
        };
        self.shared
            .host
            .set_scope(&self.shared.engine, &self.shared.catalog, &keys, scope)?;
        self.shared
            .listener
            .on_changes(vec![Change::Nodes, Change::Routing]);
        Ok(())
    }

    /// Groups a node scope can name: key and display name.
    pub fn automatic_groups(&self) -> Vec<GroupRef> {
        scopes::automatic_groups(&self.shared.engine)
            .into_iter()
            .map(|(key, name)| GroupRef { key, name })
            .collect()
    }

    /// Keeps a node out of one group, or lets it back in.
    pub fn set_excluded(&self, group: String, member: String, excluded: bool) -> Result<()> {
        self.shared.host.set_excluded(
            &self.shared.engine,
            &self.shared.catalog,
            &group,
            &member,
            excluded,
        )
    }

    /// How a group picks its node; `None` leaves it to the user.
    pub fn set_group_strategy(
        &self,
        key: String,
        strategy: Option<Strategy>,
        region: String,
    ) -> Result<()> {
        let engine = &self.shared.engine;
        match key.split_once(':') {
            Some(("rule", id)) => {
                engine.set_rule_group_pick(id, strategy.map(Into::into), &region);
            }
            Some(("custom", id)) => {
                engine.set_custom_rule_group_pick(id, strategy.map(Into::into), &region);
            }
            None if key == "auto" => {
                let strategy = strategy.unwrap_or(Strategy::Quickest);
                engine.update_settings(|s| {
                    s.auto_strategy = strategy.into();
                    s.auto_region = region;
                });
            }
            _ => return Err(EngineError::NotFound),
        }
        Ok(())
    }

    pub fn share_nodes(&self, keys: Vec<String>) -> Result<ShareText> {
        subscriptions::share_nodes(&self.shared.engine, &self.shared.catalog, &keys)
    }

    pub fn remove_nodes(&self, keys: Vec<String>) -> Result<()> {
        subscriptions::remove_nodes(&self.shared.engine, &self.shared.catalog, &keys)
    }

    // -------------------------------------------------------- subscriptions

    pub fn subscriptions(&self) -> Vec<SubscriptionInfo> {
        subscriptions::list(&self.shared.engine)
    }

    pub fn subscription_draft(&self, id: String) -> Result<SubscriptionDraft> {
        subscriptions::draft(&self.shared.engine, &id)
    }

    pub fn save_subscription(
        &self,
        draft: SubscriptionDraft,
        content: Option<String>,
    ) -> Result<String> {
        subscriptions::save(&self.shared.engine, draft, content)
    }

    pub fn update_subscriptions(&self, ids: Vec<String>) {
        if ids.is_empty() {
            self.shared.engine.update_all();
        } else {
            self.shared.engine.update_subscriptions(&ids);
        }
    }

    pub fn set_subscription_enabled(&self, id: String, enabled: bool) {
        self.shared.engine.set_subscription_enabled(&id, enabled);
    }

    pub fn move_subscription(&self, id: String, delta: i32) {
        self.shared.engine.move_subscription(&id, delta as isize);
    }

    pub fn remove_subscriptions(&self, ids: Vec<String>) {
        self.shared.engine.remove_subscriptions(&ids);
    }

    /// Recognises pasted, scanned, shared or opened text without storing it.
    pub fn inspect_import(&self, text: String) -> ImportPreview {
        subscriptions::inspect(&text)
    }

    /// Adds single nodes to the local group.
    pub fn add_nodes(&self, text: String) -> Result<ImportResult> {
        subscriptions::add_nodes(&self.shared.engine, &text)
    }

    // -------------------------------------------------------------- routing

    pub fn routing(&self) -> RoutingOverview {
        self.shared
            .host
            .overview(&self.shared.engine, &self.shared.catalog)
    }

    pub fn service_names(&self) -> Vec<String> {
        routing::service_names()
    }

    /// Switches the base scheme. Rules, node bindings, groups and rule-sets the
    /// user added stay.
    pub fn apply_profile(&self, profile: Profile) -> Result<()> {
        Ok(self.shared.engine.try_apply_rule_profile(profile.into())?)
    }

    pub fn set_base_routing(
        &self,
        bypass_china: Option<bool>,
        block_ads: Option<bool>,
        default_direct: Option<bool>,
    ) {
        self.shared.engine.update_settings(|s| {
            s.bypass_cn = bypass_china.unwrap_or(s.bypass_cn);
            s.block_ads = block_ads.unwrap_or(s.block_ads);
            s.final_direct = default_direct.unwrap_or(s.final_direct);
        });
    }

    /// Saves a rule and returns its id. Kinds only the text rules support are
    /// stored there, and the id is empty.
    pub fn save_rule(&self, draft: RuleDraft) -> Result<String> {
        let id = self
            .shared
            .host
            .save_rule(&self.shared.engine, &self.shared.catalog, &draft)?;
        self.reconcile()?;
        self.shared
            .listener
            .on_changes(vec![Change::Routing, Change::Nodes]);
        Ok(id)
    }

    /// Saves a rule's candidates under a name, for other rules to use.
    pub fn share_pool(&self, rule_id: String, name: String) -> Result<()> {
        self.shared
            .host
            .share_pool(&self.shared.engine, &self.shared.catalog, &rule_id, &name)
    }

    pub fn remove_shared_pool(&self, key: String) -> Result<()> {
        self.shared
            .host
            .remove_shared_pool(&self.shared.engine, &key)
    }

    pub fn remove_rule(&self, id: String) -> Result<()> {
        self.shared.host.remove_rule(&self.shared.engine, &id)?;
        self.shared
            .listener
            .on_changes(vec![Change::Routing, Change::Nodes]);
        Ok(())
    }

    /// Puts the rules in this order; the first match wins.
    pub fn reorder_rules(&self, ids: Vec<String>) {
        self.shared.engine.update_settings(|s| {
            let place = |id: &str| ids.iter().position(|i| i == id).unwrap_or(usize::MAX);
            s.routing.rules.sort_by_key(|r| place(&r.id));
        });
    }

    /// Nodes a pool would hold right now, for the editor's count.
    pub fn preview_pool(&self, pool: CandidatePool, rule_id: String) -> Vec<String> {
        self.shared
            .host
            .preview_pool(&self.shared.engine, &self.shared.catalog, &pool, &rule_id)
    }

    pub fn group_pool(&self, key: String) -> CandidatePool {
        self.shared
            .host
            .pool(&self.shared.engine.settings().routing, &key)
    }

    pub fn set_group_pool(&self, key: String, pool: CandidatePool) -> Result<()> {
        self.shared
            .host
            .set_group_pool(&self.shared.engine, &self.shared.catalog, &key, &pool)
    }

    pub fn test_route(&self, query: String, app: Option<String>) -> Result<RouteReport> {
        self.shared.host.test_route(
            &self.shared.engine,
            &self.shared.catalog,
            &query,
            app.as_deref(),
        )
    }

    pub fn text_rules(&self) -> Vec<TextRule> {
        routing::text_rules(&self.shared.engine)
    }

    pub fn text_rules_source(&self) -> String {
        self.shared.engine.settings().custom_rules
    }

    pub fn set_text_rules_source(&self, text: String) -> Result<()> {
        Ok(self.shared.engine.set_custom_rules(text)?)
    }

    /// Adds or changes a rule. Adding one for the same type and value replaces it.
    pub fn save_text_rule(&self, draft: TextRuleDraft) -> Result<()> {
        routing::save_text_rule(&self.shared.engine, &draft)
    }

    pub fn text_rule_groups(&self) -> Vec<TextRuleGroup> {
        routing::text_rule_groups(&self.shared.engine)
    }

    pub fn save_text_rule_group(&self, group: TextRuleGroup) -> Result<String> {
        routing::save_text_rule_group(&self.shared.engine, &group)
    }

    pub fn move_text_rule_group(&self, id: String, delta: i32) {
        self.shared
            .engine
            .move_custom_rule_group(&id, delta as isize);
    }

    pub fn remove_text_rule_group(&self, id: String) -> Result<()> {
        routing::remove_text_rule_group(&self.shared.engine, &id)
    }

    pub fn remove_text_rule(&self, line: u32) -> Result<()> {
        Ok(self.shared.engine.remove_custom_rule(line as usize)?)
    }

    pub fn move_text_rule(&self, line: u32, delta: i32) -> Result<()> {
        Ok(self
            .shared
            .engine
            .move_custom_rule(line as usize, delta as isize)?)
    }

    pub fn rule_sets(&self) -> Vec<RuleSetInfo> {
        routing::rule_sets(&self.shared.engine)
    }

    pub fn save_rule_set(&self, draft: RuleSetDraft) -> Result<String> {
        routing::save_rule_set(&self.shared.engine, &draft)
    }

    pub fn set_rule_sets_enabled(&self, ids: Vec<String>, enabled: bool) {
        self.shared.engine.set_rule_providers_enabled(&ids, enabled);
    }

    pub fn move_rule_set(&self, id: String, delta: i32) {
        self.shared.engine.move_rule_provider(&id, delta as isize);
    }

    pub fn update_rule_sets(&self, ids: Vec<String>) {
        if ids.is_empty() {
            self.shared.engine.update_all_rule_providers();
        } else {
            self.shared.engine.update_rule_providers(&ids);
        }
    }

    pub fn remove_rule_sets(&self, ids: Vec<String>) {
        self.shared.engine.remove_rule_providers(&ids);
    }

    /// The text of an editable rule-set.
    pub fn rule_set_source(&self, id: String) -> Result<String> {
        let (path, _) = self
            .shared
            .engine
            .rule_provider_text_file(&id)
            .ok_or(EngineError::NotFound)?;
        std::fs::read_to_string(path).map_err(EngineError::storage)
    }

    /// Checks the text before it replaces the file.
    pub fn set_rule_set_source(&self, id: String, text: String) -> Result<()> {
        let engine = &self.shared.engine;
        let (path, local) = engine
            .rule_provider_text_file(&id)
            .ok_or(EngineError::NotFound)?;
        let provider = engine
            .rule_providers()
            .into_iter()
            .find(|p| p.id == id)
            .ok_or(EngineError::NotFound)?;
        let format = if local {
            provider.format
        } else {
            boxpilot_core::rules::RuleFormat::SingBoxSource
        };
        boxpilot_core::rules::convert_rules(&provider.source, format, text.as_bytes()).map_err(
            |_| EngineError::Invalid {
                kind: InvalidInput::Content,
            },
        )?;
        boxpilot_core::store::write_atomic(&path, text.as_bytes()).map_err(EngineError::storage)?;
        if local {
            engine.update_rule_provider(&id);
        }
        Ok(())
    }

    pub fn services(&self) -> Vec<ServiceInfo> {
        routing::services(&self.shared.engine)
    }

    pub fn set_service_added(&self, id: String, added: bool) {
        if added {
            self.shared.engine.add_service_preset(&id);
        } else {
            self.shared.engine.remove_service_preset(&id);
        }
    }

    /// `www.bbc.co.uk` → `bbc.co.uk`.
    pub fn base_domain(&self, host: String) -> Option<String> {
        boxpilot_core::rules::base_domain(&host)
    }

    // ------------------------------------------------------------- settings

    pub fn settings(&self) -> EngineSettings {
        let mut settings = settings::read(&self.shared.engine);
        if self.shared.host.platform == Platform::Ios {
            // The overlay lowers it for the tunnel; show what is really used.
            settings.tun_mtu = settings.tun_mtu.min(crate::overlay::IOS_MAX_MTU);
        }
        settings
    }

    pub fn update_settings(&self, patch: SettingsPatch) -> Result<()> {
        settings::update(&self.shared.engine, patch)
    }

    // ------------------------------------------------------------- activity

    pub fn logs(&self, level: LogLevel, search: String, limit: u32) -> Vec<LogEntry> {
        activity::logs(&self.shared.engine, level, &search, limit as usize)
    }

    pub fn clear_logs(&self) {
        self.shared.engine.clear_logs();
        self.shared.listener.on_changes(vec![Change::Logs]);
    }

    /// The generated configuration, for inspection. Contains credentials.
    pub fn preview_config(&self) -> String {
        serde_json::to_string_pretty(&self.shared.engine.preview_config()).unwrap_or_default()
    }

    // ----------------------------------------------------------------- data

    /// Every setting, subscription and rule in one file. Contains credentials.
    pub fn export_backup(&self) -> Result<Vec<u8>> {
        backup::export(&self.shared.engine.paths().root).map_err(EngineError::storage)
    }

    /// Checks a backup and stages it. It takes effect when the caller closes
    /// this object and opens a new one.
    pub fn stage_restore(&self, backup: Vec<u8>) -> Result<()> {
        backup::stage(&self.shared.engine.paths().root, &backup).map_err(|error| {
            log::warn!("restore: {error:#}");
            EngineError::Invalid {
                kind: InvalidInput::Backup,
            }
        })
    }

    /// Deletes the chosen data and stops the core. This object must be closed
    /// afterwards: nothing it writes is kept.
    pub fn reset(&self, scope: ResetScope) {
        self.shared.lock_session().leaving = true;
        self.shared.host.disconnecting.store(true, Ordering::SeqCst);
        let root = self.shared.engine.paths().root.clone();
        self.shared
            .engine
            .reset_blocking(boxpilot_core::engine::ResetScope {
                settings: scope.settings,
                subscriptions: scope.subscriptions,
                rule_sets: scope.rule_sets,
                caches: scope.caches,
            });
        let mut forget = Vec::new();
        if scope.settings {
            forget.push(root.join(crate::state::FILE));
        }
        if scope.rule_sets {
            forget.push(root.join("imported"));
        }
        for path in forget {
            let result = if path.is_dir() {
                std::fs::remove_dir_all(&path)
            } else {
                std::fs::remove_file(&path)
            };
            if let Err(error) = result
                && error.kind() != std::io::ErrorKind::NotFound
            {
                log::warn!("reset: {}: {error}", path.display());
            }
        }
    }

    // -------------------------------------------------------------- updates

    /// `language` is a tag such as `zh-Hans-CN`, for the list of changes.
    pub fn updates(&self, language: String) -> UpdateInfo {
        let shared = &self.shared;
        let download = shared.lock_download().state.clone();
        let checking = *shared.lock_checking();
        shared.host.state.read(|s| {
            let memory = &s.updates;
            let newer = memory.newer();
            UpdateInfo {
                current: updates::CURRENT.into(),
                automatic: !memory.off,
                checking,
                last_check: (memory.last_check > 0).then_some(memory.last_check),
                available: newer.map(|release| updates::describe(release, &language)),
                announce: newer.is_some_and(|release| release.version != memory.skipped),
                download,
            }
        })
    }

    pub fn set_automatic_updates(&self, on: bool) -> Result<()> {
        self.remember(|s| s.updates.off = !on)?;
        self.shared.listener.on_changes(vec![Change::Updates]);
        if on {
            self.shared.look_for_update();
        }
        Ok(())
    }

    /// Stops pointing out the version that is available now.
    pub fn skip_update(&self) -> Result<()> {
        self.remember(|s| {
            if let Some(version) = s.updates.newer().map(|r| r.version.clone()) {
                s.updates.skipped = version;
            }
        })?;
        self.shared.listener.on_changes(vec![Change::Updates]);
        Ok(())
    }

    /// Starts downloading the available version into `folder`, which belongs to
    /// this alone. [`UpdateInfo::download`] tells how it goes.
    pub fn download_update(&self, folder: String) -> Result<()> {
        let shared = self.shared.clone();
        if shared.newer().is_none() {
            return Err(EngineError::NotFound);
        }
        let mut download = shared.lock_download();
        if matches!(download.state, UpdateDownload::Running { .. }) {
            return Ok(());
        }
        download.state = UpdateDownload::Running {
            received: 0,
            total: 0,
        };
        let this = shared.clone();
        let task = self.handle.spawn(async move {
            // What is known may be a day old. If this fails, it has to do.
            if let Err(error) = this.check_for_update().await {
                log::warn!("before the download: {error:#}");
            }
            let Some(release) = this.newer() else {
                this.downloading(UpdateDownload::Idle);
                return;
            };
            let result = updates::download(
                &this.engine,
                updates::REPOSITORY,
                &release,
                std::path::Path::new(&folder),
                |received, total| this.downloading(UpdateDownload::Running { received, total }),
            )
            .await;
            this.downloading(match result {
                Ok(path) => UpdateDownload::Ready {
                    path: path.to_string_lossy().into_owned(),
                },
                Err(error) => {
                    log::warn!("update: {error:#}");
                    UpdateDownload::Failed {
                        damaged: error.is::<updates::Damaged>(),
                        detail: redact(&format!("{error:#}")),
                    }
                }
            });
        });
        download.task = Some(task.abort_handle());
        drop(download);
        shared.listener.on_changes(vec![Change::Updates]);
        Ok(())
    }

    pub fn cancel_update(&self) {
        {
            let mut download = self.shared.lock_download();
            if let Some(task) = download.task.take() {
                task.abort();
            }
            if matches!(download.state, UpdateDownload::Running { .. }) {
                download.state = UpdateDownload::Idle;
            }
        }
        self.shared.listener.on_changes(vec![Change::Updates]);
    }

    /// Stops the core and every task. Blocks briefly; call off the main thread.
    pub fn shutdown(&self) {
        let Some(runtime) = self
            .runtime
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .take()
        else {
            return;
        };
        self.shared.lock_session().leaving = true;
        self.shared.host.disconnecting.store(true, Ordering::SeqCst);
        self.shared.engine.shutdown_blocking();
        runtime.shutdown_timeout(Duration::from_secs(2));
    }
}

/// Network calls. Each runs on the engine's runtime; the caller only waits.
#[uniffi::export]
impl BoxPilot {
    pub async fn connections(&self) -> Result<ConnectionList> {
        let shared = self.shared.clone();
        self.run(async move {
            if !shared.engine.status().is_running() {
                return Ok(ConnectionList::default());
            }
            let snapshot = shared.engine.api().connections().await?;
            Ok(shared.activity.connections(snapshot))
        })
        .await
    }

    /// Closes one connection, or all of them.
    pub async fn close_connections(&self, id: Option<String>) -> Result<()> {
        let shared = self.shared.clone();
        self.run(async move {
            if !shared.engine.status().is_running() {
                return Err(EngineError::NotConnected);
            }
            let api = shared.engine.api();
            match id {
                Some(id) => api.close_connection(&id).await?,
                None => api.close_all_connections().await?,
            }
            Ok(())
        })
        .await
    }

    /// Imports the `ruleset=` lines of an ACL4SSR template, from an address or
    /// text. The rule-sets start switched off.
    pub async fn import_acl(&self, source: String) -> Result<u32> {
        let engine = self.shared.engine.clone();
        self.run(async move { Ok(engine.import_acl_ini(&source).await? as u32) })
            .await
    }

    /// Asks for the latest release now. The answer is in [`BoxPilot::updates`].
    pub async fn check_for_update(&self) -> Result<()> {
        let shared = self.shared.clone();
        self.run(async move { shared.check_for_update().await.map_err(EngineError::failed) })
            .await
    }

    pub async fn diagnose(&self) -> Result<Vec<DiagnosticResult>> {
        let engine = self.shared.engine.clone();
        self.run(async move { Ok(diagnose::run(engine).await) })
            .await
    }
}

impl BoxPilot {
    /// The engine itself, to prepare what the apps cannot create.
    #[cfg(test)]
    pub(crate) fn engine_for_tests(&self) -> &Arc<Engine> {
        &self.shared.engine
    }

    async fn run<T: Send + 'static>(
        &self,
        task: impl Future<Output = Result<T>> + Send + 'static,
    ) -> Result<T> {
        self.handle.spawn(task).await.map_err(EngineError::failed)?
    }

    fn entry(&self, key: &str) -> Result<crate::catalog::Entry> {
        self.shared
            .catalog
            .by_key(&self.shared.engine, key)
            .ok_or(EngineError::MissingNode)
    }

    fn tags(&self, keys: &[String]) -> Vec<String> {
        let wanted: std::collections::HashSet<&str> = keys.iter().map(String::as_str).collect();
        self.shared
            .catalog
            .entries(&self.shared.engine)
            .iter()
            .filter(|e| wanted.contains(e.key.as_str()))
            .map(|e| e.tag.clone())
            .collect()
    }

    fn select(&self, group: &str, tag: String) -> Result<()> {
        self.remember(|s| {
            s.selection.insert(group.to_owned(), tag.clone());
        })?;
        if self.shared.engine.status().is_running() {
            self.shared.engine.select_proxy(group, &tag);
        } else {
            self.shared
                .listener
                .on_changes(vec![Change::Status, Change::Groups]);
        }
        Ok(())
    }

    fn remember(&self, f: impl FnOnce(&mut crate::state::MobileState)) -> Result<()> {
        self.shared
            .host
            .state
            .update(f)
            .map(|_| ())
            .map_err(EngineError::storage)
    }

    fn annotate(&self, f: impl FnOnce(&mut crate::state::MobileState)) -> Result<()> {
        self.remember(f)?;
        self.shared.catalog.touch();
        self.shared.listener.on_changes(vec![Change::Nodes]);
        Ok(())
    }

    fn reconcile(&self) -> Result<()> {
        self.shared
            .host
            .reconcile(&self.shared.engine, &self.shared.catalog)
            .map_err(EngineError::storage)
    }
}

impl Shared {
    fn lock_session(&self) -> std::sync::MutexGuard<'_, Session> {
        self.session.lock().unwrap_or_else(|p| p.into_inner())
    }

    /// The tunnel as the user experiences it, and whether a change is being
    /// applied. A reload keeps the tunnel up, so it stays "connected".
    fn status(&self) -> (ConnectionStatus, bool) {
        let session = self.lock_session();
        let held = self.host.held.load(Ordering::SeqCst);
        let status = self.engine.status();
        let connected = session
            .since_ms
            .map(|since_ms| ConnectionStatus::Connected { since_ms });
        if session.leaving && !matches!(status, CoreStatus::Stopped) {
            return (ConnectionStatus::Disconnecting, false);
        }
        match status {
            CoreStatus::Running => (
                connected.unwrap_or(ConnectionStatus::Connected { since_ms: 0 }),
                false,
            ),
            CoreStatus::Stopped if !held => (ConnectionStatus::Disconnected, false),
            CoreStatus::Failed(error) if !held => (
                ConnectionStatus::Failed {
                    detail: redact(&error.to_string()),
                },
                false,
            ),
            CoreStatus::Starting if connected.is_none() => (ConnectionStatus::Connecting, false),
            _ => match connected {
                Some(connected) => (connected, true),
                None => (ConnectionStatus::Disconnecting, false),
            },
        }
    }

    fn lock_checking(&self) -> std::sync::MutexGuard<'_, bool> {
        self.updates
            .checking
            .lock()
            .unwrap_or_else(|p| p.into_inner())
    }

    fn lock_download(&self) -> std::sync::MutexGuard<'_, updates::Download> {
        self.updates
            .download
            .lock()
            .unwrap_or_else(|p| p.into_inner())
    }

    fn newer(&self) -> Option<updates::Release> {
        self.host.state.read(|s| s.updates.newer().cloned())
    }

    fn downloading(&self, state: UpdateDownload) {
        self.lock_download().state = state;
        self.listener.on_changes(vec![Change::Updates]);
    }

    /// The daily check, a few seconds later so that it is in nobody's way, and
    /// only while the app is on screen. A failure waits for the next occasion.
    fn look_for_update(self: &Arc<Self>) {
        let this = self.clone();
        self.engine.runtime().spawn(async move {
            tokio::time::sleep(Duration::from_secs(5)).await;
            let due = this.host.state.read(|s| s.updates.due(now_unix()));
            if due
                && this.visible.load(Ordering::Relaxed)
                && let Err(error) = this.check_for_update().await
            {
                log::warn!("looking for an update: {error:#}");
            }
        });
    }

    async fn check_for_update(&self) -> anyhow::Result<()> {
        if std::mem::replace(&mut *self.lock_checking(), true) {
            return Ok(());
        }
        self.listener.on_changes(vec![Change::Updates]);
        let result = match updates::latest(&self.engine, updates::REPOSITORY).await {
            Ok(release) => self
                .host
                .state
                .update(|s| {
                    s.updates.last_check = now_unix();
                    s.updates.latest = Some(release);
                })
                .map(drop),
            Err(error) => Err(error),
        };
        *self.lock_checking() = false;
        self.listener.on_changes(vec![Change::Updates]);
        result
    }

    /// Reads engine events until it closes, one batch at a time.
    async fn pump(self: Arc<Self>, mut events: UnboundedReceiver<Event>) {
        while let Some(first) = events.recv().await {
            let mut batch = Batch::default();
            self.take(first, &mut batch);
            if !batch.0.is_empty() {
                let window = tokio::time::sleep(BATCH);
                tokio::pin!(window);
                loop {
                    tokio::select! {
                        () = &mut window => break,
                        event = events.recv() => match event {
                            Some(event) => self.take(event, &mut batch),
                            None => break,
                        },
                    }
                }
            }
            if batch.0.contains(&Change::Status) {
                self.follow_status();
            }
            if batch.0.contains(&Change::Nodes) {
                self.catalog.invalidate();
            } else if batch.0.contains(&Change::Routing) {
                self.catalog.replan();
            }
            if batch
                .0
                .iter()
                .any(|c| matches!(c, Change::Nodes | Change::Routing | Change::Metrics))
                && let Err(error) = self.host.reconcile(&self.engine, &self.catalog)
            {
                log::warn!("scopes: {error:#}");
            }
            let visible = self.visible.load(Ordering::Relaxed);
            let changes: Vec<Change> = batch
                .0
                .into_iter()
                .filter(|c| visible || matches!(c, Change::Status | Change::Groups))
                .collect();
            if !changes.is_empty() {
                self.listener.on_changes(changes);
            }
        }
    }

    fn take(&self, event: Event, batch: &mut Batch) {
        batch.add(&event);
        match event {
            Event::Traffic(sample) => {
                // Counted while nobody looks, too: the total must be right.
                let traffic = self.activity.record(sample);
                if self.visible.load(Ordering::Relaxed) {
                    self.listener.on_traffic(traffic);
                }
            }
            Event::Notice(kind, msg) => {
                // The status already says it, and a user's own stop is no news.
                if msg.key == "notice.core_exited" && self.lock_session().leaving {
                    return;
                }
                if let Some(notice) = notice(kind, msg) {
                    self.listener.on_notice(notice);
                }
            }
            _ => {}
        }
    }

    fn follow_status(self: &Arc<Self>) {
        match self.engine.status() {
            CoreStatus::Running => {
                self.host.held.store(false, Ordering::SeqCst);
                let mut session = self.lock_session();
                session.leaving = false;
                if session.since_ms.is_none() {
                    session.since_ms = Some(now_unix() * 1000);
                    drop(session);
                    self.activity.reset();
                    self.engine.runtime().spawn(self.clone().recheck_failures());
                    // Where GitHub is blocked, this is the first chance.
                    self.look_for_update();
                }
                self.apply_selection();
            }
            CoreStatus::Failed(_) => {
                self.release();
                let mut session = self.lock_session();
                session.since_ms = None;
            }
            CoreStatus::Stopped => {
                if self.host.held.load(Ordering::SeqCst) {
                    // Between the stop and start of a reload. If no start
                    // follows, the tunnel must not stay up around a dead core.
                    let ticket = self.hold.fetch_add(1, Ordering::SeqCst) + 1;
                    let this = self.clone();
                    self.engine.runtime().spawn(async move {
                        tokio::time::sleep(Duration::from_secs(2)).await;
                        if this.hold.load(Ordering::SeqCst) == ticket
                            && matches!(this.engine.status(), CoreStatus::Stopped)
                        {
                            this.release();
                            this.follow_status();
                            this.listener.on_changes(vec![Change::Status]);
                        }
                    });
                } else {
                    let mut session = self.lock_session();
                    session.since_ms = None;
                    session.leaving = false;
                }
            }
            CoreStatus::Starting | CoreStatus::Stopping => {}
        }
    }

    /// The first tests run while the app, the tunnel and the core all start, and
    /// a slow phone can miss the deadline. Failures get one more try once
    /// things are calm, or "timeout" would stay on screen for minutes.
    async fn recheck_failures(self: Arc<Self>) {
        const LIMIT: usize = 64;
        tokio::time::sleep(Duration::from_secs(10)).await;
        let current = self.host.current_exit(&self.engine, &self.catalog).node_key;
        let mut failed: Vec<_> = self
            .catalog
            .entries(&self.engine)
            .iter()
            .filter(|e| self.engine.delay(&e.tag) == Some(None))
            .cloned()
            .collect();
        // In a long list of dead nodes only the one in use matters.
        failed.sort_by_key(|e| Some(&e.key) != current.as_ref());
        failed.truncate(LIMIT);
        if !failed.is_empty() && self.engine.status().is_running() {
            self.engine
                .test_delays(failed.into_iter().map(|e| e.tag).collect());
        }
    }

    /// Tells the platform to take down a tunnel it kept for a reload.
    fn release(&self) {
        if self.host.held.swap(false, Ordering::SeqCst) {
            let foreign = self.host.foreign.clone();
            self.engine.runtime().spawn(async move {
                if let Err(error) = foreign.stop_core(StopReason::Disconnect).await {
                    log::warn!("releasing the tunnel: {error}");
                }
            });
        }
    }

    /// Puts back the choices made while the core was down.
    fn apply_selection(self: &Arc<Self>) {
        let chosen = self.host.state.read(|s| s.selection.clone());
        for group in self.engine.groups() {
            if let Some(tag) = chosen.get(&group.name)
                && group.now != *tag
                && group.selectable()
                && group.members.iter().any(|m| m.name == *tag)
            {
                self.engine.select_proxy(&group.name, tag);
            }
        }
    }

    /// Watches the exits of rules with a failure policy and switches them.
    async fn guard(self: Arc<Self>) {
        let mut strikes: std::collections::HashMap<String, u32> = Default::default();
        loop {
            tokio::time::sleep(GUARD_INTERVAL).await;
            if !self.engine.status().is_running() {
                strikes.clear();
                continue;
            }
            let api = self.engine.api();
            let url = self.engine.settings().urltest_url;
            for guard in self.host.overlay.guards() {
                let alive = api.delay(&guard.primary, &url, 5000).await.is_ok();
                let failed = self.host.overlay.is_failed_over(&guard.rule_id);
                let count = strikes.entry(guard.rule_id.clone()).or_default();
                if alive != failed {
                    *count = 0;
                    continue;
                }
                *count += 1;
                if *count < GUARD_THRESHOLD {
                    continue;
                }
                *count = 0;
                let target = if alive {
                    &guard.primary
                } else {
                    &guard.fallback
                };
                if api.select(&guard.tag, target).await.is_ok()
                    && self.host.overlay.set_failed_over(&guard.rule_id, !alive)
                {
                    self.engine.log_app(
                        boxpilot_core::process::LogLevel::Warn,
                        format!(
                            "rule {}: exit {}",
                            guard.rule_id,
                            if alive {
                                "is back"
                            } else {
                                "failed, using the fallback"
                            }
                        ),
                    );
                    self.listener.on_changes(vec![Change::Routing]);
                }
            }
        }
    }

    /// Rule files live in a cache folder; after a restore or a cache reset
    /// the index still lists them.
    fn refetch_missing_rule_sets(&self) {
        let folder = self.engine.paths().rules_dir();
        let missing: Vec<String> = self
            .engine
            .rule_providers()
            .into_iter()
            .filter(|p| {
                p.enabled
                    && boxpilot_core::config::provider_file(&folder, p)
                        .is_some_and(|file| !file.is_file())
            })
            .map(|p| p.id)
            .collect();
        if !missing.is_empty() {
            self.engine.update_rule_providers(&missing);
        }
    }
}
