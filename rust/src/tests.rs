//! The bindings against a real engine and a fake VPN service. The core itself
//! is covered by its own tests; these check what this crate adds or explains.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::Value;

use crate::*;

const NODES: &str = "\
ss://YWVzLTEyOC1nY206cGFzcw@192.0.2.1:8388#US%20West
ss://YWVzLTEyOC1nY206cGFzcw@192.0.2.2:8388#US%20East
ss://YWVzLTEyOC1nY206cGFzcw@192.0.2.3:8388#JP%20Tokyo
ss://YWVzLTEyOC1nY206cGFzcw@192.0.2.4:8388#JP%20Tokyo
trojan://secret@192.0.2.5:443#HK%201";

#[derive(Default)]
struct FakeVpn {
    configs: Mutex<Vec<Value>>,
    stops: Mutex<Vec<StopReason>>,
    permitted: AtomicBool,
}

#[async_trait::async_trait]
impl PlatformHost for FakeVpn {
    async fn start_core(&self, config: String, _: u64) -> std::result::Result<(), HostError> {
        self.configs
            .lock()
            .unwrap()
            .push(serde_json::from_str(&config).unwrap());
        Err(HostError::Failed {
            detail: "no tunnel in tests".into(),
        })
    }
    async fn stop_core(&self, reason: StopReason) -> std::result::Result<(), HostError> {
        self.stops.lock().unwrap().push(reason);
        Ok(())
    }
    fn vpn_permitted(&self) -> bool {
        self.permitted.load(Ordering::SeqCst)
    }
}

#[derive(Default)]
struct Recorder {
    changes: Mutex<Vec<Change>>,
    notices: Mutex<Vec<Notice>>,
}

impl EngineListener for Recorder {
    fn on_changes(&self, changes: Vec<Change>) {
        self.changes.lock().unwrap().extend(changes);
    }
    fn on_traffic(&self, _: Traffic) {}
    fn on_notice(&self, notice: Notice) {
        self.notices.lock().unwrap().push(notice);
    }
}

struct Fixture {
    app: Arc<BoxPilot>,
    vpn: Arc<FakeVpn>,
    listener: Arc<Recorder>,
    root: tempfile::TempDir,
}

fn open_at(root: &std::path::Path) -> (Arc<BoxPilot>, Arc<FakeVpn>, Arc<Recorder>) {
    open_on(Platform::Android, root)
}

fn open_on(
    platform: Platform,
    root: &std::path::Path,
) -> (Arc<BoxPilot>, Arc<FakeVpn>, Arc<Recorder>) {
    let vpn = Arc::new(FakeVpn::default());
    let listener = Arc::new(Recorder::default());
    let app = BoxPilot::open(
        OpenOptions {
            data_dir: root.to_string_lossy().into_owned(),
            core_version: "1.14.4".into(),
            platform,
        },
        vpn.clone(),
        listener.clone(),
    )
    .unwrap();
    (app, vpn, listener)
}

fn setup() -> Fixture {
    let root = tempfile::tempdir().unwrap();
    let (app, vpn, listener) = open_at(root.path());
    // No downloads in tests: the base scheme without remote rule-sets.
    app.set_base_routing(Some(false), Some(false), Some(false));
    app.add_nodes(NODES.into()).unwrap();
    let fixture = Fixture {
        app,
        vpn,
        listener,
        root,
    };
    fixture.until(|f| f.nodes().len() == 5);
    fixture
}

impl Fixture {
    fn until(&self, done: impl Fn(&Self) -> bool) {
        let deadline = Instant::now() + Duration::from_secs(5);
        while !done(self) {
            assert!(Instant::now() < deadline, "timed out");
            std::thread::sleep(Duration::from_millis(20));
        }
    }
    fn nodes(&self) -> Vec<NodeInfo> {
        self.app.node_catalog().nodes
    }
    fn key(&self, name: &str) -> String {
        self.nodes()
            .into_iter()
            .find(|n| n.name == name)
            .unwrap_or_else(|| panic!("no node {name}"))
            .key
    }
    fn config(&self) -> Value {
        serde_json::from_str(&self.app.preview_config()).unwrap()
    }
    /// The configuration the VPN service received for the latest start.
    fn started_config(&self) -> Value {
        let before = self.vpn.configs.lock().unwrap().len();
        self.app.connect().unwrap();
        self.until(|f| f.vpn.configs.lock().unwrap().len() > before);
        self.vpn.configs.lock().unwrap().last().unwrap().clone()
    }
    fn members(&self, tag: &str) -> Vec<String> {
        let config = self.config();
        config["outbounds"]
            .as_array()
            .unwrap()
            .iter()
            .find(|o| o["tag"] == tag)
            .and_then(|o| o["outbounds"].as_array())
            .into_iter()
            .flatten()
            .map(|v| v.as_str().unwrap().to_owned())
            .collect()
    }
}

impl Drop for Fixture {
    fn drop(&mut self) {
        self.app.shutdown();
    }
}

fn when(kind: MatchKind, value: &str) -> MatchCondition {
    MatchCondition {
        kind,
        value: value.into(),
    }
}

fn draft(conditions: Vec<MatchCondition>, exit: ExitPolicy) -> RuleDraft {
    RuleDraft {
        id: String::new(),
        enabled: true,
        conditions,
        match_all: true,
        exit,
        on_failure: FailurePolicy::Block,
    }
}

