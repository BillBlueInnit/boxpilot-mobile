//! Records and enums shared with Kotlin and Swift. Names describe what the
//! apps show; the mapping to the core's types lives beside each feature.

use boxpilot_core::model as core;
use boxpilot_core::rules;

macro_rules! mirror {
    ($(#[$doc:meta])* $name:ident <=> $core:path { $($variant:ident),+ $(,)? }) => {
        $(#[$doc])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
        pub enum $name { $($variant),+ }
        impl From<$core> for $name {
            fn from(value: $core) -> Self {
                match value { $(<$core>::$variant => Self::$variant),+ }
            }
        }
        impl From<$name> for $core {
            fn from(value: $name) -> Self {
                match value { $($name::$variant => <$core>::$variant),+ }
            }
        }
    };
}

mirror!(ProxyMode <=> core::ProxyMode { Rule, Global, Direct });
mirror!(
    /// How an automatic group picks its node.
    Strategy <=> core::AutoStrategy { Quickest, Steady, Ordered, Bandwidth }
);
mirror!(UpdateRoute <=> core::UpdateVia { Auto, Direct, Proxy });
mirror!(TunStack <=> core::TunStack { System, Gvisor, Mixed });
mirror!(
    /// The base routing schemes shared with the desktop app.
    Profile <=> rules::RuleProfile { Daily, MinimalBypassCn, StreamingGaming, DirectFirst }
);
mirror!(ServiceCategory <=> rules::ServiceCategory {
    AiDev, Streaming, SocialGaming, DomesticPlatforms, General
});
mirror!(RuleFormat <=> rules::RuleFormat {
    Auto, SingBoxBinary, SingBoxSource, Clash, ClashDomain, ClashIpCidr
});
mirror!(TextRuleKind <=> rules::CustomRuleKind {
    DomainSuffix, Domain, DomainKeyword, ProcessName, IpCidr, DstPort, GeoSite, GeoIp,
    RuleSet, DomainRegex, ProcessPath, SrcIpCidr, Network
});

// ---------------------------------------------------------------- connection

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum ConnectionStatus {
    Disconnected,
    Connecting,
    /// Unix milliseconds of the moment the tunnel came up.
    Connected {
        since_ms: i64,
    },
    Disconnecting,
    Failed {
        detail: String,
    },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Latency {
    Unknown,
    Testing,
    Unreachable,
    Measured { ms: u32 },
}

/// How a node's region is known, weakest first.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RegionOrigin {
    Name,
    ServerAddress,
    MeasuredExit,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Region {
    /// ISO 3166-1 alpha-2.
    pub code: String,
    pub origin: RegionOrigin,
    pub ip: Option<String>,
}

/// What traffic without a rule of its own goes through.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct CurrentExit {
    pub automatic: bool,
    /// The leaf node, when known.
    pub node_key: Option<String>,
    pub name: Option<String>,
    pub protocol: Option<String>,
    pub region: Option<Region>,
    pub latency: Latency,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Overview {
    pub status: ConnectionStatus,
    /// A configuration change is being applied to the running tunnel.
    pub applying: bool,
    pub mode: ProxyMode,
    pub exit: CurrentExit,
    pub strategy: Strategy,
    pub region_filter: String,
    pub profile: Option<Profile>,
    pub node_count: u32,
    pub subscription_count: u32,
    pub core_version: String,
    /// Read-only storage or unreadable files the user must know about.
    pub recovery: Vec<String>,
}

/// Bytes of the current connection: in the last second, and since it started.
#[derive(Debug, Clone, Copy, PartialEq, Default, uniffi::Record)]
pub struct Traffic {
    #[uniffi(default = 0)]
    pub up: u64,
    #[uniffi(default = 0)]
    pub down: u64,
    #[uniffi(default = 0)]
    pub up_total: u64,
    #[uniffi(default = 0)]
    pub down_total: u64,
}

// ------------------------------------------------------------------- updates

/// A newer release of the app.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AppUpdate {
    pub version: String,
    /// What is new in the user's language, one entry each. May be empty.
    pub changes: Vec<String>,
    /// The release's page.
    pub page: String,
    /// Whether [`BoxPilot::download_update`] has a file for this phone.
    pub downloadable: bool,
}

#[derive(Debug, Clone, PartialEq, Default, uniffi::Enum)]
pub enum UpdateDownload {
    #[default]
    Idle,
    /// `total` is 0 while unknown.
    Running { received: u64, total: u64 },
    /// Complete, and its checksum is right.
    Ready { path: String },
    Failed {
        /// Everything arrived, but it is not the file that was published.
        damaged: bool,
        detail: String,
    },
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct UpdateInfo {
    pub current: String,
    /// Looks once a day while the app is open.
    pub automatic: bool,
    pub checking: bool,
    /// Unix seconds; `None` before the first check that got an answer.
    pub last_check: Option<i64>,
    pub available: Option<AppUpdate>,
    /// Whether to point it out: the user has not waved this version away.
    pub announce: bool,
    pub download: UpdateDownload,
}

// --------------------------------------------------------------------- nodes

/// Which rules and groups may use a node.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum NodeScope {
    Shared,
    ManualOnly,
    /// Group keys, see [`GroupInfo::key`].
    Groups {
        keys: Vec<String>,
    },
    /// Reserved by a rule; set on the rule, not here.
    Dedicated {
        rule_id: String,
        rule: String,
    },
}

/// The slow-changing half of a node. Measurements come from [`NodeMetrics`].
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct NodeInfo {
    /// Identity derived from the endpoint, so it survives a rename.
    pub key: String,
    /// The name the running core knows it by.
    pub tag: String,
    pub name: String,
    pub protocol: String,
    pub server: String,
    pub port: u16,
    pub source_id: String,
    pub source: String,
    pub local: bool,
    pub region: Option<Region>,
    pub favorite: bool,
    pub labels: Vec<String>,
    pub scope: NodeScope,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct NodeCatalog {
    pub revision: u64,
    pub nodes: Vec<NodeInfo>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct NodeMetric {
    pub key: String,
    pub latency: Latency,
    pub real_latency: Latency,
    /// Bytes per second.
    pub speed: Option<u64>,
    pub speed_testing: bool,
}

/// Only what changed since the revision the caller passed.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct NodeMetrics {
    pub revision: u64,
    pub full: bool,
    pub changed: Vec<NodeMetric>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum NodeSort {
    Source,
    Name,
    Latency,
    Speed,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct NodeQuery {
    #[uniffi(default = "")]
    pub text: String,
    #[uniffi(default = [])]
    pub regions: Vec<String>,
    #[uniffi(default = [])]
    pub sources: Vec<String>,
    #[uniffi(default = [])]
    pub protocols: Vec<String>,
    #[uniffi(default = [])]
    pub labels: Vec<String>,
    #[uniffi(default = false)]
    pub favorites: bool,
    /// Leaves out nodes whose last test failed.
    #[uniffi(default = false)]
    pub reachable: bool,
    #[uniffi(default = None)]
    pub max_latency_ms: Option<u32>,
    /// Bytes per second.
    #[uniffi(default = None)]
    pub min_speed: Option<u64>,
    pub sort: NodeSort,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Facet {
    pub value: String,
    pub count: u32,
}

/// What the filters can offer for the current nodes, most common first.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct NodeFacets {
    pub regions: Vec<Facet>,
    pub sources: Vec<Facet>,
    pub protocols: Vec<Facet>,
    pub labels: Vec<Facet>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum GroupKind {
    /// Where unmatched and proxied traffic goes.
    Main,
    Auto,
    Subscription,
    LocalNodes,
    Rule,
    RuleSet,
    TextRules,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GroupInfo {
    pub tag: String,
    /// Stable id for scopes and pools; empty where neither applies.
    pub key: String,
    pub kind: GroupKind,
    pub name: String,
    /// The chosen member. Empty while the engine has not picked one yet.
    pub now: String,
    /// The node behind it, through nested groups; `None` until it is known.
    pub now_key: Option<String>,
    pub selectable: bool,
    /// Set when the engine picks for this group.
    pub strategy: Option<Strategy>,
    pub region: String,
    pub member_count: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct GroupRef {
    pub key: String,
    /// Empty for the main automatic group.
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct GroupMember {
    pub tag: String,
    /// `None` for a nested group or the direct exit.
    pub node_key: Option<String>,
    /// Kept out of this group's automatic selection.
    pub excluded: bool,
    /// Kept out by the node's usage scope, so only that can let it back in.
    pub out_of_scope: bool,
}

// ------------------------------------------------------------- subscriptions

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Quota {
    pub used: u64,
    pub total: u64,
    /// Unix seconds; `None` when the provider reports no expiry.
    pub expires: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SubscriptionInfo {
    pub id: String,
    pub name: String,
    /// The provider's host. The full address carries credentials and is only
    /// returned by `subscription_draft`.
    pub host: String,
    pub remote: bool,
    pub local_nodes: bool,
    pub enabled: bool,
    pub auto_update: bool,
    pub node_count: u32,
    pub updating: bool,
    pub last_update: Option<i64>,
    pub last_error: Option<String>,
    pub quota: Option<Quota>,
    pub web_page: Option<String>,
    pub read_only: bool,
}

/// The editable half of a subscription.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SubscriptionDraft {
    /// Empty for a new one.
    #[uniffi(default = "")]
    pub id: String,
    #[uniffi(default = "")]
    pub name: String,
    #[uniffi(default = "")]
    pub url: String,
    #[uniffi(default = true)]
    pub auto_update: bool,
    #[uniffi(default = 720)]
    pub interval_min: u32,
    #[uniffi(default = true)]
    pub update_on_start: bool,
    pub route: UpdateRoute,
    #[uniffi(default = "")]
    pub user_agent: String,
    #[uniffi(default = "")]
    pub include: String,
    #[uniffi(default = "")]
    pub exclude: String,
}

/// What pasted, scanned or shared text turned out to be.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum ImportPreview {
    /// A provider address to subscribe to.
    Subscription {
        url: String,
        name: String,
    },
    /// Nodes readable right away.
    Nodes {
        count: u32,
        skipped: u32,
        names: Vec<String>,
    },
    Unrecognized,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ImportResult {
    pub added: u32,
    pub skipped: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ShareText {
    pub text: String,
    /// Entries without a share-link form.
    pub skipped: u32,
}

// ------------------------------------------------------------------- routing

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum MatchKind {
    Service,
    DomainSuffix,
    Domain,
    DomainKeyword,
    Address,
    Port,
    /// An installed app. Only offered where the platform reports it.
    App,
    // The kinds below exist in the core's text rules only: one condition per rule.
    DomainRegex,
    GeoSite,
    GeoIp,
    SourceAddress,
    Network,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MatchCondition {
    pub kind: MatchKind,
    pub value: String,
}

/// Which nodes an automatic exit may pick from. Empty lists do not restrict.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct CandidatePool {
    /// Explicit members (node keys). When set, the filters are ignored.
    #[uniffi(default = None)]
    pub members: Option<Vec<String>>,
    #[uniffi(default = [])]
    pub regions: Vec<String>,
    /// Subscription names.
    #[uniffi(default = [])]
    pub sources: Vec<String>,
    #[uniffi(default = [])]
    pub protocols: Vec<String>,
    #[uniffi(default = [])]
    pub labels: Vec<String>,
    #[uniffi(default = "")]
    pub keyword: String,
}

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum ExitPolicy {
    /// Whatever node the user currently uses.
    Proxy,
    /// One node. `dedicated` keeps every other rule and group away from it.
    Node {
        key: String,
        dedicated: bool,
    },
    Automatic {
        strategy: Strategy,
        pool: CandidatePool,
    },
    /// Picks from a saved pool other rules may share.
    SharedPool {
        strategy: Strategy,
        pool_key: String,
    },
    /// The node group of a text rule group, by the group's id.
    Group {
        id: String,
    },
    Direct,
    Block,
}

/// Where matching traffic goes while the rule's own exit is unavailable.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FailurePolicy {
    Block,
    DefaultExit,
    Direct,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RuleDraft {
    /// Empty for a new rule.
    #[uniffi(default = "")]
    pub id: String,
    #[uniffi(default = true)]
    pub enabled: bool,
    pub conditions: Vec<MatchCondition>,
    #[uniffi(default = true)]
    pub match_all: bool,
    pub exit: ExitPolicy,
    pub on_failure: FailurePolicy,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RuleHealth {
    Ready,
    MissingNode,
    NoCandidates,
    /// The failure policy is in effect right now.
    FailedOver,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RuleInfo {
    pub draft: RuleDraft,
    /// The node the exit names, or the one an automatic exit uses now.
    pub node: Option<String>,
    pub candidates: u32,
    pub health: RuleHealth,
}

/// Candidates saved under a name. Each rule keeps its own strategy.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SharedPoolInfo {
    pub key: String,
    pub name: String,
    pub pool: CandidatePool,
    pub candidates: u32,
    /// Rules using it; it can only be removed at zero.
    pub used_by: u32,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RoutingOverview {
    pub mode: ProxyMode,
    /// `None` once the base scheme was adjusted by hand.
    pub profile: Option<Profile>,
    pub bypass_china: bool,
    pub block_ads: bool,
    /// Unmatched traffic goes direct instead of through the current node.
    pub default_direct: bool,
    pub rules: Vec<RuleInfo>,
    pub pools: Vec<SharedPoolInfo>,
    pub text_rule_count: u32,
    pub rule_set_count: u32,
    pub rule_sets_enabled: u32,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TextRule {
    pub line: u32,
    pub kind: Option<TextRuleKind>,
    pub value: String,
    pub target: String,
    pub enabled: bool,
    pub raw: String,
    pub error: Option<String>,
    /// Id of its group.
    pub group: Option<String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TextRuleDraft {
    /// `None` adds a rule.
    #[uniffi(default = None)]
    pub line: Option<u32>,
    pub kind: TextRuleKind,
    pub value: String,
    /// `proxy`, `direct`, `reject`, or a group or node name. A group decides
    /// this for its rules.
    pub target: String,
    #[uniffi(default = true)]
    pub enabled: bool,
    #[uniffi(default = None)]
    pub group: Option<String>,
}

/// Text rules under one name with one exit.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TextRuleGroup {
    /// Empty adds a group.
    #[uniffi(default = "")]
    pub id: String,
    pub name: String,
    pub target: String,
    #[uniffi(default = true)]
    pub enabled: bool,
    #[uniffi(default = false)]
    pub own_group: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RuleSetInfo {
    pub id: String,
    pub name: String,
    pub source: String,
    pub remote: bool,
    pub format: RuleFormat,
    pub target: String,
    pub enabled: bool,
    pub interval_hours: u32,
    /// `None` for a binary file, whose rules cannot be counted, and before the
    /// first download.
    pub rule_count: Option<u32>,
    pub updating: bool,
    pub last_update: Option<i64>,
    pub last_error: Option<String>,
    pub own_group: bool,
    pub strategy: Option<Strategy>,
    pub region: String,
    /// Built-in service id, when it came from the library.
    pub preset: Option<String>,
    pub editable: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RuleSetDraft {
    #[uniffi(default = "")]
    pub id: String,
    pub name: String,
    pub source: String,
    pub format: RuleFormat,
    /// `proxy`, `direct`, `reject`, or a group or node name.
    pub target: String,
    #[uniffi(default = 24)]
    pub interval_hours: u32,
    #[uniffi(default = false)]
    pub own_group: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ServiceInfo {
    pub id: String,
    pub name: String,
    pub category: ServiceCategory,
    pub default_target: String,
    pub added: bool,
}

// ---------------------------------------------------------------- route test

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum RouteLayer {
    PrivateNetwork,
    Mode,
    Rule { id: String },
    TextRule { line: u32 },
    TextGroup { name: String },
    RuleSet { id: String, name: String },
    BlockAds,
    BypassChina,
    System { name: String },
    DefaultExit,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RouteStep {
    pub layer: RouteLayer,
    /// The condition that matched, e.g. `DOMAIN-SUFFIX,openai.com`.
    pub condition: String,
    /// `proxy`, `direct`, `reject`, or a group or node name.
    pub target: String,
    /// Decided from sample domains because the rule-set is binary.
    pub approximate: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum CandidateVerdict {
    Selected,
    Eligible,
    /// Reserved by another rule.
    Reserved {
        rule: String,
    },
    /// Outside the pool's members or filters.
    OutsidePool,
    /// Its usage scope or an exclusion keeps it out of this group.
    Excluded,
    Unreachable,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct CandidateReport {
    pub node_key: String,
    pub name: String,
    pub verdict: CandidateVerdict,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RouteReport {
    pub query: String,
    pub matched: RouteStep,
    /// Lower-priority matches the first one hides, in order.
    pub overridden: Vec<RouteStep>,
    pub group: Option<String>,
    pub node: Option<String>,
    pub candidates: Vec<CandidateReport>,
    pub on_failure: FailurePolicy,
    pub failed_over: bool,
}

// ------------------------------------------------------------------ activity

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ConnectionInfo {
    pub id: String,
    pub target: String,
    pub host: String,
    pub address: String,
    pub network: String,
    pub app: String,
    /// Outermost group first, the node last.
    pub chain: Vec<String>,
    pub rule: String,
    pub up: u64,
    pub down: u64,
    pub up_speed: u64,
    pub down_speed: u64,
    /// Unix milliseconds.
    pub started_ms: i64,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct ConnectionList {
    pub items: Vec<ConnectionInfo>,
    pub up_total: u64,
    pub down_total: u64,
    pub memory: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, uniffi::Enum)]
pub enum LogLevel {
    Debug,
    Info,
    Warning,
    Error,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct LogEntry {
    /// Local wall clock, `HH:MM:SS`.
    pub time: String,
    pub level: LogLevel,
    pub message: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DiagnosticStep {
    Network,
    Dns,
    Core,
    Proxy,
    Exit,
}

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum DiagnosticOutcome {
    Passed {
        detail: String,
        ms: u32,
    },
    Failed {
        detail: String,
    },
    /// Not applicable while disconnected.
    Skipped,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DiagnosticResult {
    pub step: DiagnosticStep,
    pub outcome: DiagnosticOutcome,
}

// ------------------------------------------------------------------ settings

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct EngineSettings {
    pub connect_on_launch: bool,
    pub allow_lan: bool,
    pub mixed_port: u16,
    pub proxy_udp: bool,
    pub block_quic: bool,
    pub dns_remote: String,
    pub dns_direct: String,
    pub fake_ip: bool,
    pub ipv6: bool,
    pub tun_stack: TunStack,
    pub tun_mtu: u32,
    pub test_url: String,
    pub test_interval_min: u32,
    pub auto_test_nodes: bool,
    pub strategy: Strategy,
    pub region: String,
    pub record_logs: bool,
    pub log_level: LogLevel,
    pub github_mirror: String,
    pub rule_sets_via_proxy: bool,
    pub geosite_url: String,
    pub geoip_url: String,
    pub subscription_user_agent: String,
    pub subscription_interval_min: u32,
    pub subscription_timeout_secs: u32,
}

/// Only the fields that are set change, so two screens never undo each other.
#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct SettingsPatch {
    #[uniffi(default = None)]
    pub connect_on_launch: Option<bool>,
    #[uniffi(default = None)]
    pub allow_lan: Option<bool>,
    #[uniffi(default = None)]
    pub mixed_port: Option<u16>,
    #[uniffi(default = None)]
    pub proxy_udp: Option<bool>,
    #[uniffi(default = None)]
    pub block_quic: Option<bool>,
    #[uniffi(default = None)]
    pub dns_remote: Option<String>,
    #[uniffi(default = None)]
    pub dns_direct: Option<String>,
    #[uniffi(default = None)]
    pub fake_ip: Option<bool>,
    #[uniffi(default = None)]
    pub ipv6: Option<bool>,
    #[uniffi(default = None)]
    pub tun_stack: Option<TunStack>,
    #[uniffi(default = None)]
    pub tun_mtu: Option<u32>,
    #[uniffi(default = None)]
    pub test_url: Option<String>,
    #[uniffi(default = None)]
    pub test_interval_min: Option<u32>,
    #[uniffi(default = None)]
    pub auto_test_nodes: Option<bool>,
    #[uniffi(default = None)]
    pub strategy: Option<Strategy>,
    #[uniffi(default = None)]
    pub region: Option<String>,
    #[uniffi(default = None)]
    pub record_logs: Option<bool>,
    #[uniffi(default = None)]
    pub log_level: Option<LogLevel>,
    #[uniffi(default = None)]
    pub github_mirror: Option<String>,
    #[uniffi(default = None)]
    pub rule_sets_via_proxy: Option<bool>,
    #[uniffi(default = None)]
    pub geosite_url: Option<String>,
    #[uniffi(default = None)]
    pub geoip_url: Option<String>,
    #[uniffi(default = None)]
    pub subscription_user_agent: Option<String>,
    #[uniffi(default = None)]
    pub subscription_interval_min: Option<u32>,
    #[uniffi(default = None)]
    pub subscription_timeout_secs: Option<u32>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct ResetScope {
    pub settings: bool,
    pub subscriptions: bool,
    pub rule_sets: bool,
    pub caches: bool,
}

/// What the current platform can do; anything else is not shown.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct Capabilities {
    /// Rules may match an installed app.
    pub match_apps: bool,
    /// Automatic selection and failure policies keep working while the UI is closed.
    pub background_engine: bool,
    /// The tunnel's network stack is a choice; elsewhere only one works.
    pub choose_stack: bool,
}
