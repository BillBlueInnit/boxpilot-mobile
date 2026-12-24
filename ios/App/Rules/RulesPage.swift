import SwiftUI

/// Routing on one page, in the order it is decided: the user's rules, then the
/// base scheme, then the default exit.
struct RulesPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open

    var body: some View {
        SwiftUI.Group {
            if let routing = engine.routing {
                RulesContent(routing: routing)
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .navigationTitle(L10n.navRules)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(L10n.rulesTest, systemImage: "arrow.triangle.branch") { open(.routeTest) }
            }
        }
    }
}

private struct RulesContent: View {
    let routing: RoutingOverview

    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @State private var services: [String] = []

    var body: some View {
        List {
            if routing.mode != .rule {
                Section {
                    HStack {
                        RowText(title: "\(L10n.modeTitle): \(routing.mode.label)", detail: L10n.rulesModeNote)
                        Spacer()
                        Button(L10n.modeRule) { engine.run { $0.setMode(mode: .rule) } }.buttonStyle(.bordered)
                    }
                }
            }
            base
            custom
            more
        }
        .task { services = (try? await engine.call { $0.serviceNames() }) ?? [] }
    }

    private var base: some View {
        Section {
            Picker(selection: Binding(routing.profile) { new in
                if let new { engine.run { try $0.applyProfile(profile: new) } }
            }) {
                if routing.profile == nil { Text(L10n.rulesBaseCustom).tag(Profile?.none) }
                ForEach(Profile.allCases, id: \.self) { Text($0.label).tag(Profile?.some($0)) }
            } label: {
                RowText(title: L10n.rulesBase, detail: routing.profile?.detail)
            }
            Picker(selection: Binding(routing.defaultDirect) { new in
                engine.run { $0.setBaseRouting(bypassChina: nil, blockAds: nil, defaultDirect: new) }
            }) {
                Text(L10n.rulesDefaultProxy).tag(false)
                Text(L10n.rulesDefaultDirect).tag(true)
            } label: {
                RowText(title: L10n.rulesDefaultExit, detail: L10n.rulesDefaultExitDesc)
            }
        } footer: {
            Text(L10n.rulesBaseKeep)
        }
    }

    private var custom: some View {
        Section {
            if routing.rules.isEmpty {
                // Shows what a rule is for: one tap starts a real one.
                ForEach(services.prefix(4), id: \.self) { service in
                    Button(service, systemImage: "plus.circle") { open(.rule(id: nil, service: service, host: nil)) }
                }
            }
            ForEach(routing.rules, id: \.draft.id) { rule in
                RuleRow(rule: rule) { open(.rule(id: rule.draft.id, service: nil, host: nil)) }
            }
            .onMove(perform: move)
            Button(L10n.rulesAdd, systemImage: "plus") { open(.rule(id: nil, service: nil, host: nil)) }
        } header: {
            Text(L10n.rulesCustom)
        } footer: {
            Text(routing.rules.isEmpty ? L10n.rulesCustomEmpty : L10n.rulesCustomOrder)
        }
    }

    private func move(_ from: IndexSet, _ to: Int) {
        var ids = routing.rules.map(\.draft.id)
        ids.move(fromOffsets: from, toOffset: to)
        engine.run { [ids] in $0.reorderRules(ids: ids) }
    }

    private var more: some View {
        Section(L10n.rulesMore) {
            Toggle(L10n.rulesBypassChina, isOn: Binding(routing.bypassChina) { on in
                engine.run { $0.setBaseRouting(bypassChina: on, blockAds: nil, defaultDirect: nil) }
            })
            Toggle(L10n.rulesBlockAds, isOn: Binding(routing.blockAds) { on in
                engine.run { $0.setBaseRouting(bypassChina: nil, blockAds: on, defaultDirect: nil) }
            })
            LinkRow(
                title: L10n.rulesSets,
                detail: L10n.rulesSetsSummary(routing.ruleSetsEnabled, routing.ruleSetCount),
                symbol: "square.grid.2x2"
            ) { open(.ruleSets) }
            LinkRow(title: L10n.rulesText, detail: L10n.countRules(Int(routing.textRuleCount)), symbol: "doc.text") { open(.textRules) }
            LinkRow(title: L10n.rulesPools, detail: routing.pools.map(\.name).joined(separator: " · "), symbol: "externaldrive") {
                open(.pools)
            }
        }
    }
}

private struct RuleRow: View {
    let rule: RuleInfo
    let action: () -> Void

    var body: some View {
        LinkRow(
            title: conditionsText(rule.draft.conditions, all: rule.draft.matchAll),
            detail: detail,
            detailColor: rule.draft.enabled && problem != nil ? .signalPoor : .secondary,
            symbol: rule.draft.conditions.first?.kind.symbol,
            action: action
        )
    }

    private var detail: String {
        rule.draft.enabled ? problem ?? exitText(rule) : L10n.labelDisabled
    }

    private var problem: String? {
        switch rule.health {
        case .ready: nil
        case .missingNode: L10n.ruleMissingNode
        case .noCandidates: L10n.ruleNoCandidates
        case .failedOver: L10n.ruleFailedOver
        }
    }
}

/// The rule in one line: "Gemini", or "YouTube + 443".
func conditionsText(_ conditions: [MatchCondition], all: Bool) -> String {
    conditions.map(\.value).joined(separator: all ? " + " : " / ")
}

/// The exit in one line: "US West · Dedicated node".
func exitText(_ rule: RuleInfo) -> String {
    let parts: [String?] = switch rule.draft.exit {
    case .proxy: [L10n.exitProxy]
    case .direct: [L10n.exitDirect]
    case .block: [L10n.exitBlock]
    case let .node(_, dedicated): [rule.node, dedicated ? L10n.ruleDedicated : nil]
    case let .automatic(strategy, _): [L10n.exitAuto, strategy.label, rule.node]
    case let .sharedPool(strategy, _): [L10n.exitAuto, strategy.label, rule.node]
    case .group: [L10n.exitGroup, rule.node]
    }
    return parts.compactMap { $0 }.joined(separator: " · ")
}
