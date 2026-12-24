import Charts
import SwiftUI

struct HomePage: View {
    let onAdd: () -> Void

    @Environment(EngineClient.self) private var engine

    var body: some View {
        SwiftUI.Group {
            if let overview = engine.overview {
                HomeContent(overview: overview, onAdd: onAdd)
                    .navigationTitle(title(overview))
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(Color.page)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func title(_ overview: Overview) -> String {
        switch overview.status {
        case .connected: L10n.statusConnected
        case .connecting: L10n.statusConnecting
        case .disconnected: L10n.statusDisconnected
        case .disconnecting: L10n.statusDisconnecting
        case .failed: L10n.statusFailed
        }
    }
}

private struct HomeContent: View {
    let overview: Overview
    let onAdd: () -> Void

    private var isEmpty: Bool { overview.nodeCount == 0 && overview.status == .disconnected }

    var body: some View {
        GeometryReader { geometry in
            ScrollView {
                // Tablets and phones on their side: the control left, the rest right.
                if geometry.size.width >= 700 {
                    HStack(alignment: .center, spacing: Space.xl) {
                        control.frame(maxWidth: .infinity)
                        VStack(spacing: Space.lg) { details }.frame(maxWidth: .infinity)
                    }
                    .padding(Space.xl)
                    .frame(minHeight: geometry.size.height)
                } else {
                    VStack(spacing: Space.lg) {
                        Spacer(minLength: Space.lg)
                        control
                        Spacer(minLength: Space.lg)
                        details
                    }
                    .padding(.horizontal, Space.lg)
                    .padding(.bottom, Space.lg)
                    .frame(minHeight: geometry.size.height)
                }
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    @ViewBuilder private var control: some View {
        if isEmpty { FirstSteps(onAdd: onAdd) } else { ConnectionControl(overview: overview) }
    }

    @ViewBuilder private var details: some View {
        if !overview.recovery.isEmpty {
            // Stays until the next start: what is protected cannot be saved.
            Label {
                RowText(title: L10n.noticeStorageRecovery, detail: overview.recovery.joined(separator: "\n"), lines: 6)
            } icon: {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Color.signalPoor)
            }
            .card()
        }
        if !isEmpty {
            ExitCard(overview: overview)
            ModePicker(mode: overview.mode)
        }
        Tools()
    }
}

private struct FirstSteps: View {
    let onAdd: () -> Void

    var body: some View {
        ContentUnavailableView {
            Label(L10n.homeEmptyTitle, systemImage: "globe.asia.australia")
        } description: {
            Text(L10n.homeEmptyBody)
        } actions: {
            Button(action: onAdd) { Label(L10n.actionAdd, systemImage: "plus") }.buttonStyle(.borderedProminent)
        }
    }
}

private struct ConnectionControl: View {
    let overview: Overview

    @Environment(EngineClient.self) private var engine
    @State private var asking = false

    var body: some View {
        VStack(spacing: Space.lg) {
            ConnectButton(state: state, label: label, status: status, action: toggle)
                .disabled(asking)
            SwiftUI.Group {
                if case let .connected(since) = overview.status, !overview.applying {
                    let start = Date(timeIntervalSince1970: TimeInterval(since) / 1000)
                    TimelineView(.periodic(from: start, by: 1)) { context in
                        Text("\(Times.clock(Int64(context.date.timeIntervalSince(start)))) · \(overview.mode.label)")
                    }
                } else {
                    Text(status)
                }
            }
            .font(.subheadline.monospacedDigit())
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            if case .connected = overview.status { TrafficView(traffic: engine.traffic) }
        }
    }

    private var state: ConnectState {
        switch overview.status {
        case .disconnected: .off
        case .connecting, .disconnecting: .busy
        case .connected: .on
        case .failed: .failed
        }
    }

    private var label: String {
        switch overview.status {
        case .connected: L10n.actionDisconnect
        case .connecting: L10n.actionCancel
        case .failed: L10n.actionRetry
        case .disconnected, .disconnecting: L10n.actionConnect
        }
    }

    private var status: String {
        if overview.applying { return L10n.statusApplying }
        if case let .failed(detail) = overview.status {
            return detail == "vpn_revoked" ? L10n.statusRevoked : detail
        }
        return overview.mode.label
    }

    private func toggle() {
        switch overview.status {
        case .connected, .connecting: engine.disconnect()
        case .disconnecting: break
        case .disconnected, .failed:
            asking = true
            Task {
                await engine.connect()
                asking = false
            }
        }
    }
}

private struct TrafficView: View {
    let traffic: Traffic

    var body: some View {
        VStack(spacing: Space.sm) {
            HStack {
                speed("arrow.down", L10n.homeDownload, traffic.down, .blue)
                speed("arrow.up", L10n.homeUpload, traffic.up, .upload)
            }
            TrafficChart(samples: traffic.samples).frame(height: 88)
            Text(L10n.homeSession(Bytes.size(traffic.downTotal), Bytes.size(traffic.upTotal)))
                .font(.footnote.monospacedDigit())
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: Space.contentWidth)
    }

    private func speed(_ symbol: String, _ label: String, _ value: UInt64, _ color: Color) -> some View {
        Label {
            Text(Bytes.speed(value)).font(.title3.weight(.medium).monospacedDigit())
        } icon: {
            Image(systemName: symbol).foregroundStyle(color)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityValue(Bytes.speed(value))
    }
}

/// The last minute. New samples enter on the right; one point a second.
private struct TrafficChart: View {
    let samples: [TrafficSample]

    private struct Point: Identifiable {
        let id: Int
        let sample: TrafficSample
    }

    private var points: [Point] {
        let start = Traffic.history - samples.count
        return samples.enumerated().map { Point(id: start + $0.offset, sample: $0.element) }
    }

    /// Quiet traffic stays low instead of filling the chart.
    private var top: Double {
        max(Double(samples.map { max($0.up, $0.down) }.max() ?? 0) * 1.15, 32 * 1024)
    }

    var body: some View {
        Chart(points) { point in
            AreaMark(x: .value("s", point.id), y: .value("B", Double(point.sample.down)))
                .foregroundStyle(.linearGradient(colors: [.blue.opacity(0.28), .blue.opacity(0.02)], startPoint: .top, endPoint: .bottom))
                .interpolationMethod(.monotone)
            LineMark(x: .value("s", point.id), y: .value("B", Double(point.sample.down)), series: .value("d", "down"))
                .foregroundStyle(.blue)
                .interpolationMethod(.monotone)
            LineMark(x: .value("s", point.id), y: .value("B", Double(point.sample.up)), series: .value("d", "up"))
                .foregroundStyle(Color.upload)
                .interpolationMethod(.monotone)
        }
        .chartXScale(domain: 0 ... Traffic.history - 1)
        .chartYScale(domain: 0 ... top)
        .chartXAxis(.hidden)
        .chartYAxis(.hidden)
        .chartLegend(.hidden)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L10n.homeSpeedChart)
    }
}

private struct ExitCard: View {
    let overview: Overview
    @State private var choosing = false

    private var exit: CurrentExit { overview.exit }

    private var name: String {
        if exit.name == "direct" { return L10n.modeDirect }
        return exit.name.map { nodeTitle($0, region: exit.region?.code) } ?? L10n.homeExitAuto
    }

    var body: some View {
        Button { choosing = true } label: {
            HStack(spacing: Space.md) {
                RegionBadge(code: exit.region?.code)
                RowText(title: name, detail: exit.automatic && exit.name != nil ? L10n.homeExitAuto : L10n.homeExit)
                Spacer(minLength: Space.sm)
                LatencyLabel(latency: exit.latency)
                Chevron()
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .card()
        .accessibilityHint(L10n.homeExitSwitch)
        .sheet(isPresented: $choosing) { ExitPicker(overview: overview) }
    }
}

private struct ExitPicker: View {
    let overview: Overview

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NodePicker(
            title: L10n.homeExitSwitch,
            selected: overview.exit.automatic ? nil : overview.exit.nodeKey,
            automatic: (L10n.homeExitAuto, overview.strategy.label, overview.exit.automatic),
            sort: .latency
        ) { key in
            engine.run { try $0.selectNode(key: key) }
            dismiss()
        }
    }
}

private struct ModePicker: View {
    let mode: ProxyMode
    @Environment(EngineClient.self) private var engine

    var body: some View {
        Picker(L10n.modeTitle, selection: Binding(mode) { new in engine.run { $0.setMode(mode: new) } }) {
            ForEach(ProxyMode.allCases, id: \.self) { Text($0.label).tag($0) }
        }
        .pickerStyle(.segmented)
        .frame(maxWidth: Space.contentWidth)
    }
}

private struct Tools: View {
    @Environment(\.open) private var open

    var body: some View {
        VStack(spacing: 0) {
            LinkRow(title: L10n.homeConnections, symbol: "arrow.up.arrow.down") { open(.connections) }.padding(.vertical, Space.md)
            Divider()
            LinkRow(title: L10n.homeLogs, symbol: "doc.text") { open(.logs) }.padding(.vertical, Space.md)
            Divider()
            LinkRow(title: L10n.homeDiagnostics, symbol: "stethoscope") { open(.diagnostics) }.padding(.vertical, Space.md)
        }
        .padding(.horizontal, Space.lg)
        .background(Color.card, in: .rect(cornerRadius: Space.corner))
        .frame(maxWidth: Space.contentWidth)
    }
}

private extension View {
    func card() -> some View {
        padding(Space.lg)
            .frame(maxWidth: Space.contentWidth, alignment: .leading)
            .background(Color.card, in: .rect(cornerRadius: Space.corner))
    }
}
