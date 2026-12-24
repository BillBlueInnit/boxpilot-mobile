import SwiftUI

/// The filters of a pool in one line.
func poolSummary(_ pool: CandidatePool) -> String {
    if let members = pool.members { return "\(L10n.poolManualMode) · \(L10n.poolCount(members.count))" }
    let parts = pool.regions.map(regionName) + pool.sources + pool.protocols.map(protocolName) + pool.labels
        + [pool.keyword].filter { !$0.isEmpty }
    return parts.isEmpty ? L10n.ruleCandidatesAll : parts.joined(separator: " · ")
}

/// Which nodes an automatic exit may pick from: by condition (follows the
/// subscription), by hand, or a pool saved under a name.
struct PoolEditor: View {
    let initial: CandidatePool
    let sharedKey: String?
    let ruleID: String
    let offersShared: Bool
    let onPool: (CandidatePool) -> Void
    var onShared: (String) -> Void = { _ in }

    private enum Mode { case filter, manual, shared }

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var mode = Mode.filter
    @State private var filter = CandidatePool()
    @State private var members: Set<String> = []
    @State private var shared: String?
    @State private var facets = NodeFacets(regions: [], sources: [], protocols: [], labels: [])
    @State private var count: Int?
    @State private var query = ""
    @State private var found: [String] = []
    @State private var isLoaded = false

    private var pool: CandidatePool { mode == .manual ? CandidatePool(members: members.sorted()) : filter }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker(L10n.poolTitle, selection: $mode) {
                        Text(L10n.poolFilterMode).tag(Mode.filter)
                        Text(L10n.poolManualMode).tag(Mode.manual)
                        if offersShared || sharedKey != nil { Text(L10n.poolShared).tag(Mode.shared) }
                    }
                    .pickerStyle(.segmented)
                } footer: {
                    if mode == .filter { Text(L10n.poolFilterDesc) }
                    if mode != .shared, count == 0 { Text(L10n.poolNone).foregroundStyle(Color.signalPoor) }
                }
                switch mode {
                case .filter: filters
                case .manual: manual
                case .shared:
                    Section {
                        ForEach(engine.routing?.pools ?? [], id: \.key) { item in
                            ChoiceRow(title: item.name, detail: L10n.poolCount(Int(item.candidates)), selected: item.key == shared) {
                                shared = item.key
                            }
                        }
                    }
                }
            }
            .navigationTitle(mode == .shared ? L10n.poolTitle : count.map { L10n.poolCount($0) } ?? L10n.poolTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.actionDone, action: save).disabled(mode == .shared ? shared == nil : (count ?? 0) == 0)
                }
            }
            .task { await load() }
            .task(id: pool) {
                let (pool, ruleID) = (self.pool, self.ruleID)
                let matches = try? await engine.call { $0.previewPool(pool: pool, ruleId: ruleID).count }
                if !Task.isCancelled { count = matches }
            }
        }
        .showsMessages()
    }

    @ViewBuilder private var filters: some View {
        values(L10n.nodesFilterRegion, facets.regions, $filter.regions, regionName)
        values(L10n.nodesFilterSource, facets.sources, $filter.sources) { $0 }
        values(L10n.nodesFilterProtocol, facets.protocols, $filter.protocols, protocolName)
        values(L10n.nodesFilterLabel, facets.labels, $filter.labels) { $0 }
        Section { Field(title: L10n.poolKeyword, text: $filter.keyword, keyboard: .default) }
    }

    @ViewBuilder
    private func values(_ title: String, _ items: [Facet], _ chosen: Binding<[String]>, _ name: @escaping (String) -> String) -> some View {
        // A choice that has no nodes right now stays, or it could not be undone.
        let known = items.map(\.value)
        let all = known + chosen.wrappedValue.filter { !known.contains($0) }
        if all.count > 1 || !chosen.wrappedValue.isEmpty {
            Section(title) {
                ForEach(all, id: \.self) { value in
                    ChoiceRow(title: name(value), selected: chosen.wrappedValue.contains(value)) {
                        if let index = chosen.wrappedValue.firstIndex(of: value) {
                            chosen.wrappedValue.remove(at: index)
                        } else {
                            chosen.wrappedValue.append(value)
                        }
                    }
                }
            }
        }
    }

    private var manual: some View {
        Section {
            TextField(L10n.nodesSearch, text: $query).autocorrectionDisabled().textInputAutocapitalization(.never)
            ForEach(found, id: \.self) { key in
                if let node = engine.nodesByKey[key] {
                    ChoiceRow(title: node.title, detail: node.summary(engine.metrics[key]), selected: members.contains(key)) {
                        if members.remove(key) == nil { members.insert(key) }
                    }
                    .disabled(isReserved(node))
                }
            }
        }
        .task(id: query) {
            let text = query
            let keys = try? await engine.call { $0.queryNodes(query: NodeQuery(text: text, sort: .source)) }
            if !Task.isCancelled, let keys { found = keys }
        }
    }

    private func isReserved(_ node: NodeInfo) -> Bool {
        if case let .dedicated(owner, _) = node.scope { return owner != ruleID }
        return false
    }

    private func load() async {
        guard !isLoaded else { return }
        isLoaded = true
        mode = sharedKey != nil ? .shared : initial.members != nil ? .manual : .filter
        filter = initial
        filter.members = nil
        members = Set(initial.members ?? [])
        shared = sharedKey
        if let found = try? await engine.call({ $0.nodeFacets() }) { facets = found }
    }

    private func save() {
        if mode == .shared, let shared { onShared(shared) } else { onPool(pool) }
        dismiss()
    }
}

