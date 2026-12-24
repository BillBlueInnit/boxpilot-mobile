import SwiftUI

/// Chooses one node, in a sheet. The search runs in the engine like everywhere
/// else; favourites come first.
struct NodePicker: View {
    let title: String
    let selected: String?
    /// Title, detail and whether it is chosen; `nil` where a node is required.
    var automatic: (title: String, detail: String, selected: Bool)?
    var sort: NodeSort = .source
    /// A node dedicated to this rule can be chosen for it again.
    var ruleID: String?
    let onPick: (String?) -> Void

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var keys: [String] = []

    var body: some View {
        NavigationStack {
            List {
                if let automatic, query.isEmpty {
                    ChoiceRow(title: automatic.title, detail: automatic.detail, selected: automatic.selected) { onPick(nil) }
                }
                ForEach(keys, id: \.self) { key in
                    if let node = engine.nodesByKey[key] {
                        Button { onPick(key) } label: {
                            NodeRow(node: node, metric: engine.metrics[key], selected: key == selected)
                        }
                        .buttonStyle(.plain)
                        .disabled(isReserved(node))
                    }
                }
            }
            .overlay { if keys.isEmpty, !query.isEmpty { ContentUnavailableView.search(text: query) } }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: L10n.nodesSearch)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
            }
            .task(id: query) { await search() }
        }
        .showsMessages()
    }

    private func isReserved(_ node: NodeInfo) -> Bool {
        if case let .dedicated(owner, _) = node.scope { return owner != ruleID }
        return false
    }

    private func search() async {
        let (text, sort) = (self.query, self.sort)
        let found = try? await engine.call { engine in
            let all = engine.queryNodes(query: NodeQuery(text: text, sort: sort))
            let favorites = engine.queryNodes(query: NodeQuery(text: text, favorites: true, sort: sort))
            let first = Set(favorites)
            return favorites + all.filter { !first.contains($0) }
        }
        if !Task.isCancelled, let found { keys = found }
    }
}
