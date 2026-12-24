import SwiftUI

/// Each hop between the phone and the exit, with advice where one fails.
struct DiagnosticsPage: View {
    @Environment(EngineClient.self) private var engine
    @State private var results: [DiagnosticResult]?
    @State private var run = 0

    private static let steps: [DiagnosticStep] = [.network, .dns, .core, .proxy, .exit]

    var body: some View {
        List {
            Section {
                ForEach(Self.steps, id: \.self) { step in row(step, results?.first { $0.step == step }?.outcome) }
            }
            Section { Button(L10n.diagRun) { run += 1 }.disabled(results == nil) }
        }
        .navigationTitle(L10n.homeDiagnostics)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: run) {
            results = nil
            let found = (try? await engine.call { try await $0.diagnose() }) ?? []
            if !Task.isCancelled { results = found }
        }
    }

    private func row(_ step: DiagnosticStep, _ outcome: DiagnosticOutcome?) -> some View {
        HStack(spacing: Space.md) {
            switch outcome {
            case nil: ProgressView().frame(width: 26)
            case .passed: RowSymbol("checkmark.circle.fill", color: .signalGood)
            case .failed: RowSymbol("exclamationmark.circle.fill", color: .signalPoor)
            case .skipped: RowSymbol("clock", color: .secondary)
            }
            RowText(title: title(step), detail: detail(step, outcome), lines: 5)
            Spacer()
            if case let .passed(_, ms) = outcome { Text(L10n.unitMs(ms)).foregroundStyle(.secondary) }
        }
        .accessibilityElement(children: .combine)
    }

    private func title(_ step: DiagnosticStep) -> String {
        switch step {
        case .network: L10n.diagNetwork
        case .dns: L10n.diagDns
        case .core: L10n.diagCore
        case .proxy: L10n.diagProxy
        case .exit: L10n.diagExit
        }
    }

    private func detail(_ step: DiagnosticStep, _ outcome: DiagnosticOutcome?) -> String? {
        switch outcome {
        case nil: return nil
        case let .passed(detail, _): return detail
        case .skipped: return L10n.diagSkipped
        case let .failed(detail):
            let advice: String? = switch step {
            case .network: L10n.diagFailedNetwork
            case .dns: L10n.diagFailedDns
            case .proxy, .exit: L10n.diagFailedProxy
            case .core: nil
            }
            return [advice, detail].compactMap { $0 }.joined(separator: "\n")
        }
    }
}
