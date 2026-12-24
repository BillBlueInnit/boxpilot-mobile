import Foundation
import Observation
import UIKit

/// Traffic of the current connection, one sample a second, oldest first.
struct Traffic: Equatable {
    static let history = 60

    var samples: [TrafficSample] = []
    var upTotal: UInt64 = 0
    var downTotal: UInt64 = 0

    var up: UInt64 { samples.last?.up ?? 0 }
    var down: UInt64 { samples.last?.down ?? 0 }
}

/// One short message for the bottom of the screen.
struct Message: Equatable, Identifiable {
    let id = UUID()
    let text: String
    let isError: Bool
}

/// The process-wide owner of the Rust engine. The engine holds the state; this
/// class mirrors it for SwiftUI and reads a snapshot only when the engine says
/// it changed. Nothing here decides anything about the network.
@MainActor
@Observable
final class EngineClient {
    /// `nil` until the engine opened.
    private(set) var overview: Overview?
    private(set) var settings: EngineSettings?
    private(set) var catalog: NodeCatalog?
    private(set) var nodesByKey: [String: NodeInfo] = [:]
    private(set) var metrics: [String: NodeMetric] = [:]
    private(set) var groups: [GroupInfo] = []
    private(set) var subscriptions: [SubscriptionInfo]?
    private(set) var routing: RoutingOverview?
    private(set) var traffic = Traffic()
    private(set) var capabilities = Capabilities(matchApps: false, backgroundEngine: false, chooseStack: false)

    /// Grow with every change, for pages that read their list themselves.
    private(set) var routingRevision = 0
    private(set) var logRevision = 0

    /// Why the engine could not open, if it could not.
    private(set) var openFailure: String?
    var message: Message?

    @ObservationIgnored private var engine: BoxPilot?
    @ObservationIgnored private var waiting: [CheckedContinuation<BoxPilot, Never>] = []
    @ObservationIgnored private var pending: Set<Change> = []
    @ObservationIgnored private var refreshing: Task<Void, Never>?
    @ObservationIgnored private var metricsRevision: UInt64 = 0
    @ObservationIgnored private var visible = false
    @ObservationIgnored private let vpn = VPNHost()

    // MARK: Lifecycle

    func start() async {
        guard engine == nil else { return }
        openFailure = nil
        await vpn.load()
        vpn.onLost = { [weak self] in self?.tunnelLost() }
        let options = OpenOptions(
            dataDir: SharedPaths().data.path,
            coreVersion: Bundle.main.object(forInfoDictionaryKey: "BoxPilotCoreVersion") as? String ?? "",
            platform: .ios
        )
        let listener = Listener(self)
        let vpn = self.vpn
        do {
            let opened = try await Task.detached(priority: .userInitiated) {
                try BoxPilot.open(options: options, host: vpn, listener: listener)
            }.value
            engine = opened
            opened.setVisible(visible: visible)
            capabilities = opened.capabilities()
            waiting.forEach { $0.resume(returning: opened) }
            waiting = []
            changed([.status, .settings, .subscriptions, .nodes, .groups, .metrics, .routing, .logs])
            adoptTunnel(opened)
        } catch {
            openFailure = describe(error)
        }
    }

    /// The tunnel outlives the app. A running one is taken over; one that ended
    /// meanwhile is not started again behind the user's back.
    private func adoptTunnel(_ engine: BoxPilot) {
        let running = vpn.isRunning
        Task.detached {
            if running { _ = engine.resume(alwaysOn: true) } else { engine.disconnect() }
        }
    }

    /// Closes the engine and opens it again on the files as they are then: after
    /// a reset, or with a staged restore.
    func reopen(_ before: @escaping @Sendable (BoxPilot) -> Void = { _ in }) async {
        if let old = engine {
            engine = nil
            await Task.detached {
                before(old)
                old.shutdown()
            }.value
        }
        await vpn.stop()
        metrics = [:]
        metricsRevision = 0
        traffic = Traffic()
        await start()
    }

    /// The app came on screen or left it. iOS suspends it in the background, so
    /// everything is read again on the way back.
    func setVisible(_ value: Bool) {
        visible = value
        guard let engine else { return }
        Task.detached { engine.setVisible(visible: value) }
        guard value else { return }
        Task {
            await vpn.load()
            changed([.status, .groups, .metrics, .subscriptions])
            if let history = try? await call({ $0.traffic() }) {
                traffic = Traffic(
                    samples: Array(history.samples.suffix(Traffic.history)),
                    upTotal: history.upTotal,
                    downTotal: history.downTotal
                )
            }
        }
    }

    // MARK: Calls

    /// Runs a call off the main thread, once the engine is open.
    func call<T>(_ body: @escaping @Sendable (BoxPilot) async throws -> T) async throws -> T {
        let engine = await ready()
        return try await Task.detached(priority: .userInitiated) { try await body(engine) }.value
    }

