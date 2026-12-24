import SwiftUI

struct RuleEditor: View {
    let id: String?
    let service: String?
    let host: String?

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var draft: RuleDraft?
    @State private var error: String?
    @State private var saving = false
    @State private var deleting = false

    var body: some View {
        Form {
            if let error { Text(error).foregroundStyle(Color.signalPoor) }
            if let bound = Binding($draft) {
                ConditionSections(draft: bound)
                ExitSections(draft: bound)
                rest(bound)
            }
        }
        .navigationTitle(id == nil ? L10n.ruleNew : L10n.ruleEdit)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
            ToolbarItem(placement: .confirmationAction) { Button(L10n.actionSave, action: save).disabled(draft == nil || saving) }
        }
        .onChange(of: draft) { error = nil }
        .alert(L10n.ruleDeleteTitle, isPresented: $deleting) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionDelete, role: .destructive, action: remove)
        }
        .task { await load() }
    }

    @ViewBuilder
    private func rest(_ draft: Binding<RuleDraft>) -> some View {
        let value = draft.wrappedValue
        if value.exit.canFail, !value.isTextRule {
            Section {
                PickerRow(title: L10n.ruleFailure, detail: value.onFailure.detail, selection: draft.onFailure) {
                    ForEach(FailurePolicy.allCases, id: \.self) { Text($0.label).tag($0) }
                }
            }
        }
        if id != nil {
            Section {
                Toggle(L10n.ruleEnabled, isOn: draft.enabled)
                Button(L10n.actionDelete, role: .destructive) { deleting = true }
            } footer: {
                if case .node(_, true) = value.exit, !value.enabled { Text(L10n.ruleDisabledReserved) }
            }
        }
    }

    /// What a rule starts from: nothing, a service, or a connection's host.
    private func load() async {
        guard draft == nil else { return }
        if let id {
            guard let found = try? await engine.call({ engine in engine.routing().rules.first { $0.draft.id == id }?.draft })
            else { return dismiss() }
            draft = found
        } else if let host {
            let address = host.trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
            if address.contains(":") || address.allSatisfy({ $0.isNumber || $0 == "." }) {
                draft = Self.new(.address, address)
            } else {
                // The whole site is what people mean; the exact host is one edit away.
                let site = try? await engine.call { $0.baseDomain(host: address) }
                draft = Self.new(.domainSuffix, (site ?? nil) ?? address)
            }
        } else {
            draft = Self.new(.service, service ?? "")
        }
    }

    private static func new(_ kind: MatchKind, _ value: String) -> RuleDraft {
        RuleDraft(conditions: [MatchCondition(kind: kind, value: value)], exit: .proxy, onFailure: .block)
    }

    private func save() {
        guard let wanted = draft else { return }
        if wanted.conditions.contains(where: { $0.value.trimmingCharacters(in: .whitespaces).isEmpty }) {
            error = L10n.errorCondition
            return
        }
        saving = true
        Task {
            defer { saving = false }
            do {
                _ = try await engine.call { try $0.saveRule(draft: wanted) }
                dismiss()
            } catch {
                self.error = describe(error)
            }
        }
    }

    private func remove() {
        guard let id else { return }
        Task { if await engine.attempt({ try $0.removeRule(id: id) }) != nil { dismiss() } }
    }
}

private extension RuleDraft {
    /// Saved among the text rules, which know one condition and a plain exit.
    var isTextRule: Bool { conditions.contains { $0.kind.isTextOnly } }
}

private extension ExitPolicy {
    var canFail: Bool {
        switch self {
        case .node, .automatic, .sharedPool, .group: true
        case .proxy, .direct, .block: false
        }
    }
}

private struct ConditionSections: View {
    @Binding var draft: RuleDraft
    @Environment(EngineClient.self) private var engine
    @State private var services: [String] = []

