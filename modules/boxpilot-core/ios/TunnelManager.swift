import Foundation
import NetworkExtension

/// Starts, reloads and stops the PacketTunnel extension, where sing-box runs.
/// The engine reads logs through the core's Clash API, so the app itself does
/// not link libbox.
///
/// Only `prepare` (the user tapping Connect) creates the VPN configuration, which
/// is what brings up iOS's permission prompt; `start` never does.
final class TunnelManager {
    static let shared = TunnelManager()
    static let tunnelBundleId = "io.github.billblueinnit.boxpilot.PacketTunnel"

    /// Reloads stop and start the core back to back; the tunnel stays up in between.
    private static let stopGrace: TimeInterval = 1.5

    /// The tunnel stopped without the engine asking (Settings, another VPN).
    var onStopped: ((String) -> Void)?

    private var manager: NETunnelProviderManager?
    private var statusObserver: NSObjectProtocol?
    private var pendingStop: DispatchWorkItem?
    private var stopRequested = false

    /// Whether the VPN configuration exists, i.e. the user allowed it before.
    @MainActor
    func isReady() async -> Bool {
        (try? await loadManager()) != nil
    }

    /// Whether a tunnel is up (it can outlive the app).
    @MainActor
    func isConnected() async -> Bool {
        let status = (try? await loadManager())?.connection.status
        return status == .connected || status == .reasserting
    }

