import SwiftUI

struct NodesPage: View {
    let onAdd: () -> Void

    enum Section: CaseIterable {
        case nodes, groups, subscriptions

        var label: String {
            switch self {
            case .nodes: L10n.nodesTabNodes
            case .groups: L10n.nodesTabGroups
            case .subscriptions: L10n.nodesTabSubscriptions
            }
        }
    }

    @Environment(EngineClient.self) private var engine
    @State private var section = Section.nodes
    @State private var search = NodeSearch()
    @State private var selection: Set<String>?

    var body: some View {
        SwiftUI.Group {
            switch section {
            case .nodes: NodeList(search: search, selection: $selection, onAdd: onAdd)
            case .groups: GroupList()
            case .subscriptions: SubscriptionList(onAdd: onAdd)
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            Picker(L10n.navNodes, selection: $section) {
                ForEach(Section.allCases, id: \.self) { Text($0.label).tag($0) }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, Space.lg)
            .padding(.vertical, Space.sm)
            .background(.bar)
        }
        .navigationTitle(selection.map { L10n.countSelected($0.count) } ?? L10n.navNodes)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { toolbar }
        .onChange(of: section) { selection = nil }
    }

    @ToolbarContentBuilder private var toolbar: some ToolbarContent {
        if let chosen = selection {
            ToolbarItem(placement: .cancellationAction) { Button(L10n.actionDone) { selection = nil } }
            ToolbarItem(placement: .topBarTrailing) {
                SelectionMenu(chosen: chosen, shown: search.keys, selection: $selection)
            }
        } else {
            ToolbarItemGroup(placement: .topBarTrailing) {
                switch section {
                case .nodes: TestMenu(keys: search.keys)
                case .groups: TestMenu(keys: (engine.catalog?.nodes ?? []).map(\.key))
                case .subscriptions:
                    Button(L10n.subUpdateAll, systemImage: "arrow.clockwise") {
                        engine.run { $0.updateSubscriptions(ids: []) }
                    }
                }
                Button(L10n.actionAdd, systemImage: "plus", action: onAdd)
            }
        }
    }
}

/// Filters beyond the search text, or `nil` limits where there is none.
struct NodeFilter: Equatable {
    var regions: Set<String> = []
    var sources: Set<String> = []
    var protocols: Set<String> = []
    var labels: Set<String> = []
    var favorites = false
    var reachable = false
    var maxLatency: UInt32?
    var minSpeed: UInt64?

    var count: Int {
        regions.count + sources.count + protocols.count + labels.count
            + [favorites, reachable, maxLatency != nil, minSpeed != nil].filter { $0 }.count
    }
}

/// What the node list shows. The engine answers; this only asks.
@MainActor
@Observable
final class NodeSearch {
    var text = ""
    var filter = NodeFilter()
    var sort = NodeSort.source
    /// Matching node keys in order.
    fileprivate(set) var keys: [String] = []
    fileprivate(set) var loaded = false

    fileprivate func query() -> NodeQuery {
        NodeQuery(
            text: text,
            regions: Array(filter.regions),
            sources: Array(filter.sources),
            protocols: Array(filter.protocols),
            labels: Array(filter.labels),
            favorites: filter.favorites,
            reachable: filter.reachable,
            maxLatencyMs: filter.maxLatency,
            minSpeed: filter.minSpeed,
            sort: sort
        )
    }
}

private struct NodeList: View {
    @Bindable var search: NodeSearch
    @Binding var selection: Set<String>?
    let onAdd: () -> Void

    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @Environment(\.hasRoomBeside) private var hasRoomBeside
    @State private var filtering = false

    /// Everything the order depends on. Rows that jump while numbers arrive
    /// cannot be tapped, so a round of tests counts only once it ended.
    private struct Request: Equatable {
        let text: String
        let filter: NodeFilter
        let sort: NodeSort
        let revision: UInt64?
        let testing: Bool
    }

    private var request: Request {
        Request(
            text: search.text,
            filter: search.filter,
            sort: search.sort,
            revision: engine.catalog?.revision,
            testing: engine.metrics.values.contains { $0.latency == .testing || $0.realLatency == .testing || $0.speedTesting }
        )
    }