    var body: some View {
        ForEach(draft.conditions.indices, id: \.self) { index in
            // A removed row can be drawn once more while it leaves.
            if draft.conditions.indices.contains(index) {
                Section {
                    condition(index)
                } header: {
                    if index == 0 { Text(L10n.ruleMatch) }
                }
            }
        }
        Section {
            if draft.conditions.count > 1 {
                Picker(L10n.ruleMatch, selection: $draft.matchAll) {
                    Text(L10n.ruleMatchAll).tag(true)
                    Text(L10n.ruleMatchAny).tag(false)
                }
                .pickerStyle(.segmented)
            }
            if !draft.isTextRule {
                Button(L10n.ruleConditionAdd, systemImage: "plus") {
                    draft.conditions.append(MatchCondition(kind: .domainSuffix, value: ""))
                }
            }
        } footer: {
            if draft.isTextRule { Text(L10n.ruleTextNote) }
        }
        .task { services = (try? await engine.call { $0.serviceNames() }) ?? [] }
    }

    @ViewBuilder
    private func condition(_ index: Int) -> some View {
        let kind = Binding(draft.conditions[index].kind) { change(index, to: $0) }
        let current = draft.conditions[index].kind
        // The core's text rules hold a single condition.
        let kinds = MatchKind.allCases.filter {
            ($0 != .app || engine.capabilities.matchApps) && (!$0.isTextOnly || draft.conditions.count == 1)
        }
        HStack {
            Picker(L10n.ruleMatch, selection: kind) {
                ForEach(kinds, id: \.self) { Label($0.label, systemImage: $0.symbol).tag($0) }
            }
            // The section already says what this is; a screen reader still needs it.
            .labelsHidden()
            .accessibilityLabel(L10n.ruleMatch)
            .accessibilityValue(current.label)
            .accessibilityIdentifier("condition-\(index)")
            Spacer()
            if draft.conditions.count > 1 {
                Button(L10n.ruleConditionRemove, systemImage: "minus.circle.fill", role: .destructive) {
                    draft.conditions.remove(at: index)
                }
                .labelStyle(.iconOnly)
                .buttonStyle(.borderless)
            }
        }
        if current == .service {
            Picker(L10n.matchChooseService, selection: $draft.conditions[index].value) {
                if draft.conditions[index].value.isEmpty { Text(L10n.labelNone).tag("") }
                ForEach(services, id: \.self) { Text($0).tag($0) }
            }
        } else {
            VStack(alignment: .leading, spacing: Space.xs) {
                Field(title: current.label, text: $draft.conditions[index].value, prompt: current.example)
                if !current.isTextOnly { Text(L10n.matchValuesHint).font(.footnote).foregroundStyle(.secondary) }
            }
        }
    }

    private func change(_ index: Int, to kind: MatchKind) {
        guard kind != draft.conditions[index].kind else { return }
        draft.conditions[index] = MatchCondition(kind: kind, value: "")
        // What a text rule cannot say is not kept silently.
        if kind.isTextOnly {
            switch draft.exit {
            case .sharedPool, .node(_, true): draft.exit = .proxy
            default: break
            }
        }
    }
}

private struct ExitSections: View {
    @Binding var draft: RuleDraft

    @Environment(EngineClient.self) private var engine
    @State private var choosingNode = false
    @State private var choosingPool = false

    /// Groups of text rules can be shared by rules here.
    private var ruleGroups: [GroupInfo] { engine.groups.filter { $0.key.hasPrefix("custom:") } }

    var body: some View {
        Section(L10n.ruleExit) {
            choice(L10n.exitProxy, L10n.exitProxyDesc, isProxy) { draft.exit = .proxy }
            choice(L10n.exitNode, nil, isNode) { choosingNode = true }
            choice(L10n.exitAuto, L10n.exitAutoDesc, isAutomatic) {
                if !isAutomatic { draft.exit = .automatic(strategy: .quickest, pool: CandidatePool()) }
            }
            if !draft.isTextRule, isGroup || !ruleGroups.isEmpty {
                choice(L10n.exitGroup, nil, isGroup) {
                    if !isGroup, let first = ruleGroups.first { draft.exit = .group(id: id(of: first)) }
                }
            }
            choice(L10n.exitDirect, L10n.exitDirectDesc, draft.exit == .direct) { draft.exit = .direct }
            choice(L10n.exitBlock, L10n.exitBlockDesc, draft.exit == .block) { draft.exit = .block }
        }
        .sheet(isPresented: $choosingNode) {
            NodePicker(title: L10n.exitNodeChoose, selected: nodeKey, ruleID: draft.id) { key in
                if let key { draft.exit = .node(key: key, dedicated: isDedicated) }
                choosingNode = false
            }
        }
        details
    }