fn automatic(pool: CandidatePool) -> ExitPolicy {
    ExitPolicy::Automatic {
        strategy: Strategy::Quickest,
        pool,
    }
}

#[test]
fn nodes_with_the_same_name_keep_their_own_tags() {
    let f = setup();
    let tokyo: Vec<_> = f
        .nodes()
        .into_iter()
        .filter(|n| n.name == "JP Tokyo")
        .collect();
    assert_eq!(tokyo.len(), 2);
    assert_ne!(tokyo[0].tag, tokyo[1].tag);
    let config = f.config();
    for node in tokyo {
        let outbound = config["outbounds"]
            .as_array()
            .unwrap()
            .iter()
            .find(|o| o["tag"] == node.tag.as_str())
            .unwrap();
        assert_eq!(outbound["server"], node.server.as_str());
    }
}

#[test]
fn a_first_launch_never_connects_by_itself() {
    let f = setup();
    assert!(!f.app.settings().connect_on_launch);
    assert!(f.vpn.configs.lock().unwrap().is_empty());
    assert_eq!(f.app.overview().status, ConnectionStatus::Disconnected);
}

#[test]
fn a_node_chosen_while_disconnected_is_kept() {
    let f = setup();
    assert!(f.app.overview().exit.automatic);
    f.app.select_node(Some(f.key("HK 1"))).unwrap();
    let exit = f.app.overview().exit;
    assert!(!exit.automatic);
    assert_eq!(exit.name.as_deref(), Some("HK 1"));
    f.app.shutdown();
    let (again, ..) = open_at(f.root.path());
    assert_eq!(again.overview().exit.name.as_deref(), Some("HK 1"));
    again.shutdown();
}

#[test]
fn a_dedicated_node_leaves_every_other_group_and_later_ones_too() {
    let f = setup();
    let west = f.key("US West");
    let rule = draft(
        vec![when(MatchKind::Service, "Gemini")],
        ExitPolicy::Node {
            key: west.clone(),
            dedicated: true,
        },
    );
    let id = f.app.save_rule(rule).unwrap();
    f.app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "later.test")],
            automatic(CandidatePool::default()),
        ))
        .unwrap();
    for outbound in f.config()["outbounds"].as_array().unwrap() {
        if let Some(members) = outbound["outbounds"].as_array() {
            assert!(!members.iter().any(|m| m == "US West"), "{outbound}");
        }
    }
    assert!(matches!(
        f.app.select_node(Some(west.clone())),
        Err(EngineError::NodeReserved)
    ));
    assert!(matches!(
        f.app
            .set_node_scope(vec![west.clone()], NodeScope::ManualOnly),
        Err(EngineError::NodeReserved)
    ));
    let node = f.nodes().into_iter().find(|n| n.key == west).unwrap();
    assert!(matches!(node.scope, NodeScope::Dedicated { rule_id, .. } if rule_id == id));

    let report = f
        .app
        .test_route("https://gemini.google.com/app".into(), None)
        .unwrap();
    assert_eq!(report.matched.layer, RouteLayer::Rule { id: id.clone() });
    assert_eq!(report.node.as_deref(), Some("US West"));
    let other = f.app.test_route("a.later.test".into(), None).unwrap();
    let verdict = other
        .candidates
        .iter()
        .find(|c| c.node_key == west)
        .unwrap();
    assert!(matches!(verdict.verdict, CandidateVerdict::Reserved { .. }));

    f.app.remove_rule(id).unwrap();
    f.app.select_node(Some(west)).unwrap();
}

#[test]
fn a_manual_only_node_stays_out_of_groups_created_later() {
    let f = setup();
    let hk = f.key("HK 1");
    f.app
        .set_node_scope(vec![hk.clone()], NodeScope::ManualOnly)
        .unwrap();
    let id = f
        .app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "new.test")],
            automatic(CandidatePool::default()),
        ))
        .unwrap();
    let report = f.app.test_route("new.test".into(), None).unwrap();
    let verdict = |report: &RouteReport| {
        report
            .candidates
            .iter()
            .find(|c| c.node_key == hk)
            .unwrap()
            .verdict
            .clone()
    };
    assert_eq!(verdict(&report), CandidateVerdict::Excluded);
    // Named explicitly, the new group may use it; the main one still may not.
    f.app
        .set_node_scope(
            vec![hk.clone()],
            NodeScope::Groups {
                keys: vec![format!("route:{id}")],
            },
        )
        .unwrap();
    let report = f.app.test_route("new.test".into(), None).unwrap();
    assert_eq!(verdict(&report), CandidateVerdict::Eligible);
    let report = f.app.test_route("other.test".into(), None).unwrap();
    assert_eq!(verdict(&report), CandidateVerdict::Excluded);
    // By hand it was always available.
    assert!(f.members("Proxy").contains(&"HK 1".to_owned()));
    f.app.select_node(Some(hk)).unwrap();
}

#[test]
fn automatic_selection_keeps_at_least_one_node() {
    let f = setup();
    let keys: Vec<String> = f.nodes().into_iter().map(|n| n.key).collect();
    assert!(matches!(
        f.app.set_node_scope(keys, NodeScope::ManualOnly),
        Err(EngineError::LastCandidate)
    ));
}