    @MainActor
    private func loadManager() async throws -> NETunnelProviderManager? {
        let managers = try await NETunnelProviderManager.loadAllFromPreferences()
        let found = managers.first {
            ($0.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier == Self.tunnelBundleId
        }
        if let found {
            manager = found
            observe(found)
        }
        return found
    }

    /// Why this copy of the app cannot use VPN at all, if it cannot:
    /// `no_extension` (the PacketTunnel extension was stripped from the bundle)
    /// or `unsigned` (signed without the Network Extension capability). iOS
    /// then refuses to add a VPN configuration and never shows its prompt, so
    /// the app has to say why itself.
    static func problem() -> String? {
        #if targetEnvironment(simulator)
        // The simulator has no PacketTunnel extension; don't show the sideloading warning there.
        return nil
        #else
        let fm = FileManager.default
        if let plugins = Bundle.main.builtInPlugInsURL,
           !fm.fileExists(atPath: plugins.appendingPathComponent("PacketTunnel.appex").path)
        {
            return "no_extension"
        }
        // Development and sideloaded copies carry their provisioning profile;
        // App Store copies do not, and are signed by Apple with the capability.
        guard let url = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision"),
              let data = try? Data(contentsOf: url),
              let start = data.range(of: Data("<?xml".utf8)),
              let end = data.range(of: Data("</plist>".utf8)),
              let plist = try? PropertyListSerialization.propertyList(
                  from: data.subdata(in: start.lowerBound ..< end.upperBound), format: nil
              ) as? [String: Any],
              let entitlements = plist["Entitlements"] as? [String: Any]
        else { return nil }
        let providers = entitlements["com.apple.developer.networking.networkextension"] as? [String] ?? []
        return providers.contains("packet-tunnel-provider") ? nil : "unsigned"
        #endif
    }

    /// Creates the VPN configuration if needed; iOS asks the user to allow it.
    /// Returns `ok`, or why not: `reason` is `unsigned`, `no_extension` or
    /// `denied` (the user said no, or iOS refused), with iOS's own words in `detail`.
    @MainActor
    func prepare() async -> [String: Any] {
        if let problem = Self.problem() {
            return ["ok": false, "reason": problem]
        }
        do {
            let existing = try await loadManager()
            let manager = existing ?? NETunnelProviderManager()
            let proto = (manager.protocolConfiguration as? NETunnelProviderProtocol) ?? NETunnelProviderProtocol()
            proto.providerBundleIdentifier = Self.tunnelBundleId
            proto.serverAddress = "BoxPilot"
            manager.protocolConfiguration = proto
            manager.localizedDescription = "BoxPilot"
            if existing == nil || !manager.isEnabled {
                manager.isEnabled = true
                try await manager.saveToPreferences()
                try await manager.loadFromPreferences()
            }
            self.manager = manager
            observe(manager)
            return ["ok": true]
        } catch {
            NSLog("BoxPilot: VPN configuration: %@", error.localizedDescription)
            return ["ok": false, "reason": "denied", "detail": error.localizedDescription]
        }
    }

    // MARK: Start / stop

    /// Starts the tunnel, or reloads it in place. Returns "" or the error.
    @MainActor
    func start(_ config: String) async -> String {
        pendingStop?.cancel()
        pendingStop = nil
        stopRequested = false
        guard let manager = try? await loadManager() else {
            return "VPN permission is required"
        }
        if !manager.isEnabled {
            manager.isEnabled = true
            try? await manager.saveToPreferences()
        }
        let connection = manager.connection
        // If a previous stop is still winding down, let it reach .disconnected first
        // so startVPNTunnel is never called on a .disconnecting session.
        if connection.status == .disconnecting {
            let stopDeadline = Date().addingTimeInterval(5)
            while connection.status == .disconnecting && Date() < stopDeadline {
                try? await Task.sleep(nanoseconds: 80_000_000)
            }
        }
        if connection.status == .connected || connection.status == .reasserting,
           let session = connection as? NETunnelProviderSession
        {
            return await reload(session, config)
        }
        do {
            try connection.startVPNTunnel(options: ["configContent": config as NSString])
        } catch {
            return error.localizedDescription
        }
        return await waitForConnection(connection)
    }

    private func reload(_ session: NETunnelProviderSession, _ config: String) async -> String {
        guard let message = try? JSONSerialization.data(withJSONObject: ["reload": config]) else {
            return "could not encode the configuration"
        }
        return await withCheckedContinuation { continuation in
            do {
                try session.sendProviderMessage(message) { reply in
                    continuation.resume(returning: reply.flatMap { String(data: $0, encoding: .utf8) } ?? "")
                }
            } catch {
                continuation.resume(returning: error.localizedDescription)
            }
        }
    }

    private func waitForConnection(_ connection: NEVPNConnection) async -> String {
        let startedAt = Date()
        let deadline = startedAt.addingTimeInterval(30)
        var sawConnecting = false
        while Date() < deadline {
            switch connection.status {
            case .connected:
                return ""
            case .connecting, .reasserting:
                sawConnecting = true
                try? await Task.sleep(nanoseconds: 120_000_000)
            case .disconnected, .invalid:
                // startVPNTunnel transitions asynchronously from .disconnected -> .connecting;
                // allow a brief window on initial launch unless it already entered .connecting.
                if !sawConnecting && Date().timeIntervalSince(startedAt) < 0.6 {
                    try? await Task.sleep(nanoseconds: 80_000_000)
                    continue
                }
                if let error = try? await lastError(connection) { return error }
                return "the VPN did not start"
            default:
                try? await Task.sleep(nanoseconds: 120_000_000)
            }
        }
        return "the VPN did not start in time"
    }

    private func lastError(_ connection: NEVPNConnection) async throws -> String? {
        try await withCheckedThrowingContinuation { continuation in
            connection.fetchLastDisconnectError { error in
                continuation.resume(returning: error?.localizedDescription)
            }
        }
    }

    /// Stops the tunnel. Reloads pass `immediate: false` so the tunnel stays up across
    /// stop -> start; user disconnects pass `immediate: true` and wait until disconnected.
    @MainActor
    func stop(immediate: Bool = false) async {
        pendingStop?.cancel()
        pendingStop = nil
        if !immediate {
            let work = DispatchWorkItem { [weak self] in
                guard let self else { return }
                self.pendingStop = nil
                self.stopRequested = true
                self.manager?.connection.stopVPNTunnel()
            }
            pendingStop = work
            DispatchQueue.main.asyncAfter(deadline: .now() + Self.stopGrace, execute: work)
            return
        }
        guard let connection = manager?.connection,
              connection.status != .disconnected && connection.status != .invalid
        else { return }
        stopRequested = true
        connection.stopVPNTunnel()
        let deadline = Date().addingTimeInterval(5)
        while connection.status != .disconnected && connection.status != .invalid && Date() < deadline {
            try? await Task.sleep(nanoseconds: 80_000_000)
        }
    }

    private func observe(_ manager: NETunnelProviderManager) {
        if let statusObserver { NotificationCenter.default.removeObserver(statusObserver) }
        statusObserver = NotificationCenter.default.addObserver(
            forName: .NEVPNStatusDidChange, object: manager.connection, queue: .main
        ) { [weak self] _ in
            guard let self else { return }
            if manager.connection.status == .disconnected {
                if !self.stopRequested && self.pendingStop == nil {
                    // Turned off in Settings, by another VPN, or the extension ended.
                    self.onStopped?("the VPN was turned off")
                }
                self.stopRequested = false
            }
        }
    }
}

/// The App Group container the app shares with the extension.
struct AppPaths {
    static let group = "group.io.github.billblueinnit.boxpilot"

    let group: URL

    /// The engine's data folder: settings, subscriptions and rule-sets, readable by the extension.
    var data: URL { group.appendingPathComponent("BoxPilot", isDirectory: true) }

    init() {
        group = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: Self.group)
            ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: data, withIntermediateDirectories: true)
    }
}