    var body: some View {
        SwiftUI.Group {
            if let catalog = engine.catalog {
                if catalog.nodes.isEmpty {
                    ContentUnavailableView {
                        Label(L10n.nodesEmptyTitle, systemImage: "globe.asia.australia")
                    } description: {
                        Text(L10n.nodesEmptyBody)
                    } actions: {
                        Button(L10n.actionAdd, action: onAdd).buttonStyle(.borderedProminent)
                    }
                } else {
                    list
                }
            } else {
                ProgressView()
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.page)
        .task(id: request) { await update() }
        .sheet(isPresented: $filtering) { FilterSheet(search: search) }
    }

    private func update() async {
        if !search.text.isEmpty { try? await Task.sleep(for: .milliseconds(120)) }
        if Task.isCancelled || request.testing && search.loaded { return }
        let query = search.query()
        let keys = try? await engine.call { $0.queryNodes(query: query) }
        if !Task.isCancelled, let keys {
            search.keys = keys
            search.loaded = true
        }
    }

    private var list: some View {
        List {
            if search.text.isEmpty, search.filter.count == 0, selection == nil { automatic }
            SwiftUI.Section {
                ForEach(search.keys, id: \.self) { key in
                    if let node = engine.nodesByKey[key] { row(node) }
                }
            }
        }
        .overlay {
            if search.loaded, search.keys.isEmpty {
                ContentUnavailableView(L10n.nodesNoMatch, systemImage: "magnifyingglass")
            }
        }
        .searchable(text: $search.text, placement: .navigationBarDrawer(displayMode: .always), prompt: L10n.nodesSearch)
        .toolbar {
            ToolbarItemGroup(placement: .topBarLeading) {
                if selection == nil {
                    Menu(L10n.nodesSort, systemImage: "arrow.up.arrow.down") {
                        Picker(L10n.nodesSort, selection: $search.sort) {
                            ForEach(NodeSort.allCases, id: \.self) { Text($0.label).tag($0) }
                        }
                    }
                    Button(L10n.nodesFilter, systemImage: search.filter.count > 0 ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle") {
                        filtering = true
                    }
                }
            }
        }
    }

    /// Automatic selection is a choice like any node, so it heads the list.
    @ViewBuilder private var automatic: some View {
        if let overview = engine.overview {
            let exit = overview.exit
            SwiftUI.Section {
                HStack {
                    ChoiceRow(
                        title: L10n.nodesAuto,
                        detail: exit.automatic && exit.name != nil
                            ? "\(overview.strategy.label) · \(L10n.nodesAutoCurrent(nodeTitle(exit.name ?? "", region: exit.region?.code)))"
                            : overview.strategy.label,
                        selected: exit.automatic
                    ) { engine.run { try $0.selectNode(key: nil) } }
                    if let main = engine.groups.first(where: { $0.kind == .auto }) {
                        Button(L10n.strategyTitle, systemImage: "slider.horizontal.3") { open(.group(tag: main.tag)) }
                            .labelStyle(.iconOnly)
                            .buttonStyle(.borderless)
                    }
                }
            }
        }
    }

    private func row(_ node: NodeInfo) -> some View {
        Button { tap(node) } label: {
            HStack {
                if let selection {
                    Image(systemName: selection.contains(node.key) ? "checkmark.circle.fill" : "circle")
                        .foregroundStyle(selection.contains(node.key) ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
                        .accessibilityHidden(true)
                }
                NodeRow(node: node, metric: engine.metrics[node.key], selected: isCurrent(node) && selection == nil)
            }
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selection?.contains(node.key) == true ? .isSelected : [])
        .marked(when: .node(key: node.key))
        .swipeActions(edge: .trailing) {
            Button(L10n.errorDetails, systemImage: "info.circle") { open(.node(key: node.key)) }
            Button(
                node.favorite ? L10n.nodesFavoriteRemove : L10n.nodesFavoriteAdd,
                systemImage: node.favorite ? "star.slash" : "star"
            ) { engine.run { try $0.setFavorite(keys: [node.key], favorite: !node.favorite) } }
                .tint(.orange)
        }
        .contextMenu {
            Button(L10n.errorDetails, systemImage: "info.circle") { open(.node(key: node.key)) }
            Button(L10n.nodesTestLatency, systemImage: "speedometer") { engine.run { $0.testLatency(keys: [node.key]) } }
            Button(L10n.nodesMultiSelect, systemImage: "checkmark.circle") { selection = [node.key] }
        }
    }

    private func isCurrent(_ node: NodeInfo) -> Bool {
        engine.overview.map { !$0.exit.automatic && $0.exit.nodeKey == node.key } ?? false
    }

    private func tap(_ node: NodeInfo) {
        if var chosen = selection {
            if chosen.remove(node.key) == nil { chosen.insert(node.key) }
            selection = chosen.isEmpty ? nil : chosen
        } else if case .dedicated = node.scope {
            // Its rule owns it; the details say which.
            open(.node(key: node.key))
        } else {
            engine.run { try $0.selectNode(key: node.key) }
            if hasRoomBeside { open(.node(key: node.key)) }
        }
    }
}

private struct TestMenu: View {
    let keys: [String]

    @Environment(EngineClient.self) private var engine
    @State private var confirming = false

    var body: some View {
        if engine.metrics.values.contains(where: \.speedTesting) {
            Button(L10n.nodesTestCancel, systemImage: "stop.circle", role: .destructive) { engine.run { $0.cancelSpeedTest() } }
        }
        Menu(L10n.nodesTestLatency, systemImage: "speedometer") {
            if isConnected {
                Button(L10n.nodesTestLatency) { engine.run { [keys] in $0.testLatency(keys: keys) } }
                Button(L10n.nodesTestReal) { engine.run { [keys] in $0.testRealLatency(keys: keys) } }
                Button(L10n.nodesTestSpeed) { confirming = true }
            } else {
                Text(L10n.nodesTestNeedsConnection)
            }
        }
        .disabled(keys.isEmpty)
        .alert(L10n.nodesTestSpeed, isPresented: $confirming) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionContinue) { engine.run { [keys] in $0.testSpeed(keys: keys) } }
        } message: {
            Text("\(L10n.countNodes(keys.count)). \(L10n.nodesSpeedData)")
        }
    }

