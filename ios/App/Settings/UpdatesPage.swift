import SwiftUI

/// iOS does not let an app install another version of itself, so this page
/// tells about one and leads to it.
struct UpdatesPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.openURL) private var openURL

    var body: some View {
        List {
            if let info = engine.updates {
                Section {
                    RowText(
                        title: info.available.map { L10n.updAvailable($0.version) } ?? L10n.updLatest,
                        detail: [L10n.updCurrent(info.current), L10n.updChecked(Times.relative(info.lastCheck))].joined(separator: "\n")
                    )
                    if info.available == nil {
                        Button(info.checking ? L10n.updChecking : L10n.updCheck, action: check).disabled(info.checking)
                    }
                }
                if let newer = info.available {
                    Section(L10n.updChanges) {
                        ForEach(newer.changes, id: \.self) { Text($0).font(.subheadline) }
                        LinkRow(title: L10n.updPage, symbol: "arrow.up.right.square") {
                            if let page = URL(string: newer.page) { openURL(page) }
                        }
                    }
                }
                Section {
                    Toggle(L10n.updAuto, isOn: Binding(info.automatic) { on in
                        engine.run { try $0.setAutomaticUpdates(on: on) }
                    })
                } footer: {
                    Text(L10n.updAutoDesc)
                }
            }
        }
        .navigationTitle(L10n.updTitle)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func check() {
        Task {
            do {
                try await engine.call { try await $0.checkForUpdate() }
            } catch {
                engine.show(L10n.updFailed, isError: true)
            }
        }
    }
}