#[test]
fn a_region_pool_follows_the_nodes() {
    let f = setup();
    // Regions come from the names here; the engine fills them in shortly after.
    f.until(|f| f.app.node_facets().regions.iter().any(|r| r.value == "JP"));
    let pool = CandidatePool {
        regions: vec!["JP".into()],
        ..CandidatePool::default()
    };
    f.app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "video.test")],
            automatic(pool.clone()),
        ))
        .unwrap();
    let rule = || f.app.routing().rules[0].clone();
    assert_eq!(rule().candidates, 2);
    assert_eq!(rule().draft.exit, automatic(pool));
    f.app
        .add_nodes("ss://YWVzLTEyOC1nY206cGFzcw@192.0.2.9:8388#JP%20Osaka".into())
        .unwrap();
    f.until(|_| rule().candidates == 3);
    assert!(matches!(
        f.app.save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "x.test")],
            automatic(CandidatePool {
                regions: vec!["BR".into()],
                ..CandidatePool::default()
            }),
        )),
        Err(EngineError::NoEligibleNode)
    ));
}

#[test]
fn a_shared_pool_serves_several_rules() {
    let f = setup();
    let id = f
        .app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "one.test")],
            automatic(CandidatePool {
                keyword: "US".into(),
                ..CandidatePool::default()
            }),
        ))
        .unwrap();
    f.app.share_pool(id.clone(), "West".into()).unwrap();
    let pool = f.app.routing().pools[0].clone();
    assert_eq!(
        (pool.name.as_str(), pool.candidates, pool.used_by),
        ("West", 2, 1)
    );
    let second = f
        .app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "two.test")],
            ExitPolicy::SharedPool {
                strategy: Strategy::Steady,
                pool_key: pool.key.clone(),
            },
        ))
        .unwrap();
    assert!(matches!(
        f.app.remove_shared_pool(pool.key.clone()),
        Err(EngineError::InUse)
    ));
    f.app.remove_rule(id).unwrap();
    f.app.remove_rule(second).unwrap();
    f.app.remove_shared_pool(pool.key).unwrap();
    assert!(f.app.routing().pools.is_empty());
}

/// The overlay locates rules by their compiled conditions, which the core
/// keeps private. If the core changes them, this fails before a user's
/// failure policy silently stops working.
#[test]
fn the_overlay_finds_every_kind_of_rule() {
    let f = setup();
    let west = f.key("US West");
    let node = || ExitPolicy::Node {
        key: west.clone(),
        dedicated: false,
    };
    let guarded = |conditions: Vec<MatchCondition>, all: bool, on_failure| {
        f.app
            .save_rule(RuleDraft {
                match_all: all,
                on_failure,
                ..draft(conditions, node())
            })
            .unwrap()
    };
    use FailurePolicy::{DefaultExit, Direct};
    let ids = [
        guarded(vec![when(MatchKind::Service, "Gemini")], true, DefaultExit),
        guarded(
            vec![when(MatchKind::DomainSuffix, "a.test, b.test")],
            true,
            Direct,
        ),
        guarded(vec![when(MatchKind::Domain, "c.test")], true, DefaultExit),
        guarded(
            vec![when(MatchKind::DomainKeyword, "word")],
            true,
            DefaultExit,
        ),
        guarded(
            vec![when(MatchKind::Address, "203.0.113.0/24, 2001:db8::1")],
            true,
            Direct,
        ),
        guarded(vec![when(MatchKind::Port, "22, 443")], true, DefaultExit),
        guarded(
            vec![when(MatchKind::App, "com.example.app")],
            true,
            DefaultExit,
        ),
        guarded(
            vec![
                when(MatchKind::App, "com.example.two"),
                when(MatchKind::Port, "443"),
            ],
            true,
            DefaultExit,
        ),
        guarded(
            vec![
                when(MatchKind::Domain, "d.test"),
                when(MatchKind::Port, "80"),
            ],
            false,
            DefaultExit,
        ),
    ];
    let config = f.started_config();
    let rules = config["route"]["rules"].as_array().unwrap();
    let outbounds = config["outbounds"].as_array().unwrap();
    for id in &ids {
        let tag = format!("BoxPilot-guard-{id}");
        assert_eq!(
            rules
                .iter()
                .filter(|r| r["outbound"] == tag.as_str())
                .count(),
            1,
            "{id}"
        );
        let selector = outbounds.iter().find(|o| o["tag"] == tag.as_str()).unwrap();
        assert_eq!(selector["default"], "US West");
        assert_eq!(selector["outbounds"].as_array().unwrap().len(), 2);
    }
    // Android identifies apps by package.
    let text = config["route"].to_string();
    assert!(text.contains(r#""package_name":["com.example.app"]"#));
    assert!(text.contains(r#""package_name":["com.example.two"]"#));
    assert!(!text.contains("process_name"));
    // The kernel cannot carry TCP for an app outside its own VPN.
    let tun = config["inbounds"]
        .as_array()
        .unwrap()
        .iter()
        .find(|i| i["type"] == "tun")
        .unwrap();
    assert_eq!(tun["stack"], "gvisor");
}

#[test]
fn a_missing_node_follows_its_failure_policy() {
    let f = setup();
    let hk = f.key("HK 1");
    let mut rule = draft(
        vec![when(MatchKind::Domain, "bank.test")],
        ExitPolicy::Node {
            key: hk.clone(),
            dedicated: false,
        },
    );
    f.app.save_rule(rule.clone()).unwrap();
    rule.conditions[0].value = "news.test".into();
    rule.on_failure = FailurePolicy::Direct;
    f.app.save_rule(rule).unwrap();
    f.app.remove_nodes(vec![hk]).unwrap();
    f.until(|f| f.nodes().len() == 4);
    assert_eq!(f.app.routing().rules[0].health, RuleHealth::MissingNode);
    let entry = |config: &Value, domain: &str| {
        config["route"]["rules"]
            .as_array()
            .unwrap()
            .iter()
            .find(|r| r["domain"][0] == domain)
            .unwrap()
            .clone()
    };
    // Blocking is the default: nothing is sent through another node.
    let config = f.started_config();
    assert_eq!(entry(&config, "bank.test")["action"], "reject");
    let news = entry(&config, "news.test");
    assert_eq!(news["outbound"], "direct");
    assert!(news.get("action").is_none());
}

#[test]
fn a_route_test_lists_what_the_match_hides() {
    let f = setup();
    f.app
        .set_text_rules_source(
            "DOMAIN-SUFFIX,video.test,direct\nDOMAIN-KEYWORD,video,reject\n".into(),
        )
        .unwrap();
    f.until(|f| f.app.text_rules().len() == 2);
    let id = f
        .app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "video.test")],
            ExitPolicy::Proxy,
        ))
        .unwrap();
    let report = f.app.test_route("www.video.test".into(), None).unwrap();
    assert_eq!(report.matched.layer, RouteLayer::Rule { id });
    assert_eq!(report.matched.target, "proxy");
    let hidden: Vec<_> = report
        .overridden
        .iter()
        .map(|s| (s.layer.clone(), s.target.as_str()))
        .collect();
    assert_eq!(
        hidden,
        [
            (RouteLayer::TextRule { line: 0 }, "direct"),
            (RouteLayer::TextRule { line: 1 }, "reject"),
            (RouteLayer::DefaultExit, "proxy"),
        ]
    );
    // The mode decides first, and the test says what it overrides.
    f.app.set_mode(ProxyMode::Direct);
    let report = f.app.test_route("www.video.test".into(), None).unwrap();
    assert_eq!(report.matched.layer, RouteLayer::Mode);
    assert_eq!(report.matched.target, "direct");
    assert_eq!(report.overridden.len(), 4);
}

