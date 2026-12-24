import SwiftUI

struct SubscriptionList: View {
    let onAdd: () -> Void

    @Environment(EngineClient.self) private var engine

    var body: some View {
        List {
            ForEach(engine.subscriptions ?? [], id: \.id) { SubscriptionRow(item: $0) }
                .onMove(perform: move)
        }
        .onPage()
        .overlay {
            if engine.subscriptions?.isEmpty == true {
                ContentUnavailableView {
                    Label(L10n.subEmptyTitle, systemImage: "icloud.and.arrow.down")
                } description: {
                    Text(L10n.homeEmptyBody)
                } actions: {
                    Button(L10n.actionAdd, action: onAdd).buttonStyle(.borderedProminent)
                }
            }
        }
    }

    private func move(_ from: IndexSet, _ to: Int) {
        guard let source = from.first, let items = engine.subscriptions else { return }
        let delta = Int32((to > source ? to - 1 : to) - source)
        if delta != 0 { engine.run { $0.moveSubscription(id: items[source].id, delta: delta) } }
    }
}

private struct SubscriptionRow: View {
    let item: SubscriptionInfo

    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @Environment(\.openURL) private var openURL
    @State private var deleting = false
    @State private var sheet: NodeSheet?

    var body: some View {
        Button {
            if !item.localNodes { open(.subscription(id: item.id, url: "", name: "")) }
        } label: {
            VStack(alignment: .leading, spacing: Space.sm) {
                HStack {
                    RowText(
                        title: item.localNodes ? L10n.nodesLocal : item.name,
                        detail: ([L10n.countNodes(Int(item.nodeCount))] + (state.map { [$0] } ?? [])).joined(separator: " · ")
                    )
                    Spacer()
                    if item.updating { ProgressView() }
                    menu
                }
                if let quota = item.quota { QuotaBar(quota: quota) }
                if let detail = item.lastError {
                    Text("\(L10n.subLastError)\n\(detail)").font(.footnote).foregroundStyle(Color.signalPoor).lineLimit(4)
                }
            }
            .opacity(item.enabled ? 1 : 0.55)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .swipeActions {
            Button(L10n.actionDelete, systemImage: "trash") { deleting = true }.tint(.red)
        }
        .alert(L10n.subDeleteTitle(item.localNodes ? L10n.nodesLocal : item.name), isPresented: $deleting) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionDelete, role: .destructive) { engine.run { [item] in $0.removeSubscriptions(ids: [item.id]) } }
        } message: {
            Text(L10n.subDeleteBody)
        }
        .sheet(item: $sheet) { NodeSheetView(sheet: $0) }
    }

    private var state: String? {
        if !item.enabled { return L10n.labelDisabled }
        if item.updating { return L10n.subUpdating }
        return item.remote ? Times.relative(item.lastUpdate) : nil
    }

    private var menu: some View {
        Menu(L10n.actionMore, systemImage: "ellipsis") {
            if item.remote, item.enabled {
                Button(L10n.actionUpdate, systemImage: "arrow.clockwise") { engine.run { [item] in $0.updateSubscriptions(ids: [item.id]) } }
            }
            Button(item.enabled ? L10n.subDisable : L10n.subEnable, systemImage: item.enabled ? "pause" : "play") {
                engine.run { [item] in $0.setSubscriptionEnabled(id: item.id, enabled: !item.enabled) }
            }
            if item.nodeCount > 0 {
                Button(L10n.nodesShare, systemImage: "square.and.arrow.up") {
                    sheet = .share((engine.catalog?.nodes ?? []).filter { $0.sourceId == item.id }.map(\.key))
                }
            }
            if let page = item.webPage.flatMap(URL.init(string:)), page.scheme?.hasPrefix("http") == true {
                Button(L10n.subWebPage, systemImage: "safari") { openURL(page) }
            }
            Button(L10n.actionDelete, systemImage: "trash", role: .destructive) { deleting = true }
        }
        .labelStyle(.iconOnly)
        .frame(minWidth: 44, minHeight: 44)
        .buttonStyle(.borderless)
    }
}

private struct QuotaBar: View {
    let quota: Quota

    private var share: Double { quota.total > 0 ? min(1, Double(quota.used) / Double(quota.total)) : 0 }

