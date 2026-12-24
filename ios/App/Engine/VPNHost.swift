import Foundation
import NetworkExtension
import os

/// Why this copy of the app cannot connect, in the user's language.
enum VPNError: LocalizedError {
    case unsigned
    case noExtension
    case denied

    var errorDescription: String? {
        switch self {
        case .unsigned: L10n.iosUnsigned
        case .noExtension: L10n.iosNoExtension
        case .denied: L10n.statusPermission
        }
    }
}

/// Starts, reloads and stops the PacketTunnel extension for the engine. The
/// engine decides what runs and when.
///
/// Only `prepare` creates the VPN configuration, which is what brings up iOS's
/// question; `startCore` never does.
final class VPNHost: PlatformHost, @unchecked Sendable {
    private static let extensionID = "io.github.billblueinnit.boxpilot.PacketTunnel"
    private static let startTimeout: TimeInterval = 30

    /// The tunnel ended without the engine asking: Settings, or another VPN.
    @MainActor var onLost: (() -> Void)?
    @MainActor private var manager: NETunnelProviderManager?
    @MainActor private var observer: NSObjectProtocol?
    @MainActor private var stopping = false

    /// The engine asks from its own threads.
    private let permitted = OSAllocatedUnfairLock(initialState: false)

    func vpnPermitted() -> Bool { permitted.withLock { $0 } }

    @MainActor var isRunning: Bool {
        guard let status = manager?.connection.status else { return false }
        return status == .connected || status == .reasserting || status == .connecting
    }

    // MARK: Permission

    /// Finds the VPN configuration, if the user allowed one before.
    @MainActor
    func load() async {
        let all = (try? await NETunnelProviderManager.loadAllFromPreferences()) ?? []
        let own = all.first {
            ($0.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier == Self.extensionID
        }
        permitted.withLock { $0 = own != nil }
        guard let own else {
            manager = nil
            return
        }
        // The loaded copy knows the state of the tunnel; keep watching one of them.
        if manager?.connection !== own.connection { observe(own) }
        manager = own
    }

    /// Creates the VPN configuration if there is none; iOS asks the user.
    @MainActor
    func prepare() async throws {
        if let problem = Self.problem() { throw problem }
        await load()
        if let manager, manager.isEnabled { return }
        let manager = manager ?? NETunnelProviderManager()
        let tunnel = NETunnelProviderProtocol()
        tunnel.providerBundleIdentifier = Self.extensionID
        // Shown in Settings. The servers are the user's business.
        tunnel.serverAddress = "BoxPilot"
        manager.protocolConfiguration = tunnel
        manager.localizedDescription = "BoxPilot"
        manager.isEnabled = true
        do {
            try await manager.saveToPreferences()
            try await manager.loadFromPreferences()
        } catch {
            throw VPNError.denied
        }
        permitted.withLock { $0 = true }
        observe(manager)
        self.manager = manager
    }

    /// iOS never shows its question to an app signed without the capability, so
    /// the app has to say so itself. Sideloaded copies often are.
    private static func problem() -> VPNError? {
        #if targetEnvironment(simulator)
        return nil
        #else
        if let plugins = Bundle.main.builtInPlugInsURL,
           !FileManager.default.fileExists(atPath: plugins.appendingPathComponent("PacketTunnel.appex").path) {
            return .noExtension
        }
        // App Store copies carry no profile and always have the capability.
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
        return providers.contains("packet-tunnel-provider") ? nil : .unsigned
        #endif
    }

    // MARK: PlatformHost

    func startCore(config: String, revision: UInt64) async throws {
        try await start(config)
    }

    func stopCore(reason: StopReason) async throws {
        // A reload replaces the configuration in the running tunnel, so nothing
        // leaks around it in between.
        if reason == .disconnect { await stop() }
    }

    @MainActor
    private func start(_ configuration: String) async throws {
        if manager == nil { await load() }
        guard let manager else { throw HostError.PermissionRequired }
        let connection = manager.connection
        if connection.status == .disconnecting {
            await wait(for: connection, upTo: 5) { $0 == .disconnected || $0 == .invalid }
        }
        stopping = false
        if connection.status == .connected || connection.status == .reasserting,
           let session = connection as? NETunnelProviderSession {
            try await reload(session, configuration)
            return
        }
        do {
            if !manager.isEnabled {
                manager.isEnabled = true
                try await manager.saveToPreferences()
                try await manager.loadFromPreferences()
            }
            try connection.startVPNTunnel(options: [TunnelMessage.start: configuration as NSString])
        } catch {
            throw HostError.Failed(detail: error.localizedDescription)
        }
        // The state changes a moment after the call; "disconnected" means failed
        // only once it had started to connect.
        await wait(for: connection, upTo: 1) { $0 != .disconnected }
        await wait(for: connection, upTo: Self.startTimeout) { $0 == .connected || $0 == .disconnected || $0 == .invalid }
        guard connection.status == .connected else {
            let detail = await lastError(of: connection) ?? "the VPN did not start"
            throw HostError.Failed(detail: detail)
        }
    }

    @MainActor
    private func reload(_ session: NETunnelProviderSession, _ configuration: String) async throws {
        let message = try JSONEncoder().encode([TunnelMessage.reload: configuration])
        let answer: Data? = try await withCheckedThrowingContinuation { continuation in
            do {
                try session.sendProviderMessage(message) { continuation.resume(returning: $0) }
            } catch {
                continuation.resume(throwing: HostError.Failed(detail: error.localizedDescription))
            }
        }
        if let answer, !answer.isEmpty {
            throw HostError.Failed(detail: String(decoding: answer, as: UTF8.self))
        }
    }

    @MainActor
    func stop() async {
        guard let connection = manager?.connection,
              connection.status != .disconnected, connection.status != .invalid
        else { return }
        stopping = true
        connection.stopVPNTunnel()
        await wait(for: connection, upTo: 5) { $0 == .disconnected || $0 == .invalid }
    }

    // MARK: State

    @MainActor
    private func observe(_ manager: NETunnelProviderManager) {
        if let observer { NotificationCenter.default.removeObserver(observer) }
        observer = NotificationCenter.default.addObserver(
            forName: .NEVPNStatusDidChange, object: manager.connection, queue: .main
        ) { [weak self] note in
            guard (note.object as? NEVPNConnection)?.status == .disconnected else { return }
            MainActor.assumeIsolated {
                guard let self else { return }
                if !self.stopping { self.onLost?() }
                self.stopping = false
            }
        }
    }

    @MainActor
    private func wait(for connection: NEVPNConnection, upTo seconds: TimeInterval, until done: (NEVPNStatus) -> Bool) async {
        let deadline = Date().addingTimeInterval(seconds)
        while !done(connection.status), Date() < deadline {
            try? await Task.sleep(for: .milliseconds(80))
        }
    }

    @MainActor
    private func lastError(of connection: NEVPNConnection) async -> String? {
        await withCheckedContinuation { continuation in
            connection.fetchLastDisconnectError { continuation.resume(returning: $0?.localizedDescription) }
        }
    }
}
