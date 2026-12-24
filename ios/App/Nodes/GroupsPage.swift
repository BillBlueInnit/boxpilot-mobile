import SwiftUI

extension GroupInfo {
    var title: String {
        switch kind {
        case .main: L10n.exitProxy
        case .auto: L10n.nodesAuto
        case .localNodes: L10n.nodesLocal
        default: name
        }
    }

    var symbol: String {
        switch kind {
        case .main: "globe.asia.australia"
        case .auto: "arrow.triangle.2.circlepath"
        case .subscription: "icloud.and.arrow.down"
        case .localNodes: "externaldrive"
        case .rule: "point.topleft.down.to.point.bottomright.curvepath"
        case .ruleSet: "square.stack.3d.up"
        case .textRules: "doc.text"
        }
    }
}

/// A member is a node, another group, or the direct exit.
private func memberTitle(_ tag: String, _ node: NodeInfo?, _ groups: [GroupInfo]) -> String {
    node?.title ?? groups.first { $0.tag == tag }?.title ?? targetText(tag)
}

/// Groups that choose their node apart from the current one.
struct GroupList: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open

    var body: some View {
        let own = engine.groups.filter { [.rule, .ruleSet, .textRules].contains($0.kind) }
        let sources = engine.groups.filter { [.subscription, .localNodes].contains($0.kind) }
        List {
            if !own.isEmpty {
                Section { ForEach(own, id: \.tag, content: row) } footer: { Text(L10n.groupsIntro) }
            }
            if !sources.isEmpty {
                Section { ForEach(sources, id: \.tag, content: row) } header: {
                    Text(L10n.groupsBySource)
                } footer: {
                    Text(L10n.groupsBySourceDesc)
                }
            }
        }
        .onPage()
        .overlay {
            if own.isEmpty, sources.isEmpty {
                ContentUnavailableView(L10n.groupsEmptyTitle, systemImage: "square.stack.3d.up", description: Text(L10n.groupsEmptyBody))
            }
        }
    }

    private func row(_ group: GroupInfo) -> some View {
        let node = group.nowKey.flatMap { engine.nodesByKey[$0] }
        let now = memberTitle(group.now, node?.tag == group.now ? node : nil, engine.groups)
        return Button {
            // The rule holds these choices, so its editor shows them.
            if group.kind == .rule {
                open(.rule(id: String(group.key.dropFirst("route:".count)), service: nil, host: nil))
            } else {
                open(.group(tag: group.tag))
            }
        } label: {
            HStack(spacing: Space.md) {
                RowSymbol(group.symbol)
                RowText(
                    title: group.title,
                    detail: [group.strategy?.label ?? L10n.groupManual, now].filter { !$0.isEmpty }.joined(separator: " · "),
                    lines: 1
                )
                Spacer(minLength: Space.sm)
                if let key = group.nowKey, let metric = engine.metrics[key] { LatencyLabel(latency: metric.shownLatency) }
                Chevron()
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .marked(when: .group(tag: group.tag))
    }
}

/// How a group picks its node, and which it may pick from.
struct GroupPage: View {
    let tag: String

    @Environment(EngineClient.self) private var engine
    @State private var members: [GroupMember] = []
    @State private var regions: [Facet] = []
    @State private var query = ""
    @State private var found: Set<String>?
    /// Exclusions do not change the group itself, so a change is counted here.
    @State private var changes = 0

    private struct Request: Equatable {
        let group: GroupInfo?
        let nodes: UInt64?
        let changes: Int
    }

    private var group: GroupInfo? { engine.groups.first { $0.tag == tag } }

    var body: some View {
        if let group {
            page(group)
        } else {
            ContentUnavailableView(L10n.errorNotFound, systemImage: "questionmark.circle")
        }
    }

    private func page(_ group: GroupInfo) -> some View {
        let isAutomatic = group.strategy != nil
        let shown = members.filter { member in
            // The engine picks among nodes; other groups are choices for the user.
            if member.nodeKey == nil, isAutomatic || found != nil { return false }
            guard let found, let key = member.nodeKey else { return true }
            return found.contains(key)
        }
        return List {
            // Groups of a subscription are only ever chosen from by hand.
            if !group.key.isEmpty { Section { strategy(group) } }
            Section {
                ForEach(shown, id: \.tag) { row($0, in: group) }
            } footer: {
                if isAutomatic { Text(L10n.groupMembersAuto) }
            }
        }
        .searchable(text: $query, prompt: L10n.nodesSearch)
        .navigationTitle(group.title)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: Request(group: group, nodes: engine.catalog?.revision, changes: changes)) {
            let tag = self.tag
            if let new = try? await engine.call({ $0.groupMembers(tag: tag) }), !Task.isCancelled { members = new }
        }
        .task(id: query) {
            let text = query
            guard !text.isEmpty else {
                found = nil
                return
            }
            let keys = try? await engine.call { $0.queryNodes(query: NodeQuery(text: text, sort: .source)) }
            if !Task.isCancelled, let keys { found = Set(keys) }
        }
        .task { regions = (try? await engine.call { $0.nodeFacets().regions }) ?? [] }
    }

    @ViewBuilder
    private func strategy(_ group: GroupInfo) -> some View {
        let chosen = Binding(group.strategy) { new in
            engine.run { try $0.setGroupStrategy(key: group.key, strategy: new, region: group.region) }
        }
        PickerRow(title: L10n.strategyTitle, detail: group.strategy?.detail ?? L10n.groupManualDesc, selection: chosen) {
            // The main automatic selection is automatic by name.
            if group.kind != .auto { Text(L10n.groupManual).tag(Strategy?.none) }
            ForEach(Strategy.allCases, id: \.self) { Text($0.label).tag(Strategy?.some($0)) }
        }
        if let strategy = group.strategy {
            // A region without nodes right now stays, or it could not be undone.
            let codes = regions.map(\.value) + (group.region.isEmpty || regions.contains { $0.value == group.region } ? [] : [group.region])
            Picker(L10n.strategyRegion, selection: Binding(group.region) { new in
                engine.run { try $0.setGroupStrategy(key: group.key, strategy: strategy, region: new) }
            }) {
                Text(L10n.strategyRegionAny).tag("")
                ForEach(codes, id: \.self) { Text(regionName($0)).tag($0) }
            }
        }
    }

    @ViewBuilder
    private func row(_ member: GroupMember, in group: GroupInfo) -> some View {
        let node = member.nodeKey.flatMap { engine.nodesByKey[$0] }
        let isCurrent = member.tag == group.now
        if group.strategy != nil, let node {
            Toggle(isOn: Binding(!member.excluded && !member.outOfScope) { included in exclude(member, !included) }) {
                RowText(
                    title: node.title,
                    // The node's own setting decides here; it is changed on the node.
                    detail: member.outOfScope ? scopeText(node.scope) : node.summary(engine.metrics[node.key]),
                    lines: 1
                )
                .fontWeight(isCurrent ? .semibold : .regular)
            }
            .disabled(member.outOfScope)
        } else {
            let choose = { engine.run { try $0.selectInGroup(group: group.tag, member: member.tag) } }
            if let node {
                Button(action: choose) { NodeRow(node: node, metric: engine.metrics[node.key], selected: isCurrent) }.buttonStyle(.plain)
            } else {
                ChoiceRow(title: memberTitle(member.tag, nil, engine.groups), selected: isCurrent, action: choose)
            }
        }
    }

    private func exclude(_ member: GroupMember, _ excluded: Bool) {
        let tag = self.tag
        Task {
            await engine.attempt { try $0.setExcluded(group: tag, member: member.tag, excluded: excluded) }
            changes += 1
        }
    }
}