#[test]
fn a_route_test_understands_apps() {
    let f = setup();
    let id = f
        .app
        .save_rule(draft(
            vec![
                when(MatchKind::App, "com.example.video"),
                when(MatchKind::Port, "443"),
            ],
            ExitPolicy::Direct,
        ))
        .unwrap();
    let test = |query: &str, app: Option<&str>| {
        f.app
            .test_route(query.into(), app.map(str::to_owned))
            .unwrap()
            .matched
            .layer
    };
    let rule = RouteLayer::Rule { id };
    assert_eq!(test("cdn.test:443", Some("com.example.video")), rule);
    assert_eq!(
        test("cdn.test:80", Some("com.example.video")),
        RouteLayer::DefaultExit
    );
    assert_eq!(
        test("cdn.test:443", Some("com.example.other")),
        RouteLayer::DefaultExit
    );
    assert_eq!(
        test("192.168.1.1:443", Some("com.example.video")),
        RouteLayer::PrivateNetwork
    );
    assert!(f.app.test_route("  ".into(), None).is_err());
}

#[test]
fn extended_kinds_become_text_rules() {
    let f = setup();
    let id = f
        .app
        .save_rule(draft(
            vec![when(MatchKind::DomainRegex, r"^ads\d+\.test$")],
            ExitPolicy::Block,
        ))
        .unwrap();
    assert!(id.is_empty());
    let rules = f.app.text_rules();
    assert_eq!(rules[0].kind, Some(TextRuleKind::DomainRegex));
    assert_eq!(rules[0].target.to_lowercase(), "reject");
    assert!(matches!(
        f.app.save_rule(draft(
            vec![when(MatchKind::DomainRegex, "(")],
            ExitPolicy::Block
        )),
        Err(EngineError::Invalid {
            kind: InvalidInput::Regex
        })
    ));
}

#[test]
fn bad_conditions_say_which_part_is_wrong() {
    let f = setup();
    let kind = |condition| match f.app.save_rule(draft(vec![condition], ExitPolicy::Direct)) {
        Err(EngineError::Invalid { kind }) => kind,
        other => panic!("{other:?}"),
    };
    assert_eq!(
        kind(when(MatchKind::Address, "300.1.1.1")),
        InvalidInput::Address
    );
    assert_eq!(
        kind(when(MatchKind::Address, "10.0.0.0/40")),
        InvalidInput::Address
    );
    assert_eq!(kind(when(MatchKind::Port, "0")), InvalidInput::Port);
    assert_eq!(kind(when(MatchKind::Domain, "*")), InvalidInput::Domain);
    assert_eq!(
        kind(when(MatchKind::DomainKeyword, " ")),
        InvalidInput::Condition
    );
}

