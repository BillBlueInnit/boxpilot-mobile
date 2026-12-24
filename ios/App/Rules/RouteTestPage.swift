import SwiftUI

/// Which rule a connection would meet, and why.
struct RouteTestPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @State private var query = ""
    @State private var report: RouteReport?
    @State private var error: String?
    @FocusState private var isTyping: Bool

    private static let shown = 100

    var body: some View {
        List {
            Section {
                Field(title: L10n.testInput, text: $query, error: error).focused($isTyping).submitLabel(.go).onSubmit(test)
                Button(L10n.testRun, action: test).disabled(query.trimmingCharacters(in: .whitespaces).isEmpty)
            } footer: {
                if report == nil { Text(L10n.testIntro) }
            }
            if let report {
                verdict(report)
                path(report)
                if !report.overridden.isEmpty {
                    Section(L10n.testOverridden) {
                        ForEach(Array(report.overridden.enumerated()), id: \.offset) { _, step in
                            LabeledContent {
                                Text(targetText(step.target))
                            } label: {
                                RowText(title: layerText(step.layer), detail: conditionText(step), lines: 2)
                            }
                        }
                    }
                }
                candidates(L10n.testCandidates, report.candidates.filter(\.verdict.isUsable))
                candidates(L10n.testExcluded, report.candidates.filter { !$0.verdict.isUsable })
            }
        }
        .navigationTitle(L10n.rulesTest)
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: query) { error = nil }
    }

    private func test() {
        isTyping = false
        let text = query
        Task {
            do {
                report = try await engine.call { try $0.testRoute(query: text, app: nil) }
                error = nil
            } catch {
                report = nil
                self.error = describe(error)
            }
        }
    }

    /// The answer first, in one sentence.
    private func verdict(_ report: RouteReport) -> some View {
        let target = report.matched.target
        let headline = target == "reject" ? L10n.testResultBlock
            : target == "direct" ? L10n.testResultDirect
            : report.node.map { L10n.testResultNode($0) } ?? L10n.testResultProxy
        return Section {
            VStack(alignment: .leading, spacing: Space.xs) {
                Text(headline).font(.title2.weight(.semibold)).foregroundStyle(target == "reject" ? Color.signalPoor : .primary)
                Text(report.query).foregroundStyle(.secondary)
                if report.matched.approximate {
                    Text(L10n.testApproximate).font(.footnote).foregroundStyle(.secondary)
                }
            }
            .padding(.vertical, Space.xs)
        }
    }

    private func path(_ report: RouteReport) -> some View {
        Section(L10n.testMatched) {
            if case let .rule(id) = report.matched.layer {
                LinkRow(title: layerText(report.matched.layer), detail: conditionText(report.matched), symbol: "checklist") {
                    open(.rule(id: id, service: nil, host: nil))
                }
            } else {
                RowText(title: layerText(report.matched.layer), detail: conditionText(report.matched))
            }
            if let group = report.group {
                LabeledContent(L10n.testGroup, value: group == "Proxy" ? L10n.exitProxy : group)
            }
            if let node = report.node { LabeledContent(L10n.testNode, value: node) }
            if report.failedOver {
                LabeledContent {
                    Text(report.onFailure.label)
                } label: {
                    RowText(title: L10n.ruleFailure, detail: L10n.testFailoverActive, detailColor: .signalPoor)
                }
            }
        }
    }

    @ViewBuilder
    private func candidates(_ title: String, _ items: [CandidateReport]) -> some View {
        if !items.isEmpty {
            Section("\(title)  \(items.count)") {
                ForEach(items.prefix(Self.shown), id: \.nodeKey) { RowText(title: $0.name, detail: $0.verdict.label) }
                if items.count > Self.shown { Text("…").foregroundStyle(.secondary) }
            }
        }
    }
}

private extension CandidateVerdict {
    var isUsable: Bool {
        switch self {
        case .selected, .eligible, .unreachable: true
        case .reserved, .outsidePool, .excluded: false
        }
    }

    var label: String {
        switch self {
        case .selected: L10n.verdictSelected
        case .eligible: L10n.verdictEligible
        case let .reserved(rule): L10n.verdictReserved(rule)
        case .outsidePool: L10n.verdictOutside
        case .excluded: L10n.verdictExcluded
        case .unreachable: L10n.verdictUnreachable
        }
    }
}

private func layerText(_ layer: RouteLayer) -> String {
    switch layer {
    case .privateNetwork: L10n.layerPrivate
    case .mode: L10n.modeTitle
    case .rule: L10n.layerRule
    case let .textRule(line): L10n.layerText(line + 1)
    case let .textGroup(name): L10n.layerGroup(name)
    case let .ruleSet(_, name): L10n.layerRuleSet(name)
    case .blockAds: L10n.layerAds
    case .bypassChina: L10n.layerChina
    case let .system(name): name
    case .defaultExit: L10n.layerDefault
    }
}

/// The condition, except where the engine's own wording says nothing more.
private func conditionText(_ step: RouteStep) -> String? {
    switch step.layer {
    case .privateNetwork, .defaultExit, .ruleSet: nil
    case .mode where step.condition == "Global": L10n.modeGlobal
    case .mode where step.condition == "Direct": L10n.modeDirect
    default: step.condition
    }
}
