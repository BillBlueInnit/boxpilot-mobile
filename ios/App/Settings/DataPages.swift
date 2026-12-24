import SwiftUI
import UniformTypeIdentifiers

/// A backup on its way to the Files app.
private struct BackupFile: FileDocument {
    static let readableContentTypes: [UTType] = [.json]
    let data: Data

    init(data: Data) {
        self.data = data
    }

    init(configuration: ReadConfiguration) throws {
        data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

struct DataPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @State private var warning = false
    @State private var backup: BackupFile?
    @State private var choosing = false
    @State private var restoring: Data?
    @State private var resetting = false
    @State private var scope = ResetScope(settings: false, subscriptions: false, ruleSets: false, caches: false)

    var body: some View {
        List {
            Section {
                LinkRow(title: L10n.setBackup, detail: L10n.setBackupDesc, symbol: "square.and.arrow.up") { warning = true }
                LinkRow(title: L10n.setRestore, detail: L10n.setRestoreDesc, symbol: "square.and.arrow.down") { choosing = true }
                LinkRow(title: L10n.setConfig, symbol: "doc.text") { open(.configuration) }
            }
            Section {
                Toggle(L10n.setResetSettings, isOn: $scope.settings)
                Toggle(L10n.setResetSubscriptions, isOn: $scope.subscriptions)
                Toggle(L10n.setResetRuleSets, isOn: $scope.ruleSets)
                Toggle(L10n.setResetCaches, isOn: $scope.caches)
                Button(L10n.actionReset, role: .destructive) { resetting = true }
                    .disabled(!scope.settings && !scope.subscriptions && !scope.ruleSets && !scope.caches)
            } header: {
                Text(L10n.setReset)
            } footer: {
                Text(L10n.setResetDesc)
            }
        }
        .navigationTitle(L10n.setData)
        .navigationBarTitleDisplayMode(.inline)
        .alert(L10n.setBackup, isPresented: $warning) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionContinue) { Task { backup = await engine.attempt { try $0.exportBackup() }.map { BackupFile(data: $0) } } }
        } message: {
            Text(L10n.setBackupWarning)
        }
        .fileExporter(
            isPresented: Binding(isPresent: $backup),
            document: backup,
            contentType: .json,
            defaultFilename: "BoxPilot-\(Date().formatted(.iso8601.year().month().day()))"
        ) { result in
            if case .success = result { engine.show(L10n.setBackupDone) }
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.json]) { result in
            guard case let .success(file) = result else { return }
            let isScoped = file.startAccessingSecurityScopedResource()
            defer { if isScoped { file.stopAccessingSecurityScopedResource() } }
            restoring = try? Data(contentsOf: file)
            if restoring == nil { engine.show(L10n.errorBackup, isError: true) }
        }
        .alert(L10n.setRestoreTitle, isPresented: Binding(isPresent: $restoring), presenting: restoring) { data in
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.setRestore, role: .destructive) { restore(data) }
        } message: { _ in
            Text(L10n.setRestoreBody)
        }
        .alert(L10n.setResetTitle, isPresented: $resetting) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionReset, role: .destructive, action: reset)
        } message: {
            Text(L10n.setResetBody)
        }
    }

    private func restore(_ data: Data) {
        Task {
            // Checked completely first; applied while the engine opens again.
            guard await engine.attempt({ try $0.stageRestore(backup: data) }) != nil else { return }
            await engine.reopen()
            engine.show(L10n.setRestoreDone)
        }
    }

    private func reset() {
        let wanted = scope
        Task {
            await engine.reopen { $0.reset(scope: wanted) }
            scope = ResetScope(settings: false, subscriptions: false, ruleSets: false, caches: false)
            engine.show(L10n.setResetDone)
        }
    }
}

/// The configuration the core receives, for checking and bug reports.
struct ConfigurationPage: View {
    @Environment(EngineClient.self) private var engine
    @State private var parts: [String] = []

    var body: some View {
        ScrollView([.vertical, .horizontal]) {
            // One text of a few thousand lines cannot be laid out at once.
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(Array(parts.enumerated()), id: \.offset) { Text($0.element).font(.caption.monospaced()).textSelection(.enabled) }
            }
            .padding(Space.lg)
        }
        .safeAreaInset(edge: .top) {
            Text(L10n.setConfigWarning)
                .font(.footnote)
                .foregroundStyle(Color.signalPoor)
                .frame(maxWidth: .infinity)
                .padding(Space.sm)
                .background(.bar)
        }
        .navigationTitle(L10n.setConfig)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            let text = (try? await engine.call { $0.previewConfig() }) ?? ""
            let lines = text.components(separatedBy: "\n")
            parts = stride(from: 0, to: lines.count, by: 100).map { lines[$0 ..< min($0 + 100, lines.count)].joined(separator: "\n") }
        }
    }
}

struct AboutPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @Environment(\.openURL) private var openURL

    var body: some View {
        List {
            Section {
                LabeledContent(L10n.setVersion, value: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                LabeledContent(L10n.setCoreVersion, value: engine.overview?.coreVersion ?? "")
            } header: {
                VStack(spacing: Space.md) {
                    Plane().fill(.tint).frame(width: 56, height: 56).accessibilityHidden(true)
                    Text(L10n.appName).font(.title2.weight(.semibold)).foregroundStyle(.primary).textCase(nil)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, Space.lg)
            }
            Section {
                LinkRow(title: L10n.setSourceCode, symbol: "chevron.left.forwardslash.chevron.right") {
                    if let page = URL(string: "https://github.com/BillBlueInnit/boxpilot-mobile") { openURL(page) }
                }
                LinkRow(title: L10n.setLicenses, symbol: "checkmark.seal") { open(.licenses) }
            }
        }
        .navigationTitle(L10n.setAbout)
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// `shared/licenses/licenses.json`, written by scripts/gen-licenses.py.
struct LicenseList: Decodable {
    struct Component: Decodable, Identifiable {
        let name: String
        let version: String?
        let license: String
        let url: String?
        let text: Int?
        /// The platform a component belongs to, if not to both.
        let only: String?
        var id: String { "\(name) \(version ?? "")" }
    }

    let components: [Component]
    let texts: [String]

    static func load() throws -> LicenseList {
        guard let file = Bundle.main.url(forResource: "licenses", withExtension: "json") else { throw CocoaError(.fileNoSuchFile) }
        return try JSONDecoder().decode(LicenseList.self, from: Data(contentsOf: file))
    }
}

struct LicensesPage: View {
    @Environment(\.openURL) private var openURL
    @State private var list: LicenseList?
    @State private var shown: LicenseList.Component?

    var body: some View {
        List {
            ForEach((list?.components ?? []).filter { $0.only != "android" }) { item in
                LinkRow(title: item.name, detail: [item.version, item.license].compactMap { $0 }.joined(separator: " · ")) {
                    if item.text != nil { shown = item } else if let page = item.url.flatMap(URL.init(string:)) { openURL(page) }
                }
            }
        }
        .navigationTitle(L10n.setLicenses)
        .navigationBarTitleDisplayMode(.inline)
        .task { list = await Task.detached { try? LicenseList.load() }.value }
        .sheet(item: $shown) { item in
            NavigationStack {
                ScrollView {
                    Text(item.text.flatMap { list?.texts[$0] } ?? "").font(.caption.monospaced()).padding(Space.lg)
                }
                .navigationTitle(item.name)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.actionDone) { shown = nil } } }
            }
        }
    }
}
