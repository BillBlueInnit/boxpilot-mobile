import Foundation

/// The App Group container the app and the tunnel share. The engine's data has
/// lived in its BoxPilot folder since version 1.
struct SharedPaths {
    static let group = "group.io.github.billblueinnit.boxpilot"

    let base: URL
    var data: URL { base.appendingPathComponent("BoxPilot", isDirectory: true) }
    var working: URL { base.appendingPathComponent("core", isDirectory: true) }
    var temporary: URL { base.appendingPathComponent("tmp", isDirectory: true) }

    /// What the tunnel last ran, for a start by the system without the app.
    var lastConfiguration: URL { base.appendingPathComponent("tunnel-config.json") }

    init() {
        let files = FileManager.default
        // A copy signed without the group still opens; it just cannot connect.
        base = files.containerURL(forSecurityApplicationGroupIdentifier: Self.group)
            ?? files.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        for folder in [data, working, temporary] {
            try? files.createDirectory(at: folder, withIntermediateDirectories: true)
        }
    }
}

/// What the app asks of a running tunnel.
enum TunnelMessage {
    static let start = "configContent"
    static let reload = "reload"
}