#[test]
fn base_schemes_keep_what_the_user_added() {
    let f = setup();
    let west = f.key("US West");
    f.app
        .save_rule(draft(
            vec![when(MatchKind::Service, "Gemini")],
            ExitPolicy::Node {
                key: west,
                dedicated: true,
            },
        ))
        .unwrap();
    f.app
        .set_text_rules_source("DOMAIN,a.test,direct\n".into())
        .unwrap();
    let before = f.app.routing().rules;
    for profile in [
        Profile::MinimalBypassCn,
        Profile::DirectFirst,
        Profile::Daily,
    ] {
        f.app.apply_profile(profile).unwrap();
        let now = f.app.routing();
        assert_eq!(now.profile, Some(profile));
        assert_eq!(now.rules, before);
        assert_eq!(now.text_rule_count, 1);
    }
}

#[test]
fn rules_reorder_as_a_list() {
    let f = setup();
    let add = |domain: &str| {
        f.app
            .save_rule(draft(
                vec![when(MatchKind::Domain, domain)],
                ExitPolicy::Direct,
            ))
            .unwrap()
    };
    let (a, b, c) = (add("a.test"), add("b.test"), add("c.test"));
    let order = || {
        f.app
            .routing()
            .rules
            .into_iter()
            .map(|r| r.draft.id)
            .collect::<Vec<_>>()
    };
    // A new rule goes on top, where it takes effect.
    assert_eq!(order(), [c.clone(), b.clone(), a.clone()]);
    f.app.reorder_rules(vec![a.clone(), c.clone(), b.clone()]);
    assert_eq!(order(), [a, c, b]);
}

#[test]
fn queries_filter_and_sort() {
    let f = setup();
    f.until(|f| f.app.node_facets().regions.len() >= 3);
    let query = |text: &str| NodeQuery {
        text: text.into(),
        regions: vec![],
        sources: vec![],
        protocols: vec![],
        labels: vec![],
        favorites: false,
        reachable: false,
        max_latency_ms: None,
        min_speed: None,
        sort: NodeSort::Name,
    };
    let names = |q: NodeQuery| {
        let nodes = f.nodes();
        f.app
            .query_nodes(q)
            .into_iter()
            .map(|k| nodes.iter().find(|n| n.key == k).unwrap().name.clone())
            .collect::<Vec<_>>()
    };
    assert_eq!(names(query("us")), ["US East", "US West"]);
    assert_eq!(names(query("trojan")), ["HK 1"]);
    assert_eq!(
        names(NodeQuery {
            regions: vec!["JP".into()],
            ..query("")
        })
        .len(),
        2
    );
    f.app
        .set_label(vec![f.key("US East")], "work".into(), true)
        .unwrap();
    f.app.set_favorite(vec![f.key("HK 1")], true).unwrap();
    assert_eq!(names(query("work")), ["US East"]);
    assert_eq!(
        names(NodeQuery {
            favorites: true,
            ..query("")
        }),
        ["HK 1"]
    );
}

#[test]
fn metrics_only_send_changes() {
    let f = setup();
    let all = f.app.node_metrics(0);
    assert!(all.full);
    assert_eq!(all.changed.len(), 5);
    let next = f.app.node_metrics(all.revision);
    assert!(!next.full);
    assert!(next.changed.is_empty());
}

#[test]
fn a_backup_moves_everything_to_another_phone() {
    let f = setup();
    f.app.set_favorite(vec![f.key("HK 1")], true).unwrap();
    f.app
        .save_rule(draft(
            vec![when(MatchKind::Domain, "a.test")],
            ExitPolicy::Direct,
        ))
        .unwrap();
    f.started_config();
    let backup = f.app.export_backup().unwrap();

    let other = tempfile::tempdir().unwrap();
    let (app, ..) = open_at(other.path());
    assert!(app.stage_restore(b"not a backup".to_vec()).is_err());
    app.stage_restore(backup).unwrap();
    app.shutdown();
    let (app, ..) = open_at(other.path());
    let nodes = app.node_catalog().nodes;
    assert_eq!(nodes.len(), 5);
    assert!(nodes.iter().any(|n| n.name == "HK 1" && n.favorite));
    assert_eq!(app.routing().rules.len(), 1);
    assert!(!app.resume(false), "nobody connected on this phone");
    app.shutdown();
}

#[test]
fn a_reset_clears_and_reopens() {
    let f = setup();
    f.app.set_favorite(vec![f.key("HK 1")], true).unwrap();
    f.app.reset(ResetScope {
        settings: true,
        subscriptions: true,
        rule_sets: true,
        caches: true,
    });
    f.app.shutdown();
    let (app, ..) = open_at(f.root.path());
    assert!(app.node_catalog().nodes.is_empty());
    assert!(!app.settings().connect_on_launch);
    app.shutdown();
}

#[test]
fn a_failed_start_is_reported_and_not_retried() {
    let f = setup();
    f.started_config();
    f.until(|f| matches!(f.app.overview().status, ConnectionStatus::Failed { .. }));
    f.app.disconnect();
    assert!(!f.app.resume(false));
    // An always-on request from the system connects regardless.
    assert!(f.app.resume(true));
}