    @ViewBuilder private var details: some View {
        switch draft.exit {
        case let .node(key, dedicated):
            Section {
                LinkRow(title: engine.nodesByKey[key]?.name ?? L10n.exitNodeChoose, symbol: "globe") { choosingNode = true }
                if !draft.isTextRule {
                    Toggle(isOn: Binding(dedicated) { draft.exit = .node(key: key, dedicated: $0) }) {
                        RowText(title: L10n.ruleDedicated, detail: L10n.ruleDedicatedDesc)
                    }
                }
            }
        case let .automatic(strategy, pool):
            if !draft.isTextRule {
                Section {
                    LinkRow(title: L10n.ruleCandidates, detail: poolSummary(pool), symbol: "externaldrive") { choosingPool = true }
                    strategyPicker(strategy) { draft.exit = .automatic(strategy: $0, pool: pool) }
                }
                .sheet(isPresented: $choosingPool) { poolEditor(strategy, pool, nil) }
            }
        case let .sharedPool(strategy, key):
            let shared = engine.routing?.pools.first { $0.key == key }
            Section {
                LinkRow(title: L10n.poolShared, detail: shared?.name, symbol: "externaldrive") { choosingPool = true }
                strategyPicker(strategy) { draft.exit = .sharedPool(strategy: $0, poolKey: key) }
            }
            .sheet(isPresented: $choosingPool) { poolEditor(strategy, shared?.pool ?? CandidatePool(), key) }
        case let .group(id):
            Section {
                Picker(L10n.exitGroup, selection: Binding(id) { draft.exit = .group(id: $0) }) {
                    ForEach(ruleGroups, id: \.key) { Text($0.name).tag(self.id(of: $0)) }
                }
            }
        case .proxy, .direct, .block:
            EmptyView()
        }
    }

    private func poolEditor(_ strategy: Strategy, _ pool: CandidatePool, _ key: String?) -> some View {
        PoolEditor(initial: pool, sharedKey: key, ruleID: draft.id, offersShared: !(engine.routing?.pools ?? []).isEmpty) {
            draft.exit = .automatic(strategy: strategy, pool: $0)
        } onShared: {
            draft.exit = .sharedPool(strategy: strategy, poolKey: $0)
        }
    }

    private func strategyPicker(_ strategy: Strategy, _ set: @escaping (Strategy) -> Void) -> some View {
        PickerRow(title: L10n.strategyTitle, detail: strategy.detail, selection: Binding(strategy, set: set)) {
            ForEach(Strategy.allCases, id: \.self) { Text($0.label).tag($0) }
        }
    }

    private func choice(_ title: String, _ detail: String?, _ selected: Bool, _ action: @escaping () -> Void) -> some View {
        ChoiceRow(title: title, detail: detail, selected: selected, action: action)
    }

    private func id(of group: GroupInfo) -> String { String(group.key.dropFirst("custom:".count)) }

    private var isProxy: Bool { draft.exit == .proxy }
    private var isNode: Bool { nodeKey != nil }
    private var isAutomatic: Bool {
        switch draft.exit {
        case .automatic, .sharedPool: true
        default: false
        }
    }

    private var isGroup: Bool {
        if case .group = draft.exit { return true }
        return false
    }

    private var nodeKey: String? {
        if case let .node(key, _) = draft.exit { return key }
        return nil
    }

    private var isDedicated: Bool {
        if case .node(_, true) = draft.exit { return true }
        return false
    }
}
