import SwiftUI

struct LogsPage: View {
    @Environment(EngineClient.self) private var engine
    @State private var level = LogLevel.info
    @State private var query = ""
    @State private var lines: [LogEntry]?
    /// Stays at the newest line until the user scrolls away to read.
    @State private var follows = true

    /// More lines than this are searched, not scrolled.
    private static let shown: UInt32 = 800

    private struct Request: Equatable {
        let level: LogLevel
        let query: String
        let revision: Int
    }

    var body: some View {
        ScrollViewReader { proxy in
            List {
                if engine.settings?.recordLogs == false {
                    Text(L10n.logsRecordOff).font(.footnote).foregroundStyle(.secondary)
                }
                ForEach(Array((lines ?? []).enumerated()), id: \.offset) { index, entry in
                    LogLine(entry: entry)
                        .listRowInsets(EdgeInsets(top: Space.xs, leading: Space.md, bottom: Space.xs, trailing: Space.md))
                        .onAppear { if index == (lines?.count ?? 0) - 1 { follows = true } }
                }
            }
            .listStyle(.plain)
            .simultaneousGesture(DragGesture().onChanged { if $0.translation.height > 0 { follows = false } })
            .onChange(of: lines) { if follows { scroll(proxy) } }
            .overlay(alignment: .bottom) {
                if !follows, lines?.isEmpty == false {
                    Button(L10n.logsLatest, systemImage: "arrow.down") {
                        follows = true
                        scroll(proxy)
                    }
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.capsule)
                    .padding(Space.lg)
                }
            }
        }
        .overlay { if lines?.isEmpty == true { ContentUnavailableView(L10n.logsEmpty, systemImage: "doc.text") } }
        .searchable(text: $query, prompt: L10n.logsSearch)
        .navigationTitle(L10n.homeLogs)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Menu(L10n.logsLevel, systemImage: "line.3.horizontal.decrease") {
                    Picker(L10n.logsLevel, selection: $level) {
                        ForEach(LogLevel.allCases, id: \.self) { Text($0.label).tag($0) }
                    }
                }
                ShareLink(item: export) { Label(L10n.actionShare, systemImage: "square.and.arrow.up") }.disabled(lines?.isEmpty != false)
                Button(L10n.actionClear, systemImage: "trash") { engine.run { $0.clearLogs() } }
            }
        }
        .task(id: Request(level: level, query: query, revision: engine.logRevision)) {
            // A busy core logs hundreds of lines a second; three reads are enough.
            if lines != nil { try? await Task.sleep(for: .milliseconds(300)) }
            let (level, query, limit) = (self.level, self.query, Self.shown)
            if let new = try? await engine.call({ $0.logs(level: level, search: query, limit: limit) }), !Task.isCancelled {
                lines = new
            }
        }
    }

    private var export: String {
        (lines ?? []).map { "\($0.time) \($0.level) \($0.message)" }.joined(separator: "\n")
    }

    private func scroll(_ proxy: ScrollViewProxy) {
        if let count = lines?.count, count > 0 { proxy.scrollTo(count - 1, anchor: .bottom) }
    }
}

/// Two lines, or the whole message after a tap.
private struct LogLine: View {
    let entry: LogEntry
    @State private var isOpen = false

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.sm) {
            Text(entry.time).foregroundStyle(color)
            Text(entry.message)
                .foregroundStyle(entry.level == .error || entry.level == .warning ? color : .primary)
                .lineLimit(isOpen ? nil : 2)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .font(.caption.monospaced())
        .contentShape(.rect)
        .onTapGesture { isOpen.toggle() }
        .contextMenu {
            Button(L10n.actionCopy, systemImage: "doc.on.doc") { UIPasteboard.general.string = "\(entry.time) \(entry.message)" }
        }
    }

    private var color: Color {
        switch entry.level {
        case .error: .signalPoor
        case .warning: .signalFair
        case .info, .debug: .secondary
        }
    }
}
