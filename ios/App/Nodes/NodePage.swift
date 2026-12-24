import SwiftUI

/// Everything about one node that the list leaves out.
struct NodePage: View {
    let key: String

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var sheet: NodeSheet?
    @State private var deleting = false

    var body: some View {
        if let node = engine.nodesByKey[key] {
            page(node)
        } else {
            ContentUnavailableView(L10n.errorNotFound, systemImage: "questionmark.circle")
        }
    }

    private func page(_ node: NodeInfo) -> some View {
        let metric = engine.metrics[key]
        let isDedicated = if case .dedicated = node.scope { true } else { false }
        return List {
            Section {
                Button(L10n.nodesUse, systemImage: "checkmark.circle") { engine.run { [key] in try $0.selectNode(key: key) } }
                    .disabled(isDedicated)
                Button(L10n.nodesTestLatency, systemImage: "speedometer") {
                    engine.run { [key] in
                        $0.testLatency(keys: [key])
                        $0.testRealLatency(keys: [key])
                    }
                }
                Button(L10n.nodesTestSpeed, systemImage: "gauge.with.dots.needle.67percent") {
                    engine.run { [key] in $0.testSpeed(keys: [key]) }
                }
            }
            Section {
                if let region = node.region {
                    LabeledContent {
                        Text(regionName(region.code))
                    } label: {
                        RowText(title: L10n.nodeRegion, detail: origin(region))
                    }
                }
                LabeledContent(L10n.nodeProtocol, value: protocolName(node.protocol))
                LabeledContent(L10n.nodeSource, value: node.local ? L10n.nodesLocal : node.source)
                LabeledContent(L10n.nodeServer, value: "\(node.server):\(node.port)").textSelection(.enabled)
                if let metric {
                    latency(L10n.nodeLatency, metric.latency)
                    latency(L10n.nodeRealLatency, metric.realLatency)
                    if let speed = metric.speed { LabeledContent(L10n.nodeSpeed, value: Bytes.speed(speed)) }
                }
            }
            Section {
                LinkRow(title: L10n.nodeScope, detail: scopeText(node.scope), symbol: "checklist") { sheet = .scope([key]) }
                    .disabled(isDedicated)
                LinkRow(
                    title: L10n.nodesLabels,
                    detail: node.labels.isEmpty ? L10n.labelNone : node.labels.joined(separator: " · "),
                    symbol: "tag"
                ) { sheet = .labels([key]) }
            }
            Section {
                Button(node.favorite ? L10n.nodesFavoriteRemove : L10n.nodesFavoriteAdd, systemImage: node.favorite ? "star.slash" : "star") {
                    engine.run { [key] in try $0.setFavorite(keys: [key], favorite: !node.favorite) }
                }
                Button(L10n.nodesShareQr, systemImage: "qrcode") { sheet = .share([key]) }
                if node.local {
                    Button(L10n.actionDelete, systemImage: "trash", role: .destructive) { deleting = true }
                }
            } footer: {
                Text(L10n.nodesShareWarning)
            }
        }
        .navigationTitle(node.title)
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $sheet) { NodeSheetView(sheet: $0) }
        .alert(L10n.nodesDeleteLocal, isPresented: $deleting) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionDelete, role: .destructive) {
                let key = self.key
                Task { if await engine.attempt({ try $0.removeNodes(keys: [key]) }) != nil { dismiss() } }
            }
        }
    }

    @ViewBuilder
    private func latency(_ title: String, _ value: Latency) -> some View {
        if value != .unknown { LabeledContent(title) { LatencyLabel(latency: value) } }
    }

    private func origin(_ region: Region) -> String {
        switch region.origin {
        case .name: L10n.nodeRegionName
        case .serverAddress: L10n.nodeRegionServer
        case .measuredExit: L10n.nodeRegionExit(region.ip ?? "")
        }
    }
}

func scopeText(_ scope: NodeScope) -> String {
    switch scope {
    case .shared: L10n.scopeShared
    case .manualOnly: L10n.scopeManual
    case .groups: L10n.scopeGroups
    case let .dedicated(_, rule): L10n.scopeDedicatedDesc(rule)
    }
}

/// What can be set or shared for one or several nodes.
enum NodeSheet: Identifiable, Hashable {
    case scope([String]), labels([String]), share([String])
    var id: Self { self }
}

struct NodeSheetView: View {
    let sheet: NodeSheet

    var body: some View {
        NavigationStack {
            switch sheet {
            case let .scope(keys): ScopeForm(keys: keys)
            case let .labels(keys): LabelForm(keys: keys)
            case let .share(keys): SharePage(keys: keys)
            }
        }
        .showsMessages()
    }
}

/// Which automatic groups may pick these nodes.
private struct ScopeForm: View {
    let keys: [String]

    private enum Kind { case shared, manual, groups }

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var groups: [GroupRef] = []
    @State private var kind = Kind.shared
    @State private var chosen: Set<String> = []

    var body: some View {
        Form {
            Section {
                ChoiceRow(title: L10n.scopeShared, detail: L10n.scopeSharedDesc, selected: kind == .shared) { kind = .shared }
                ChoiceRow(title: L10n.scopeManual, detail: L10n.scopeManualDesc, selected: kind == .manual) { kind = .manual }
                ChoiceRow(title: L10n.scopeGroups, detail: L10n.scopeGroupsDesc, selected: kind == .groups) { kind = .groups }
            }
            if kind == .groups {
                Section {
                    ForEach(groups, id: \.key) { group in
                        ChoiceRow(title: group.name.isEmpty ? L10n.scopeMainGroup : group.name, selected: chosen.contains(group.key)) {
                            if chosen.remove(group.key) == nil { chosen.insert(group.key) }
                        }
                    }
                }
            }
        }
        .navigationTitle(L10n.nodeScope)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button(L10n.actionApply, action: save).disabled(kind == .groups && chosen.isEmpty)
            }
        }
        .task {
            // Several nodes start from what they have in common.
            let scopes = Set(keys.compactMap { engine.nodesByKey[$0]?.scope })
            if scopes.count == 1, let scope = scopes.first {
                switch scope {
                case .manualOnly: kind = .manual
                case let .groups(keys): (kind, chosen) = (.groups, Set(keys))
                case .shared, .dedicated: break
                }
            }
            groups = (try? await engine.call { $0.automaticGroups() }) ?? []
        }
    }

    private func save() {
        let scope: NodeScope = switch kind {
        case .shared: .shared
        case .manual: .manualOnly
        case .groups: .groups(keys: Array(chosen))
        }
        let keys = self.keys
        Task { if await engine.attempt({ try $0.setNodeScope(keys: keys, scope: scope) }) != nil { dismiss() } }
    }
}

private struct LabelForm: View {
    let keys: [String]

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var new = ""

    private var known: [String] { Set((engine.catalog?.nodes ?? []).flatMap(\.labels)).sorted() }

    var body: some View {
        List {
            Section {
                ForEach(known, id: \.self) { label in
                    let on = keys.allSatisfy { engine.nodesByKey[$0]?.labels.contains(label) == true }
                    ChoiceRow(title: label, selected: on) { set(label, !on) }
                }
            }
            Section {
                HStack {
                    TextField(L10n.nodesLabelNew, text: $new).onSubmit(add)
                    Button(L10n.actionAdd, action: add).disabled(new.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
        .navigationTitle(L10n.nodesLabels)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.actionDone) { dismiss() } } }
    }

    private func set(_ label: String, _ on: Bool) {
        engine.run { [keys] in try $0.setLabel(keys: keys, label: label, on: on) }
    }

    private func add() {
        set(new, true)
        new = ""
    }
}