    var body: some View {
        VStack(spacing: Space.xs) {
            if quota.total > 0 {
                ProgressView(value: share)
                    .tint(share >= 0.95 ? .signalPoor : share >= 0.8 ? .signalFair : nil)
            }
            HStack {
                Text(quota.total > 0 ? L10n.subQuota(Bytes.size(quota.used), Bytes.size(quota.total)) : Bytes.size(quota.used))
                Spacer()
                if let expires = quota.expires {
                    let isOver = Date(timeIntervalSince1970: TimeInterval(expires)) < .now
                    Text(isOver ? L10n.subExpired(Times.date(expires)) : L10n.subExpires(Times.date(expires)))
                        .foregroundStyle(isOver ? Color.signalPoor : .secondary)
                }
            }
            .font(.footnote.monospacedDigit())
            .foregroundStyle(.secondary)
        }
    }
}

struct SubscriptionEditor: View {
    let id: String?
    let url: String
    let name: String

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var draft: SubscriptionDraft?
    @State private var isRemote = true
    @State private var saving = false
    @State private var problem: (kind: InvalidInput?, text: String)?

    private static let intervals: [UInt32] = [60, 180, 360, 720, 1440, 2880]

    var body: some View {
        Form {
            if let bound = Binding($draft) { fields(bound) }
        }
        .navigationTitle(id == nil ? L10n.subNew : L10n.subEdit)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
            ToolbarItem(placement: .confirmationAction) { Button(L10n.actionSave, action: save).disabled(draft == nil || saving) }
        }
        .onChange(of: draft) { problem = nil }
        .task { await load() }
    }

    @ViewBuilder
    private func fields(_ draft: Binding<SubscriptionDraft>) -> some View {
        Section {
            if isRemote {
                Field(title: L10n.subUrl, text: draft.url, prompt: "https://", error: error(.url))
            }
            Field(title: L10n.subName, text: draft.name, keyboard: .default)
            if let problem, problem.kind == nil { Text(problem.text).foregroundStyle(Color.signalPoor) }
        } footer: {
            if isRemote { Text(L10n.subNameHint) }
        }
        if isRemote {
            Section {
                Toggle(L10n.subAutoUpdate, isOn: draft.autoUpdate)
                if draft.wrappedValue.autoUpdate {
                    Picker(L10n.subInterval, selection: draft.intervalMin) {
                        ForEach(Set(Self.intervals + [draft.wrappedValue.intervalMin]).filter { $0 > 0 }.sorted(), id: \.self) {
                            Text(Times.interval($0)).tag($0)
                        }
                    }
                }
                Toggle(L10n.subUpdateOnStart, isOn: draft.updateOnStart)
            }
        }
        Section {
            if isRemote {
                Picker(L10n.subRoute, selection: draft.route) {
                    Text(L10n.subRouteAuto).tag(UpdateRoute.auto)
                    Text(L10n.subRouteDirect).tag(UpdateRoute.direct)
                    Text(L10n.subRouteProxy).tag(UpdateRoute.proxy)
                }
                Field(title: L10n.subUserAgent, text: draft.userAgent)
            }
            Field(title: L10n.subInclude, text: draft.include, error: error(.regex))
            Field(title: L10n.subExclude, text: draft.exclude, error: error(.regex))
        } header: {
            Text(L10n.subAdvanced)
        } footer: {
            Text(L10n.subRegexHint)
        }
    }

    private func error(_ kind: InvalidInput) -> String? {
        problem?.kind == kind ? problem?.text : nil
    }

    private func load() async {
        guard draft == nil else { return }
        if let id {
            guard let found = await engine.attempt({ try $0.subscriptionDraft(id: id) }) else { return dismiss() }
            isRemote = !found.url.isEmpty
            draft = found
        } else {
            let interval = (try? await engine.call { $0.settings().subscriptionIntervalMin }) ?? 720
            draft = SubscriptionDraft(name: name, url: url, intervalMin: interval, route: .auto)
        }
    }

    private func save() {
        guard let wanted = draft else { return }
        saving = true
        Task {
            defer { saving = false }
            do {
                _ = try await engine.call { try $0.saveSubscription(draft: wanted, content: nil) }
                dismiss()
            } catch {
                problem = (invalidKind(error), describe(error))
            }
        }
    }
}

/// Which field an error is about, if the engine named one.
func invalidKind(_ error: Error) -> InvalidInput? {
    if case let EngineError.Invalid(kind) = error { return kind }
    return nil
}