#[test]
fn an_unreadable_state_file_is_kept() {
    let root = tempfile::tempdir().unwrap();
    std::fs::write(root.path().join("mobile.json"), b"{ damaged").unwrap();
    let (app, ..) = open_at(root.path());
    app.set_favorite(vec!["x".into()], true).unwrap();
    app.shutdown();
    assert_eq!(
        std::fs::read(root.path().join("mobile.broken.json")).unwrap(),
        b"{ damaged"
    );
}

#[test]
fn secrets_stay_out_of_messages() {
    let f = setup();
    let id = f
        .app
        .save_subscription(
            SubscriptionDraft {
                id: String::new(),
                name: String::new(),
                url: "http://127.0.0.1:9/sub?token=secret".into(),
                auto_update: false,
                interval_min: 0,
                update_on_start: false,
                route: UpdateRoute::Direct,
                user_agent: String::new(),
                include: String::new(),
                exclude: String::new(),
            },
            None,
        )
        .unwrap();
    f.until(|f| {
        f.app
            .subscriptions()
            .iter()
            .any(|s| s.id == id && s.last_error.is_some())
    });
    let shown = format!(
        "{:?}{:?}{:?}",
        f.app.subscriptions(),
        f.app.logs(LogLevel::Debug, String::new(), 1000),
        f.listener.notices.lock().unwrap(),
    );
    assert!(!shown.contains("secret"), "{shown}");
}

#[test]
fn punctuation_from_chinese_keyboards_is_understood() {
    let f = setup();
    let id = f
        .app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "video。test，media．test")],
            ExitPolicy::Direct,
        ))
        .unwrap();
    assert_eq!(
        f.app.routing().rules[0].draft.conditions[0].value,
        "video.test, media.test"
    );
    let report = f
        .app
        .test_route("www。video。test：４４３".into(), None)
        .unwrap();
    assert_eq!(report.matched.layer, RouteLayer::Rule { id });
    f.app
        .update_settings(SettingsPatch {
            dns_remote: Some("https：／／1。1。1。1/dns-query".into()),
            ..SettingsPatch::default()
        })
        .unwrap();
    assert_eq!(f.app.settings().dns_remote, "https://1.1.1.1/dns-query");
}

#[test]
fn a_group_can_be_set_up_before_connecting() {
    let f = setup();
    f.app
        .engine_for_tests()
        .create_custom_rule_group("Office".into(), "proxy".into(), true)
        .unwrap();
    f.until(|f| f.app.groups().iter().any(|g| g.name == "Office"));
    let office = || {
        f.app
            .groups()
            .into_iter()
            .find(|g| g.name == "Office")
            .unwrap()
    };
    assert_eq!(office().kind, GroupKind::TextRules);
    assert!(office().selectable);
    assert_eq!(office().now, "Proxy");
    let members = f.app.group_members(office().tag);
    assert!(members.iter().any(|m| m.node_key == Some(f.key("HK 1"))));
    f.app.select_in_group(office().tag, "HK 1".into()).unwrap();
    assert_eq!(office().now, "HK 1");
    assert_eq!(office().now_key, Some(f.key("HK 1")));
    f.app
        .set_group_strategy(office().key, Some(Strategy::Steady), "JP".into())
        .unwrap();
    f.until(|_| office().strategy == Some(Strategy::Steady));
    assert_eq!(office().now, "", "nothing is picked before connecting");
    assert!(!office().selectable);
    assert_eq!(office().region, "JP");

    // Exclusions too, down to the last candidate.
    let member = |name: &str| {
        f.app
            .group_members(office().tag)
            .into_iter()
            .find(|m| m.tag == name)
            .unwrap()
    };
    f.app
        .set_excluded(office().tag, "HK 1".into(), true)
        .unwrap();
    assert!(member("HK 1").excluded);
    f.app
        .set_excluded(office().tag, "HK 1".into(), false)
        .unwrap();
    assert!(!member("HK 1").excluded);
    let nodes: Vec<GroupMember> = f
        .app
        .group_members(office().tag)
        .into_iter()
        .filter(|m| m.node_key.is_some())
        .collect();
    let names: Vec<&String> = nodes.iter().map(|m| &m.tag).collect();
    for name in &names[1..] {
        f.app
            .set_excluded(office().tag, name.to_string(), true)
            .unwrap();
    }
    assert!(matches!(
        f.app.set_excluded(office().tag, names[0].clone(), true),
        Err(EngineError::LastCandidate)
    ));
    // What a usage scope keeps out is said to be out of scope, not excluded here.
    f.app
        .set_node_scope(
            vec![nodes[1].node_key.clone().unwrap()],
            NodeScope::ManualOnly,
        )
        .unwrap();
    assert!(member(names[1]).out_of_scope);
    assert!(!member(names[0]).out_of_scope);
}

#[test]
fn several_regions_follow_the_nodes_too() {
    let f = setup();
    f.until(|f| f.app.node_facets().regions.len() >= 3);
    let pool = CandidatePool {
        regions: vec!["JP".into(), "HK".into()],
        ..CandidatePool::default()
    };
    f.app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "video.test")],
            automatic(pool.clone()),
        ))
        .unwrap();
    let rule = || f.app.routing().rules[0].clone();
    assert_eq!(rule().candidates, 3);
    assert_eq!(rule().draft.exit, automatic(pool));
    f.app
        .add_nodes("ss://YWVzLTEyOC1nY206cGFzcw@192.0.2.9:8388#HK%202".into())
        .unwrap();
    f.until(|_| rule().candidates == 4);
}

