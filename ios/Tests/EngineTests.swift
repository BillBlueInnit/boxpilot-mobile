@testable import BoxPilot
import XCTest

/// The Rust engine behind its generated Swift API, with a host that only takes
/// notes: a simulator cannot run a packet tunnel.
final class EngineTests: XCTestCase {
    private final class Host: PlatformHost, @unchecked Sendable {
        private let lock = NSLock()
        private var received: [String] = []
        var configurations: [String] { lock.withLock { received } }

        func startCore(config: String, revision: UInt64) async throws {
            lock.withLock { received.append(config) }
        }

        func stopCore(reason: StopReason) async throws {}
        func vpnPermitted() -> Bool { true }
    }

    private final class Listener: EngineListener, @unchecked Sendable {
        func onChanges(changes: [Change]) {}
        func onTraffic(sample: TrafficSample, upTotal: UInt64, downTotal: UInt64) {}
        func onNotice(notice: Notice) {}
    }

    private var folder: URL!
    private var host: Host!
    private var engine: BoxPilot!

    override func setUpWithError() throws {
        folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        host = Host()
        engine = try BoxPilot.open(
            options: OpenOptions(dataDir: folder.path, coreVersion: "1.14.4", platform: .ios),
            host: host,
            listener: Listener()
        )
        engine.setBaseRouting(bypassChina: false, blockAds: false, defaultDirect: false)
    }

    override func tearDown() {
        engine.shutdown()
        try? FileManager.default.removeItem(at: folder)
    }

    private func addNode() throws -> NodeInfo {
        let result = try engine.addNodes(text: "ss://YWVzLTEyOC1nY206cGFzcw@192.0.2.1:8388#Test%20node")
        XCTAssertEqual(result.added, 1)
        return try XCTUnwrap(engine.nodeCatalog().nodes.first)
    }

    func testAnIPhoneOffersOnlyWhatItCanDo() {
        let capabilities = engine.capabilities()
        XCTAssertFalse(capabilities.matchApps)
        XCTAssertFalse(capabilities.backgroundEngine)
        XCTAssertLessThanOrEqual(engine.settings().tunMtu, 4064, "shows more than the tunnel uses")
    }

    func testARuleKeepsItsExitAcrossBaseSchemes() throws {
        let node = try addNode()
        let id = try engine.saveRule(draft: RuleDraft(
            conditions: [MatchCondition(kind: .domainSuffix, value: "office.example")],
            exit: .node(key: node.key, dedicated: true),
            onFailure: .block
        ))
        try engine.applyProfile(profile: .directFirst)
        let rule = try XCTUnwrap(engine.routing().rules.first)
        XCTAssertEqual(rule.draft.id, id)
        XCTAssertEqual(rule.draft.exit, .node(key: node.key, dedicated: true))
        XCTAssertThrowsError(try engine.selectNode(key: node.key)) { XCTAssertEqual($0 as? EngineError, .NodeReserved) }
    }

    func testMistakesArriveAsTypedErrors() {
        let draft = RuleDraft(conditions: [MatchCondition(kind: .port, value: "70000")], exit: .proxy, onFailure: .block)
        XCTAssertThrowsError(try engine.saveRule(draft: draft)) { XCTAssertEqual(invalidKind($0), .port) }
    }

    func testTheTunnelGetsAConfigurationItCanCarry() async throws {
        _ = try addNode()
        try engine.connect()
        let deadline = Date().addingTimeInterval(10)
        while host.configurations.isEmpty, Date() < deadline { try await Task.sleep(for: .milliseconds(50)) }
        let text = try XCTUnwrap(host.configurations.first)
        let configuration = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        let inbounds = try XCTUnwrap(configuration["inbounds"] as? [[String: Any]])
        let tunnel = try XCTUnwrap(inbounds.first { $0["type"] as? String == "tun" })
        // Larger packets make utun slow inside an extension.
        XCTAssertLessThanOrEqual(try XCTUnwrap(tunnel["mtu"] as? Int), 4064)
        engine.disconnect()
    }
}
