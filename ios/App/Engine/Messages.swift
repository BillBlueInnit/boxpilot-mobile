import Foundation

// One place that turns engine values into the words the user reads.

func describe(_ error: Error) -> String {
    guard let error = error as? EngineError else { return error.localizedDescription }
    switch error {
    case let .Invalid(kind):
        switch kind {
        case .condition: return L10n.errorCondition
        case .domain: return L10n.errorDomain
        case .address: return L10n.errorAddress
        case .port: return L10n.errorPort
        case .regex: return L10n.errorRegex
        case .name: return L10n.errorName
        case .url: return L10n.errorUrl
        case .content: return L10n.errorContent
        case .backup: return L10n.errorBackup
        }
    case .NotFound: return L10n.errorNotFound
    case .MissingNode: return L10n.errorMissingNode
    case .NoEligibleNode: return L10n.errorNoEligible
    case .NodeReserved: return L10n.errorReserved
    case .LastCandidate: return L10n.errorLastCandidate
    case .InUse: return L10n.errorInUse
    case .NotConnected: return L10n.nodesTestNeedsConnection
    case .NoNodes: return L10n.errorNoNodes
    case .Storage: return L10n.errorStorage
    case let .Failed(detail): return detail
    }
}

/// `nil` for a notice this version has no words for.
func describe(_ notice: Notice) -> String? {
    func argument(_ index: Int) -> String {
        notice.args.indices.contains(index) ? notice.args[index] : ""
    }
    switch notice.key {
    case "core_exited": return L10n.noticeCoreExited
    case "mode_failed": return L10n.noticeModeFailed
    case "no_remote_subs": return L10n.noticeNoRemoteSubs
    case "rules_batch": return L10n.noticeRulesBatch(argument(0), argument(1))
    case "rules_failed": return L10n.noticeRulesFailed(argument(0))
    case "rules_updated": return L10n.noticeRulesUpdated(argument(0), argument(1))
    case "save_failed": return L10n.noticeSaveFailed
    case "select_failed": return L10n.noticeSelectFailed(argument(0))
    case "start_core_first": return L10n.noticeStartCoreFirst
    case "state_recovery": return L10n.noticeStateRecovery
    case "storage_recovery": return L10n.noticeStorageRecovery
    case "sub_failed": return L10n.noticeSubFailed(argument(0))
    case "sub_updated": return L10n.noticeSubUpdated(argument(0), argument(1))
    default: return nil
    }
}

extension ProxyMode: CaseIterable {
    public static let allCases: [ProxyMode] = [.rule, .global, .direct]

    var label: String {
        switch self {
        case .rule: L10n.modeRule
        case .global: L10n.modeGlobal
        case .direct: L10n.modeDirect
        }
    }
}

extension Profile: CaseIterable {
    public static let allCases: [Profile] = [.daily, .minimalBypassCn, .streamingGaming, .directFirst]

    var label: String {
        switch self {
        case .daily: L10n.profileDaily
        case .minimalBypassCn: L10n.profileMinimal
        case .streamingGaming: L10n.profileStreaming
        case .directFirst: L10n.profileDirect
        }
    }

    var detail: String {
        switch self {
        case .daily: L10n.profileDailyDesc
        case .minimalBypassCn: L10n.profileMinimalDesc
        case .streamingGaming: L10n.profileStreamingDesc
        case .directFirst: L10n.profileDirectDesc
        }
    }
}

extension Strategy: CaseIterable {
    public static let allCases: [Strategy] = [.quickest, .steady, .ordered, .bandwidth]

    var label: String {
        switch self {
        case .quickest: L10n.strategyQuickest
        case .steady: L10n.strategySteady
        case .ordered: L10n.strategyOrdered
        case .bandwidth: L10n.strategyBandwidth
        }
    }

    var detail: String {
        switch self {
        case .quickest: L10n.strategyQuickestDesc
        case .steady: L10n.strategySteadyDesc
        case .ordered: L10n.strategyOrderedDesc
        case .bandwidth: L10n.strategyBandwidthDesc
        }
    }
}

extension LogLevel: CaseIterable {
    public static let allCases: [LogLevel] = [.debug, .info, .warning, .error]

    var label: String {
        switch self {
        case .debug: L10n.levelDebug
        case .info: L10n.levelInfo
        case .warning: L10n.levelWarning
        case .error: L10n.levelError
        }
    }
}

extension NodeSort: CaseIterable {
    public static let allCases: [NodeSort] = [.source, .name, .latency, .speed]

    var label: String {
        switch self {
        case .source: L10n.nodesSortSource
        case .name: L10n.nodesSortName
        case .latency: L10n.nodesSortLatency
        case .speed: L10n.nodesSortSpeed
        }
    }
}

