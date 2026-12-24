import Foundation
import Libbox
import NetworkExtension

/// Runs libbox as the device VPN. The app's engine decides what runs and hands
/// over the finished configuration; this process only hosts the core, because
/// iOS gives it about 50 MB.
final class PacketTunnelProvider: NEPacketTunnelProvider {
    private var server: LibboxCommandServer?
    private lazy var platform = TunnelPlatform(self)

    override func startTunnel(options: [String: NSObject]?) async throws {
        let paths = SharedPaths()
        let configuration: String
        if let content = options?[TunnelMessage.start] as? String {
            configuration = content
            save(content)
        } else if let saved = try? String(contentsOf: paths.lastConfiguration, encoding: .utf8) {
            // Started in Settings, without the app.
            configuration = saved
        } else {
            throw TunnelError("Open BoxPilot and connect once.")
        }

        let setup = LibboxSetupOptions()
        setup.basePath = paths.base.path
        setup.workingPath = paths.working.path
        setup.tempPath = paths.temporary.path
        setup.logMaxLines = 3000
        setup.crashReportSource = "PacketTunnel"
        setup.oomKillerEnabled = true
        var error: NSError?
        LibboxSetup(setup, &error)
        if let error { throw TunnelError("setup: \(error.localizedDescription)") }

        guard let server = LibboxNewCommandServer(platform, platform, &error) else {
            throw TunnelError("command server: \(error?.localizedDescription ?? "unknown")")
        }
        try server.start()
        self.server = server
        try run(configuration)
    }

    private func run(_ configuration: String) throws {
        guard let server else { throw TunnelError("not started") }
        do {
            try server.startOrReloadService(configuration, options: LibboxOverrideOptions())
        } catch {
            throw TunnelError("start service: \(error.localizedDescription)")
        }
    }

    /// The configuration holds credentials: readable only after the first unlock.
    private func save(_ configuration: String) {
        try? Data(configuration.utf8).write(
            to: SharedPaths().lastConfiguration,
            options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]
        )
    }

    override func stopTunnel(with reason: NEProviderStopReason) async {
        try? server?.closeService()
        server?.close()
        server = nil
        platform.reset()
    }

    /// `{"reload": "<configuration>"}` replaces the core's configuration while
    /// the tunnel stays up. The answer is empty, or says what went wrong.
    override func handleAppMessage(_ messageData: Data) async -> Data? {
        guard let message = try? JSONSerialization.jsonObject(with: messageData) as? [String: String],
              let configuration = message[TunnelMessage.reload]
        else { return Data("unknown message".utf8) }
        do {
            try run(configuration)
            save(configuration)
            return Data()
        } catch {
            return Data(error.localizedDescription.utf8)
        }
    }

    override func sleep() async {
        server?.pause()
    }

    override func wake() {
        server?.wake()
    }
}

struct TunnelError: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}