#[test]
fn a_binary_rule_set_has_no_rule_count() {
    let f = setup();
    let add = |name: &str, content: &[u8]| {
        let file = f.root.path().join(name);
        std::fs::write(&file, content).unwrap();
        let id = f
            .app
            .save_rule_set(RuleSetDraft {
                id: String::new(),
                name: name.into(),
                source: file.to_str().unwrap().into(),
                format: RuleFormat::Auto,
                target: "proxy".into(),
                interval_hours: 0,
                own_group: false,
            })
            .unwrap();
        f.app.update_rule_sets(vec![id.clone()]);
        let stored = |f: &Fixture| {
            f.app
                .rule_sets()
                .into_iter()
                .find(|s| s.id == id)
                .filter(|s| s.last_update.is_some() && !s.updating)
        };
        f.until(|f| stored(f).is_some());
        stored(&f).unwrap()
    };
    let text = add(
        "text.json",
        br#"{"version":3,"rules":[{"domain":["a.test","b.test"]}]}"#,
    );
    assert_eq!((text.rule_count, text.last_error), (Some(2), None));
    let binary = add("binary.srs", b"SRS\x03 compressed");
    assert_eq!((binary.rule_count, binary.last_error), (None, None));
}

#[test]
fn text_rules_can_be_grouped() {
    let f = setup();
    let group = |name: &str, target: &str| TextRuleGroup {
        id: String::new(),
        name: name.into(),
        target: target.into(),
        enabled: true,
        own_group: false,
    };
    let rule = |value: &str, group: Option<String>| TextRuleDraft {
        line: None,
        kind: TextRuleKind::DomainSuffix,
        value: value.into(),
        target: "proxy".into(),
        enabled: true,
        group,
    };
    let id = f
        .app
        .save_text_rule_group(group("Office", "direct"))
        .unwrap();
    let named = |name: &str| {
        matches!(
            f.app.save_text_rule_group(group(name, "proxy")),
            Err(EngineError::Invalid {
                kind: InvalidInput::Name
            })
        )
    };
    assert!(named("office") && named(" "));

    f.app
        .save_text_rule(rule("a.test", Some(id.clone())))
        .unwrap();
    f.app.save_text_rule(rule("b。test", None)).unwrap();
    let find = |value: &str| {
        f.app
            .text_rules()
            .into_iter()
            .find(|r| r.value == value)
            .unwrap()
    };
    assert_eq!(find("a.test").group, Some(id.clone()));
    assert_eq!(find("a.test").target, "direct", "the group's exit");
    assert_eq!(find("b.test").group, None);

    // Into the group and out again, with an exit of its own.
    let edit = |value: &str, target: &str, group: Option<String>| TextRuleDraft {
        line: Some(find(value).line),
        target: target.into(),
        ..rule(value, group)
    };
    f.app
        .save_text_rule(edit("b.test", "proxy", Some(id.clone())))
        .unwrap();
    assert_eq!(find("b.test").group, Some(id.clone()));
    assert_eq!(find("b.test").target, "direct");
    f.app
        .save_text_rule(edit("b.test", "reject", None))
        .unwrap();
    assert_eq!(find("b.test").group, None);
    assert_eq!(find("b.test").target, "reject");

    // Renamed, switched off and given another exit, it keeps its rules.
    f.app
        .save_text_rule_group(TextRuleGroup {
            id: id.clone(),
            enabled: false,
            ..group("Work", "reject")
        })
        .unwrap();
    assert_eq!(find("a.test").group, Some(id.clone()));
    assert_eq!(find("a.test").target, "reject");
    assert!(!f.app.text_rule_groups()[0].enabled);

    // A custom rule that leaves through the group's nodes keeps it in place.
    f.app
        .save_text_rule_group(TextRuleGroup {
            id: id.clone(),
            own_group: true,
            ..group("Work", "proxy")
        })
        .unwrap();
    let used = f
        .app
        .save_rule(draft(
            vec![when(MatchKind::DomainSuffix, "c.test")],
            ExitPolicy::Group { id: id.clone() },
        ))
        .unwrap();
    assert!(matches!(
        f.app.remove_text_rule_group(id.clone()),
        Err(EngineError::InUse)
    ));
    f.app.remove_rule(used).unwrap();
    f.app.remove_text_rule_group(id).unwrap();
    assert!(f.app.text_rule_groups().is_empty());
    assert_eq!(find("a.test").group, None);
}

#[test]
fn an_iphone_shows_the_packet_size_it_uses() {
    let root = tempfile::tempdir().unwrap();
    let (app, ..) = open_on(Platform::Ios, root.path());
    assert_eq!(app.settings().tun_mtu, 4064, "the default is larger");
    app.update_settings(SettingsPatch {
        tun_mtu: Some(1500),
        ..SettingsPatch::default()
    })
    .unwrap();
    assert_eq!(app.settings().tun_mtu, 1500);
    app.shutdown();
}