/// Shared pools, and the candidates of the groups the engine picks for.
struct PoolsPage: View {
    private struct Editing: Identifiable {
        let id: String
        let pool: CandidatePool
    }

    @Environment(EngineClient.self) private var engine
    @State private var groups: [(ref: GroupRef, pool: CandidatePool)] = []
    @State private var editing: Editing?
    @State private var naming: String?
    @State private var name = ""

    /// Rules whose own candidates could be saved as a pool.
    private var savable: [RuleInfo] {
        (engine.routing?.rules ?? []).filter { if case .automatic = $0.draft.exit { true } else { false } }
    }

    var body: some View {
        let pools = engine.routing?.pools ?? []
        List {
            Section {
                ForEach(pools, id: \.key) { pool in
                    LinkRow(
                        title: pool.name,
                        detail: [poolSummary(pool.pool), L10n.poolCount(Int(pool.candidates)), L10n.poolUsedBy(Int(pool.usedBy))]
                            .joined(separator: " · "),
                        symbol: "externaldrive"
                    ) { editing = Editing(id: pool.key, pool: pool.pool) }
                        .swipeActions {
                            Button(L10n.actionDelete, systemImage: "trash", role: .destructive) {
                                engine.run { try $0.removeSharedPool(key: pool.key) }
                            }
                        }
                }
            } header: {
                Text(L10n.poolShared)
            } footer: {
                if pools.isEmpty { Text(L10n.poolEmpty) }
            }
            if !savable.isEmpty {
                Section(L10n.poolSaveShared) {
                    ForEach(savable, id: \.draft.id) { rule in
                        LinkRow(title: conditionsText(rule.draft.conditions, all: rule.draft.matchAll), detail: summary(rule)) {
                            name = ""
                            naming = rule.draft.id
                        }
                    }
                }
            }
            Section(L10n.rulesGroups) {
                ForEach(groups, id: \.ref.key) { group in
                    LinkRow(
                        title: group.ref.name.isEmpty ? L10n.scopeMainGroup : group.ref.name,
                        detail: poolSummary(group.pool),
                        symbol: "arrow.triangle.2.circlepath"
                    ) { editing = Editing(id: group.ref.key, pool: group.pool) }
                }
            }
        }
        .navigationTitle(L10n.rulesPools)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: engine.routingRevision) {
            groups = (try? await engine.call { engine in
                engine.automaticGroups().filter { !$0.key.hasPrefix("route:") }.map { (ref: $0, pool: engine.groupPool(key: $0.key)) }
            }) ?? []
        }
        .sheet(item: $editing) { item in
            PoolEditor(initial: item.pool, sharedKey: nil, ruleID: "", offersShared: false) { pool in
                engine.run { try $0.setGroupPool(key: item.id, pool: pool) }
            }
        }
        .alert(L10n.poolName, isPresented: Binding(isPresent: $naming), presenting: naming) { rule in
            TextField(L10n.poolName, text: $name)
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionSave) { engine.run { [name] in try $0.sharePool(ruleId: rule, name: name) } }
        }
    }

    private func summary(_ rule: RuleInfo) -> String? {
        if case let .automatic(_, pool) = rule.draft.exit { return poolSummary(pool) }
        return nil
    }
}