    private func ready() async -> BoxPilot {
        if let engine { return engine }
        return await withCheckedContinuation { waiting.append($0) }
    }

    /// The result, or `nil` after the reason was shown.
    @discardableResult
    func attempt<T>(_ body: @escaping @Sendable (BoxPilot) async throws -> T) async -> T? {
        do {
            return try await call(body)
        } catch {
            show(describe(error), isError: true)
            return nil
        }
    }

    /// For taps: starts a call and shows a refusal in the user's language.
    func run(_ body: @escaping @Sendable (BoxPilot) async throws -> Void) {
        Task { await attempt(body) }
    }

    func show(_ text: String, isError: Bool = false) {
        message = Message(text: text, isError: isError)
        UIAccessibility.post(notification: .announcement, argument: text)
    }

    // MARK: Connection

    /// Connects, asking for the VPN permission first when it is missing. Only a
    /// tap calls this: the system's question must not come out of nowhere.
    func connect() async {
        do {
            try await vpn.prepare()
        } catch {
            show(error.localizedDescription, isError: true)
            return
        }
        await attempt { try $0.connect() }
    }

    func disconnect() {
        run { $0.disconnect() }
    }

    private func tunnelLost() {
        guard let engine else { return }
        Task.detached { engine.tunnelLost(reason: "vpn_revoked") }
    }

    // MARK: Mirroring

    fileprivate func changed(_ changes: [Change]) {
        pending.formUnion(changes)
        guard refreshing == nil else { return }
        // Changes that arrive during a read are collected for the next one.
        refreshing = Task {
            while !pending.isEmpty, let engine {
                let batch = pending
                pending = []
                await refresh(batch, from: engine)
            }
            refreshing = nil
        }
    }

    private struct Snapshot: @unchecked Sendable {
        var overview: Overview?
        var settings: EngineSettings?
        var catalog: NodeCatalog?
        var metrics: NodeMetrics?
        var groups: [GroupInfo]?
        var subscriptions: [SubscriptionInfo]?
        var routing: RoutingOverview?
    }

    private func refresh(_ batch: Set<Change>, from engine: BoxPilot) async {
        let since = metricsRevision
        let snapshot = await Task.detached(priority: .userInitiated) {
            var new = Snapshot()
            if batch.contains(.status) { new.overview = engine.overview() }
            if batch.contains(.settings) { new.settings = engine.settings() }
            // Regions belong to the catalog but are measured.
            if batch.contains(.nodes) || batch.contains(.metrics) { new.catalog = engine.nodeCatalog() }
            if batch.contains(.metrics) { new.metrics = engine.nodeMetrics(revision: since) }
            if batch.contains(.groups) { new.groups = engine.groups() }
            if batch.contains(.subscriptions) { new.subscriptions = engine.subscriptions() }
            if batch.contains(.routing) { new.routing = engine.routing() }
            return new
        }.value

        // Equal values are not assigned: every assignment redraws its readers.
        if let value = snapshot.overview, value != overview { overview = value }
        if let value = snapshot.settings, value != settings { settings = value }
        if let value = snapshot.catalog, value != catalog {
            catalog = value
            nodesByKey = Dictionary(value.nodes.map { ($0.key, $0) }, uniquingKeysWith: { first, _ in first })
        }
        if let value = snapshot.metrics {
            metricsRevision = value.revision
            var next = value.full ? [:] : metrics
            for metric in value.changed { next[metric.key] = metric }
            if next != metrics { metrics = next }
        }
        if let value = snapshot.groups, value != groups { groups = value }
        if let value = snapshot.subscriptions, value != subscriptions { subscriptions = value }
        if let value = snapshot.routing, value != routing { routing = value }
        if batch.contains(.routing) { routingRevision += 1 }
        if batch.contains(.logs) { logRevision += 1 }
    }

    fileprivate func received(_ sample: TrafficSample, up: UInt64, down: UInt64) {
        var next = traffic
        next.samples.append(sample)
        if next.samples.count > Traffic.history { next.samples.removeFirst() }
        next.upTotal = up
        next.downTotal = down
        traffic = next
    }

    fileprivate func received(_ notice: Notice) {
        guard let text = describe(notice) else { return }
        show(text, isError: notice.level == .error || notice.level == .warning)
    }

    /// Called from the engine's threads.
    private final class Listener: EngineListener, @unchecked Sendable {
        private weak var client: EngineClient?

        init(_ client: EngineClient) {
            self.client = client
        }

        func onChanges(changes: [Change]) {
            Task { @MainActor [weak client] in client?.changed(changes) }
        }

        func onTraffic(sample: TrafficSample, upTotal: UInt64, downTotal: UInt64) {
            Task { @MainActor [weak client] in client?.received(sample, up: upTotal, down: downTotal) }
        }

        func onNotice(notice: Notice) {
            Task { @MainActor [weak client] in client?.received(notice) }
        }
    }
}