    private var isConnected: Bool {
        if case .connected = engine.overview?.status { return true }
        return false
    }
}

/// What can be done with several nodes at once.
private struct SelectionMenu: View {
    let chosen: Set<String>
    let shown: [String]
    @Binding var selection: Set<String>?

    @Environment(EngineClient.self) private var engine
    @State private var sheet: NodeSheet?
    @State private var deleting = false

    var body: some View {
        let keys = Array(chosen)
        let nodes = keys.compactMap { engine.nodesByKey[$0] }
        let allFavorite = nodes.allSatisfy(\.favorite)
        Menu(L10n.actionMore, systemImage: "ellipsis.circle") {
            Button(L10n.actionSelectAll, systemImage: "checkmark.circle") { selection = Set(shown) }
            Button(L10n.nodesTestLatency, systemImage: "speedometer") { engine.run { $0.testLatency(keys: keys) } }
            Button(allFavorite ? L10n.nodesFavoriteRemove : L10n.nodesFavoriteAdd, systemImage: "star") {
                engine.run { try $0.setFavorite(keys: keys, favorite: !allFavorite) }
            }
            Button(L10n.nodesLabels, systemImage: "tag") { sheet = .labels(keys) }
            Button(L10n.nodeScope, systemImage: "checklist") { sheet = .scope(keys) }
            Button(L10n.nodesShare, systemImage: "square.and.arrow.up") { sheet = .share(keys) }
            if nodes.allSatisfy(\.local) {
                Button(L10n.actionDelete, systemImage: "trash", role: .destructive) { deleting = true }
            }
        }
        .sheet(item: $sheet) { NodeSheetView(sheet: $0) }
        .alert(L10n.nodesDeleteLocal, isPresented: $deleting) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionDelete, role: .destructive) {
                Task { if await engine.attempt({ try $0.removeNodes(keys: keys) }) != nil { selection = nil } }
            }
        }
    }
}

private struct FilterSheet: View {
    @Bindable var search: NodeSearch

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var facets = NodeFacets(regions: [], sources: [], protocols: [], labels: [])

    private static let speeds: [UInt64] = [1, 5, 10, 20].map { $0 * 1024 * 1024 }

    var body: some View {
        NavigationStack {
            Form {
                SwiftUI.Section {
                    Toggle(L10n.nodesFilterFavorites, isOn: $search.filter.favorites)
                    Toggle(L10n.nodesFilterReachable, isOn: $search.filter.reachable)
                    Picker(L10n.nodesFilterLatency, selection: $search.filter.maxLatency) {
                        Text(L10n.labelAll).tag(UInt32?.none)
                        ForEach([100, 200, 300, 500] as [UInt32], id: \.self) { Text(L10n.unitMs($0)).tag(UInt32?.some($0)) }
                    }
                    Picker(L10n.nodesFilterSpeed, selection: $search.filter.minSpeed) {
                        Text(L10n.labelAll).tag(UInt64?.none)
                        ForEach(Self.speeds, id: \.self) { Text(Bytes.speed($0)).tag(UInt64?.some($0)) }
                    }
                }
                values(L10n.nodesFilterRegion, facets.regions, $search.filter.regions, regionName)
                values(L10n.nodesFilterSource, facets.sources, $search.filter.sources) { $0 }
                values(L10n.nodesFilterProtocol, facets.protocols, $search.filter.protocols, protocolName)
                values(L10n.nodesFilterLabel, facets.labels, $search.filter.labels) { $0 }
            }
            .navigationTitle(L10n.nodesFilter)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.nodesFilterReset) { search.filter = NodeFilter() }.disabled(search.filter.count == 0)
                }
                ToolbarItem(placement: .confirmationAction) { Button(L10n.countNodes(search.keys.count)) { dismiss() } }
            }
            .task { if let found = try? await engine.call({ $0.nodeFacets() }) { facets = found } }
        }
        .presentationDetents([.medium, .large])
    }

    @ViewBuilder
    private func values(_ title: String, _ items: [Facet], _ chosen: Binding<Set<String>>, _ name: @escaping (String) -> String) -> some View {
        if items.count > 1 || !chosen.wrappedValue.isEmpty {
            SwiftUI.Section(title) {
                ForEach(items, id: \.value) { item in
                    ChoiceRow(title: "\(name(item.value))  \(item.count)", selected: chosen.wrappedValue.contains(item.value)) {
                        if chosen.wrappedValue.remove(item.value) == nil { chosen.wrappedValue.insert(item.value) }
                    }
                }
            }
        }
    }
}
