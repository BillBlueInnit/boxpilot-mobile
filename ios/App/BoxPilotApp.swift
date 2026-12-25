import SwiftUI

@main
struct BoxPilotApp: App {
    @State private var engine = EngineClient()
    @AppStorage(Preference.theme) private var theme = ThemeMode.system
    @AppStorage(Preference.accent) private var accent = Accent.brand
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(engine)
                .tint(accent.color)
                .environment(\.accent, accent.color)
                .preferredColorScheme(theme.colorScheme)
                .task { await engine.start() }
                .onChange(of: phase, initial: true) { engine.setVisible(phase == .active) }
        }
    }
}

/// The four destinations, imports and messages.
struct RootView: View {
    @Environment(EngineClient.self) private var engine
    @State private var tab = Destination.home
    @State private var adding = false
    @State private var incoming: Incoming?

    enum Destination { case home, nodes, rules, settings }

    var body: some View {
        SwiftUI.Group {
            if let failure = engine.openFailure {
                ContentUnavailableView {
                    Label(L10n.errorOpenTitle, systemImage: "externaldrive.badge.exclamationmark")
                } description: {
                    Text("\(L10n.errorStorage)\n\(failure)")
                } actions: {
                    Button(L10n.actionRetry) { Task { await engine.start() } }.buttonStyle(.borderedProminent)
                }
            } else {
                tabs
            }
        }
        .showsMessages()
        .onOpenURL { incoming = Incoming(text: $0.absoluteString) }
        .sheet(isPresented: $adding) { AddSheet { incoming = Incoming(text: $0) } }
        .sheet(item: $incoming) { ImportSheet(text: $0.text) }
    }

    private var tabs: some View {
        TabView(selection: $tab) {
            TabPage(twoPane: false) { HomePage(onAdd: add) }
                .tabItem { Label(L10n.navHome, systemImage: "house") }
                .tag(Destination.home)
            TabPage { NodesPage(onAdd: add) }
                .tabItem { Label(L10n.navNodes, systemImage: "globe.asia.australia") }
                .tag(Destination.nodes)
            TabPage { RulesPage() }
                .tabItem { Label(L10n.navRules, systemImage: "point.topleft.down.to.point.bottomright.curvepath") }
                .tag(Destination.rules)
            TabPage { SettingsPage() }
                .tabItem { Label(L10n.navSettings, systemImage: "gearshape") }
                .badge(engine.updates?.announce == true ? 1 : 0)
                .tag(Destination.settings)
        }
    }

    private func add() { adding = true }
}

/// Text to import, from a link, a file, the clipboard or the scanner.
struct Incoming: Identifiable {
    let id = UUID()
    let text: String
}