#[test]
fn traffic_adds_up_until_the_next_connection() {
    let activity = crate::activity::Activity::default();
    let sample = |up, down| boxpilot_core::clash_api::Traffic { up, down };
    activity.record(sample(10, 200));
    let traffic = activity.record(sample(5, 0));
    assert_eq!((traffic.up, traffic.down), (5, 0));
    assert_eq!((traffic.up_total, traffic.down_total), (15, 200));
    activity.reset();
    assert_eq!(activity.traffic(), Traffic::default());
}

/// Answers GET requests from a list of paths, and counts them.
fn serve(files: Vec<(&'static str, Vec<u8>)>) -> (String, Arc<Mutex<Vec<String>>>) {
    use std::io::{Read, Write};
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let address = format!("http://{}", listener.local_addr().unwrap());
    let asked = Arc::new(Mutex::new(Vec::new()));
    let log = asked.clone();
    std::thread::spawn(move || {
        for stream in listener.incoming() {
            let mut stream = stream.unwrap();
            let mut request = [0; 2048];
            let length = stream.read(&mut request).unwrap_or(0);
            let request = String::from_utf8_lossy(&request[..length]).into_owned();
            let path = request.split(' ').nth(1).unwrap_or_default().to_owned();
            let found = files.iter().find(|(name, _)| *name == path);
            let (status, body) = found.map_or(("404 Not Found", &[][..]), |(_, b)| ("200 OK", b));
            log.lock().unwrap().push(path);
            let head = format!(
                "HTTP/1.1 {status}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n",
                body.len()
            );
            let _ = stream.write_all(head.as_bytes());
            let _ = stream.write_all(body);
        }
    });
    (address, asked)
}

#[test]
fn an_update_is_found_downloaded_and_checked() {
    use sha2::Digest;
    let f = setup();
    let engine = f.app.engine_for_tests().clone();
    let block = tokio::runtime::Runtime::new().unwrap();
    let package = vec![7_u8; 300_000];
    let sum = format!("{:x}", sha2::Sha256::digest(&package));
    let list = format!("{sum}  BoxPilot-999.1.0-android-x86_64.apk\n");
    let (server, asked) = serve(vec![
        (
            "/releases/latest/download/SHA256SUMS.txt",
            list.into_bytes(),
        ),
        (
            "/raw/v999.1.0/docs/releases/v999.1.0.md",
            b"## New\n\n- Something".to_vec(),
        ),
        (
            "/releases/download/v999.1.0/BoxPilot-999.1.0-android-x86_64.apk",
            package.clone(),
        ),
    ]);
    let mut release = block
        .block_on(crate::updates::latest(&engine, &server))
        .unwrap();
    assert_eq!(release.version, "999.1.0");
    assert_eq!(
        crate::updates::describe(&release, "en").changes,
        ["Something"]
    );

    let folder = f.root.path().join("updates");
    std::fs::create_dir_all(&folder).unwrap();
    std::fs::write(folder.join("BoxPilot-1.0.0-android-x86_64.apk"), b"old").unwrap();
    let mut seen = Vec::new();
    let path = block
        .block_on(crate::updates::download(
            &engine,
            &server,
            &release,
            &folder,
            |received, total| seen.push((received, total)),
        ))
        .unwrap();
    assert_eq!(std::fs::read(&path).unwrap(), package);
    assert_eq!(seen[0], (0, 300_000));
    assert_eq!(std::fs::read_dir(&folder).unwrap().count(), 1);

    // A file that is there and right is not downloaded again.
    let before = asked.lock().unwrap().len();
    let again = crate::updates::download(&engine, &server, &release, &folder, |_, _| {});
    assert_eq!(block.block_on(again).unwrap(), path);
    assert_eq!(asked.lock().unwrap().len(), before);

    // One that is not what the list promised is never handed out.
    release.file.as_mut().unwrap().sha256 = "0".repeat(64);
    let wrong = crate::updates::download(&engine, &server, &release, &folder, |_, _| {});
    let error = block.block_on(wrong).unwrap_err();
    assert!(error.is::<crate::updates::Damaged>(), "{error:#}");
    assert_eq!(std::fs::read_dir(&folder).unwrap().count(), 0);
}

#[test]
fn an_update_is_pointed_out_until_waved_away() {
    let root = tempfile::tempdir().unwrap();
    std::fs::write(
        root.path().join("mobile.json"),
        r###"{"updates":{"last_check":5,"latest":{"version":"999.0.0","notes":"- One\n- Two"}}}"###,
    )
    .unwrap();
    let (app, _, listener) = open_at(root.path());
    let info = app.updates("en".into());
    assert!(info.automatic && info.announce);
    let update = info.available.unwrap();
    assert_eq!(update.changes, ["One", "Two"]);
    assert!(update.page.ends_with("/releases/tag/v999.0.0"));
    assert!(!update.downloadable);

    app.skip_update().unwrap();
    app.set_automatic_updates(false).unwrap();
    assert!(listener.changes.lock().unwrap().contains(&Change::Updates));
    app.shutdown();
    let (app, ..) = open_at(root.path());
    let info = app.updates("en".into());
    assert!(!info.automatic && !info.announce);
    // It can still be installed from the settings.
    assert!(info.available.is_some());
    app.shutdown();
}