extension FailurePolicy: CaseIterable {
    public static let allCases: [FailurePolicy] = [.block, .defaultExit, .direct]

    var label: String {
        switch self {
        case .block: L10n.failureBlock
        case .defaultExit: L10n.failureDefault
        case .direct: L10n.failureDirect
        }
    }

    var detail: String {
        switch self {
        case .block: L10n.failureBlockDesc
        case .defaultExit: L10n.failureDefaultDesc
        case .direct: L10n.failureDirectDesc
        }
    }
}

extension MatchKind: CaseIterable {
    public static let allCases: [MatchKind] = [
        .service, .domainSuffix, .domain, .domainKeyword, .address, .port, .app,
        .domainRegex, .geoSite, .geoIp, .sourceAddress, .network,
    ]

    /// Kinds the core only knows in text rules.
    var isTextOnly: Bool {
        switch self {
        case .domainRegex, .geoSite, .geoIp, .sourceAddress, .network: true
        default: false
        }
    }

    var label: String {
        switch self {
        case .service: L10n.matchService
        case .domainSuffix: L10n.matchDomainSuffix
        case .domain: L10n.matchDomain
        case .domainKeyword: L10n.matchDomainKeyword
        case .address: L10n.matchAddress
        case .port: L10n.matchPort
        case .app: L10n.matchApp
        case .domainRegex: L10n.matchDomainRegex
        case .geoSite: L10n.matchGeosite
        case .geoIp: L10n.matchGeoip
        case .sourceAddress: L10n.matchSource
        case .network: L10n.matchNetwork
        }
    }

    var symbol: String {
        switch self {
        case .service: "square.grid.2x2"
        case .domainSuffix, .domain, .domainKeyword: "globe"
        case .address: "number"
        case .port: "cable.connector"
        case .app: "app"
        case .domainRegex: "textformat"
        case .geoSite, .geoIp: "map"
        case .sourceAddress: "iphone"
        case .network: "arrow.up.arrow.down"
        }
    }

    /// A sample of the format, shown while the field is empty.
    var example: String {
        switch self {
        case .domainSuffix: "example.com"
        case .domain: "www.example.com"
        case .domainKeyword: "example"
        case .address: "203.0.113.0/24, 2001:db8::/32"
        case .port: "80, 443"
        case .domainRegex: "^ads\\d+\\."
        case .geoSite: "netflix"
        case .geoIp: "jp"
        case .sourceAddress: "192.168.1.0/24"
        case .network: "udp"
        case .service, .app: ""
        }
    }
}

extension TextRuleKind: CaseIterable {
    public static let allCases: [TextRuleKind] = [
        .domainSuffix, .domain, .domainKeyword, .ipCidr, .dstPort, .geoSite, .geoIp,
        .ruleSet, .domainRegex, .srcIpCidr, .network, .processName, .processPath,
    ]

    /// An iPhone does not tell which app opened a connection.
    var isUseful: Bool { self != .processName && self != .processPath }

    var label: String {
        switch self {
        case .domainSuffix: L10n.matchDomainSuffix
        case .domain: L10n.matchDomain
        case .domainKeyword: L10n.matchDomainKeyword
        case .processName: L10n.matchProcess
        case .ipCidr: L10n.matchAddress
        case .dstPort: L10n.matchPort
        case .geoSite: L10n.matchGeosite
        case .geoIp: L10n.matchGeoip
        case .ruleSet: L10n.matchRuleSet
        case .domainRegex: L10n.matchDomainRegex
        case .processPath: L10n.matchProcessPath
        case .srcIpCidr: L10n.matchSource
        case .network: L10n.matchNetwork
        }
    }
}

/// `proxy`, `direct` and `reject` in words; anything else is a name already.
func targetText(_ target: String) -> String {
    switch target.lowercased() {
    case "proxy": L10n.exitProxy
    case "direct": L10n.exitDirect
    case "reject", "block": L10n.exitBlock
    case "auto": L10n.exitAuto
    case "group": L10n.exitGroup
    default: target
    }
}

/// Protocol names the way their projects write them.
func protocolName(_ name: String) -> String {
    switch name.lowercased() {
    case "vless": "VLESS"
    case "vmess": "VMess"
    case "trojan": "Trojan"
    case "shadowsocks": "Shadowsocks"
    case "shadowtls": "ShadowTLS"
    case "hysteria": "Hysteria"
    case "hysteria2": "Hysteria 2"
    case "tuic": "TUIC"
    case "anytls": "AnyTLS"
    case "wireguard": "WireGuard"
    case "socks": "SOCKS"
    case "http": "HTTP"
    case "ssh": "SSH"
    default: name
    }
}
