import SwiftUI

struct SettingsPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @AppStorage(Preference.theme) private var theme = ThemeMode.system

    var body: some View {
        List {
            if let settings = engine.settings {
                Section {
                    Toggle(L10n.setOnLaunch, isOn: Binding(settings.connectOnLaunch) { on in
                        engine.run { try $0.updateSettings(patch: SettingsPatch(connectOnLaunch: on)) }
                    })
                } header: {
                    Text(L10n.setConnection)
                } footer: {
                    // iOS suspends the app; only the tunnel keeps running.
                    if !engine.capabilities.backgroundEngine { Text(L10n.iosBackground) }
                }
                Section(L10n.setGroupNetwork) {
                    LinkRow(title: L10n.setNetwork, detail: network(settings), symbol: "network") { open(.network) }.marked(when: .network)
                    LinkRow(title: L10n.setTests, detail: Times.interval(settings.testIntervalMin), symbol: "speedometer") { open(.tests) }.marked(when: .tests)
                    LinkRow(title: L10n.setSourcesPage, symbol: "icloud.and.arrow.down") { open(.sources) }.marked(when: .sources)
                }
            }
            Section {
                LinkRow(title: L10n.setAppearance, detail: theme.label, symbol: "paintpalette") { open(.appearance) }.marked(when: .appearance)
                LinkRow(
                    title: L10n.setData,
                    detail: [L10n.setBackup, L10n.setRestore, L10n.actionReset].joined(separator: " · "),
                    symbol: "externaldrive"
                ) { open(.data) }.marked(when: .data)
                LinkRow(title: L10n.updTitle, detail: updates, symbol: "arrow.down.app") { open(.updates) }.marked(when: .updates)
                LinkRow(title: L10n.setAbout, symbol: "info.circle") { open(.about) }.marked(when: .about)
            }
        }
        .navigationTitle(L10n.navSettings)
    }

    private var updates: String? {
        guard let info = engine.updates else { return nil }
        return info.available.map { L10n.updAvailable($0.version) } ?? L10n.updCurrent(info.current)
    }

    private func network(_ settings: EngineSettings) -> String {
        let server = settings.dnsRemote.components(separatedBy: "://").last?.components(separatedBy: "/").first
        return [server, settings.ipv6 ? "IPv6" : nil, settings.fakeIp ? "FakeIP" : nil].compactMap { $0 }.joined(separator: " · ")
    }
}

/// A value edited in a dialog; the engine checks it before it is kept.
private struct ValueRow: View {
    let title: String
    let value: String
    var detail: String?
    var keyboard: UIKeyboardType = .URL
    let patch: (String) -> SettingsPatch

    @Environment(EngineClient.self) private var engine
    @State private var editing = false
    @State private var text = ""

    var body: some View {
        LinkRow(title: title, detail: value.isEmpty ? detail ?? L10n.labelNone : value) {
            text = value
            editing = true
        }
        .alert(title, isPresented: $editing) {
            TextField(title, text: $text)
                .keyboardType(keyboard)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionSave) {
                let change = patch(text.trimmingCharacters(in: .whitespacesAndNewlines))
                engine.run { try $0.updateSettings(patch: change) }
            }
        } message: {
            if let detail { Text(detail) }
        }
    }
}

/// A page of engine settings. Every control sends its change at once.
private struct SettingsForm<Content: View>: View {
    let title: String
    @ViewBuilder let content: (EngineSettings, @escaping (SettingsPatch) -> Void) -> Content

    @Environment(EngineClient.self) private var engine

