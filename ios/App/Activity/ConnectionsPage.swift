import SwiftUI

struct ConnectionsPage: View {
    private enum Sort: CaseIterable {
        case time, speed, total

        var label: String {
            switch self {
            case .time: L10n.connSortTime
            case .speed: L10n.connSortSpeed
            case .total: L10n.connSortTotal
            }
        }
    }

    @Environment(EngineClient.self) private var engine
    @Environment(\.scenePhase) private var phase
    @State private var items: [ConnectionInfo]?
    @State private var query = ""
    @State private var sort = Sort.time
    @State private var closing = false
    @State private var detail: ConnectionInfo?

    private var isConnected: Bool {
        if case .connected = engine.overview?.status { return true }
        return false
    }

    private var shown: [ConnectionInfo] {
        let text = query.trimmingCharacters(in: .whitespaces)
        return (items ?? [])
            .filter { item in
                text.isEmpty || [item.target, item.rule, item.chain.joined(separator: " ")].contains { $0.localizedCaseInsensitiveContains(text) }
            }
            .sorted {
                switch sort {
                case .time: $0.startedMs > $1.startedMs
                case .speed: $0.upSpeed + $0.downSpeed > $1.upSpeed + $1.downSpeed
                case .total: $0.up + $0.down > $1.up + $1.down
                }
            }
    }

    var body: some View {
        let shown = shown
        List {
            if !shown.isEmpty {
                Section(L10n.countConnections(shown.count)) {
                    ForEach(shown, id: \.id) { row($0) }
                }
            }
        }
        .onPage()
        .overlay {
            if !isConnected {
                ContentUnavailableView(L10n.connNotConnected, systemImage: "arrow.up.arrow.down")
            } else if items != nil, shown.isEmpty {
                ContentUnavailableView(L10n.connEmpty, systemImage: "arrow.up.arrow.down")
            }
        }
        .searchable(text: $query, prompt: L10n.connSearch)
        .navigationTitle(L10n.homeConnections)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Menu(L10n.nodesSort, systemImage: "line.3.horizontal.decrease") {
                    Picker(L10n.nodesSort, selection: $sort) {
                        ForEach(Sort.allCases, id: \.self) { Text($0.label).tag($0) }
                    }
                }
                Button(L10n.connCloseAll, systemImage: "xmark.circle") { closing = true }.disabled(items?.isEmpty != false)
            }
        }
        .alert(L10n.connCloseAllTitle, isPresented: $closing) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.connCloseAll, role: .destructive) { engine.run { try await $0.closeConnections(id: nil) } }
        } message: {
            Text(L10n.connCloseAllBody)
        }
        .sheet(item: $detail) { ConnectionSheet(item: $0) }
        // The core has no push for this list, so it is read once a second, and
        // only while the page is in front.
        .task(id: isConnected && phase == .active) {
            guard isConnected, phase == .active else {
                if !isConnected { items = nil }
                return
            }
            while !Task.isCancelled {
                if let new = try? await engine.call({ try await $0.connections() }) { items = new.items }
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }

    private func row(_ item: ConnectionInfo) -> some View {
        let isMoving = item.downSpeed + item.upSpeed > 0
        return Button { detail = item } label: {
            HStack {
                RowText(title: item.target, detail: item.chain.last, lines: 1)
                Spacer()
                VStack(alignment: .trailing) {
                    Text("↓ \(isMoving ? Bytes.speed(item.downSpeed) : Bytes.size(item.down))")
                    Text("↑ \(isMoving ? Bytes.speed(item.upSpeed) : Bytes.size(item.up))")
                }
                .font(.footnote.monospacedDigit())
                .foregroundStyle(.secondary)
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

extension ConnectionInfo: Identifiable {}

private struct ConnectionSheet: View {
    let item: ConnectionInfo

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var adding: Route?

    private var host: String { item.host.isEmpty ? item.address : item.host }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    if !item.address.isEmpty, item.address != host { LabeledContent(L10n.connAddress, value: item.address) }
                    LabeledContent(L10n.connChain, value: item.chain.joined(separator: " → "))
                    LabeledContent(L10n.connRule, value: item.rule)
                    LabeledContent(L10n.connTraffic, value: "↓ \(Bytes.size(item.down))  ↑ \(Bytes.size(item.up))")
                    if item.startedMs > 0 {
                        LabeledContent(L10n.connDuration, value: Times.clock(Int64(Date().timeIntervalSince1970) - item.startedMs / 1000))
                    }
                }
                Section {
                    Button(L10n.rulesAdd, systemImage: "plus") { adding = .rule(id: nil, service: nil, host: host) }.disabled(host.isEmpty)
                    Button(L10n.connClose, systemImage: "xmark", role: .destructive) {
                        engine.run { [item] in try await $0.closeConnections(id: item.id) }
                        dismiss()
                    }
                }
            }
            .navigationTitle(item.target)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.actionDone) { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
        .sheet(item: $adding, onDismiss: { dismiss() }) { route in NavigationStack { PageView(route: route) }.showsMessages() }
    }
}