    var body: some View {
        Form {
            if let settings = engine.settings {
                content(settings) { patch in engine.run { try $0.updateSettings(patch: patch) } }
            }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// A few common values and the current one.
private func choices<T: Hashable & Comparable>(_ common: [T], _ current: T) -> [T] {
    Set(common + [current]).sorted()
}

struct NetworkSettingsPage: View {
    @Environment(EngineClient.self) private var engine

    var body: some View {
        SettingsForm(title: L10n.setNetwork) { settings, save in
            Section("DNS") {
                ValueRow(title: L10n.setDnsRemote, value: settings.dnsRemote, detail: L10n.setDnsRemoteDesc) { SettingsPatch(dnsRemote: $0) }
                ValueRow(title: L10n.setDnsDirect, value: settings.dnsDirect, detail: L10n.setDnsDirectDesc) { SettingsPatch(dnsDirect: $0) }
                Toggle(isOn: Binding(settings.fakeIp) { save(SettingsPatch(fakeIp: $0)) }) {
                    RowText(title: L10n.setFakeIp, detail: L10n.setFakeIpDesc)
                }
            }
            Section(L10n.setGroupNetwork) {
                Toggle(isOn: Binding(settings.ipv6) { save(SettingsPatch(ipv6: $0)) }) {
                    RowText(title: L10n.setIpv6, detail: L10n.setIpv6Desc)
                }
                Toggle(isOn: Binding(settings.proxyUdp) { save(SettingsPatch(proxyUdp: $0)) }) {
                    RowText(title: L10n.setUdp, detail: L10n.setUdpDesc)
                }
                Toggle(isOn: Binding(settings.blockQuic) { save(SettingsPatch(blockQuic: $0)) }) {
                    RowText(title: L10n.setQuic, detail: L10n.setQuicDesc)
                }
                Toggle(isOn: Binding(settings.allowLan) { save(SettingsPatch(allowLan: $0)) }) {
                    RowText(title: L10n.setLan, detail: L10n.setLanDesc(settings.mixedPort))
                }
            }
            Section(L10n.subAdvanced) {
                // Out of range becomes 0, which the engine refuses with a reason.
                ValueRow(title: L10n.setPort, value: String(settings.mixedPort), keyboard: .numberPad) {
                    SettingsPatch(mixedPort: UInt16($0) ?? 0)
                }
                if engine.capabilities.chooseStack {
                    Picker(L10n.setStack, selection: Binding(settings.tunStack) { save(SettingsPatch(tunStack: $0)) }) {
                        Text("Mixed").tag(TunStack.mixed)
                        Text("System").tag(TunStack.system)
                        Text("gVisor").tag(TunStack.gvisor)
                    }
                }
                Picker(L10n.setMtu, selection: Binding(settings.tunMtu) { save(SettingsPatch(tunMtu: $0)) }) {
                    ForEach(choices([1280, 1500, 4064], settings.tunMtu), id: \.self) { Text(String($0)).tag($0) }
                }
            }
            Section(L10n.setLogging) {
                Toggle(L10n.setRecordLogs, isOn: Binding(settings.recordLogs) { save(SettingsPatch(recordLogs: $0)) })
                Picker(L10n.logsLevel, selection: Binding(settings.logLevel) { save(SettingsPatch(logLevel: $0)) }) {
                    ForEach(LogLevel.allCases, id: \.self) { Text($0.label).tag($0) }
                }
                .disabled(!settings.recordLogs)
            }
        }
    }
}

struct TestSettingsPage: View {
    var body: some View {
        SettingsForm(title: L10n.setTests) { settings, save in
            Section {
                Toggle(isOn: Binding(settings.autoTestNodes) { save(SettingsPatch(autoTestNodes: $0)) }) {
                    RowText(title: L10n.setAutoTest, detail: L10n.setAutoTestDesc)
                }
                Picker(L10n.setTestInterval, selection: Binding(settings.testIntervalMin) { save(SettingsPatch(testIntervalMin: $0)) }) {
                    ForEach(choices([5, 10, 30, 60, 180], settings.testIntervalMin), id: \.self) { Text(Times.interval($0)).tag($0) }
                }
                ValueRow(title: L10n.setTestUrl, value: settings.testUrl) { SettingsPatch(testUrl: $0) }
            }
        }
    }
}

/// Where subscriptions and rule-sets come from, and how they are fetched.
struct SourceSettingsPage: View {
    var body: some View {
        SettingsForm(title: L10n.setSourcesPage) { settings, save in
            Section(L10n.setSubscriptions) {
                Picker(L10n.subInterval, selection: Binding(settings.subscriptionIntervalMin) { save(SettingsPatch(subscriptionIntervalMin: $0)) }) {
                    ForEach(choices([60, 180, 360, 720, 1440], settings.subscriptionIntervalMin), id: \.self) {
                        Text(Times.interval($0)).tag($0)
                    }
                }
                ValueRow(title: L10n.subUserAgent, value: settings.subscriptionUserAgent) { SettingsPatch(subscriptionUserAgent: $0) }
                Picker(L10n.setSubTimeout, selection: Binding(settings.subscriptionTimeoutSecs) { save(SettingsPatch(subscriptionTimeoutSecs: $0)) }) {
                    ForEach(choices([15, 30, 60, 120], settings.subscriptionTimeoutSecs), id: \.self) { Text("\($0) s").tag($0) }
                }
            }
            Section(L10n.rulesSets) {
                Toggle(L10n.setSourcesProxy, isOn: Binding(settings.ruleSetsViaProxy) { save(SettingsPatch(ruleSetsViaProxy: $0)) })
                ValueRow(title: L10n.setGithubMirror, value: settings.githubMirror) { SettingsPatch(githubMirror: $0) }
                ValueRow(title: L10n.setGeosite, value: settings.geositeUrl) { SettingsPatch(geositeUrl: $0) }
                ValueRow(title: L10n.setGeoip, value: settings.geoipUrl) { SettingsPatch(geoipUrl: $0) }
            }
        }
    }
}

struct AppearancePage: View {
    @AppStorage(Preference.theme) private var theme = ThemeMode.system
    @AppStorage(Preference.accent) private var accent = Accent.brand
    @Environment(\.openURL) private var openURL

    var body: some View {
        Form {
            Section {
                Picker(L10n.setTheme, selection: $theme) { ForEach(ThemeMode.allCases) { Text($0.label).tag($0) } }
                Picker(L10n.setColor, selection: $accent) { ForEach(Accent.allCases) { Text($0.label).tag($0) } }
                // iOS keeps the language of each app in Settings.
                LinkRow(title: L10n.setLanguage, value: language) {
                    if let settings = URL(string: UIApplication.openSettingsURLString) { openURL(settings) }
                }
            }
        }
        .navigationTitle(L10n.setAppearance)
        .navigationBarTitleDisplayMode(.inline)
    }

    private var language: String {
        let code = Bundle.main.preferredLocalizations.first ?? "en"
        return Locale(identifier: code).localizedString(forIdentifier: code) ?? code
    }
}
