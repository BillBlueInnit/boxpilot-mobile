import SwiftUI
import UniformTypeIdentifiers

struct RuleSetsPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @State private var sets: [RuleSetInfo]?
    @State private var choosing = false
    @State private var importing = false

    var body: some View {
        List {
            Section { LinkRow(title: L10n.setsLibrary, symbol: "square.grid.2x2") { open(.serviceLibrary) } }
            if let sets {
                Section {
                    if sets.isEmpty { Text(L10n.setsEmpty).foregroundStyle(.secondary) }
                    ForEach(sets, id: \.id) { row($0) }.onMove(perform: move)
                } header: {
                    Text(L10n.setsMine)
                } footer: {
                    if !sets.isEmpty { Text(L10n.setsOrder) }
                }
            }
        }
        .navigationTitle(L10n.rulesSets)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if sets?.isEmpty == false {
                    Button(L10n.setsUpdateAll, systemImage: "arrow.clockwise") { engine.run { $0.updateRuleSets(ids: []) } }
                }
                Menu(L10n.actionAdd, systemImage: "plus") {
                    Button(L10n.setsAddLink, systemImage: "link") { open(.ruleSet(id: nil, source: nil)) }
                    Button(L10n.setsAddFile, systemImage: "folder") { choosing = true }
                    Button(L10n.setsImportAcl, systemImage: "square.and.arrow.down") { importing = true }
                }
            }
        }
        .task(id: engine.routingRevision) {
            if let new = try? await engine.call({ $0.ruleSets() }), !Task.isCancelled { sets = new }
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.item]) { result in
            if case let .success(file) = result { add(file) }
        }
        .sheet(isPresented: $importing) { AclSheet() }
    }

    private func row(_ set: RuleSetInfo) -> some View {
        HStack {
            LinkRow(
                title: set.name,
                detail: set.lastError ?? [
                    set.ownGroup ? L10n.setsOwnGroup : targetText(set.target),
                    set.lastUpdate == nil ? L10n.timeNever : set.ruleCount.map { L10n.countRules(Int($0)) },
                ].compactMap { $0 }.joined(separator: " · "),
                detailColor: set.lastError == nil ? .secondary : .signalPoor
            ) { open(.ruleSet(id: set.id, source: nil)) }
            if set.updating { ProgressView() }
            Toggle(set.name, isOn: Binding(set.enabled) { on in engine.run { $0.setRuleSetsEnabled(ids: [set.id], enabled: on) } })
                .labelsHidden()
        }
    }

    private func move(_ from: IndexSet, _ to: Int) {
        guard let source = from.first, let sets else { return }
        let delta = Int32((to > source ? to - 1 : to) - source)
        if delta != 0 { engine.run { $0.moveRuleSet(id: sets[source].id, delta: delta) } }
    }

    /// The engine reads local rule-sets again on every update, so it needs a
    /// copy it owns.
    private func add(_ file: URL) {
        let isScoped = file.startAccessingSecurityScopedResource()
        defer { if isScoped { file.stopAccessingSecurityScopedResource() } }
        let folder = SharedPaths().data.appendingPathComponent("imported", isDirectory: true)
        let name = file.lastPathComponent.replacingOccurrences(of: "[^\\p{L}\\p{N}._-]", with: "_", options: .regularExpression)
        let copy = folder.appendingPathComponent("\(Int(Date().timeIntervalSince1970 * 1000))-\(name.suffix(60))")
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try FileManager.default.copyItem(at: file, to: copy)
            open(.ruleSet(id: nil, source: copy.path))
        } catch {
            engine.show(L10n.errorContent, isError: true)
        }
    }
}

private struct AclSheet: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var source = ""
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(L10n.setsSource, text: $source, axis: .vertical)
                        .lineLimit(3 ... 8)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    if let error { Text(error).foregroundStyle(Color.signalPoor) }
                } footer: {
                    Text(L10n.setsImportAclDesc)
                }
            }
            .navigationTitle(L10n.setsImportAcl)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if busy { ProgressView() } else { Button(L10n.actionAdd, action: add).disabled(source.isEmpty) }
                }
            }
        }
    }

    private func add() {
        busy = true
        let text = source
        Task {
            defer { busy = false }
            do {
                let count = try await engine.call { try await $0.importAcl(source: text) }
                dismiss()
                engine.show(L10n.setsImported(Int(count)))
            } catch {
                self.error = describe(error)
            }
        }
    }
}

/// Where a rule-set or text rule sends its matches; [own] is its own group,
/// which cannot be the exit.
struct TargetPicker: View {
    @Binding var target: String
    var own: String?

    @Environment(EngineClient.self) private var engine

    var body: some View {
        let fixed = ["proxy", "direct", "reject"]
        let groups = engine.groups.map(\.tag).filter { $0 != "Proxy" && $0 != own }
        let extra = fixed.contains(target) || groups.contains(target) ? [] : [target]
        Picker(L10n.setsTarget, selection: $target) {
            ForEach(fixed + groups + extra, id: \.self) { Text(targetText($0)).tag($0) }
        }
    }
}

struct RuleSetEditor: View {
    let id: String?
    let source: String?

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @Environment(\.open) private var open
    @State private var existing: RuleSetInfo?
    @State private var draft: RuleSetDraft?
    @State private var problem: (kind: InvalidInput?, text: String)?
    @State private var deleting = false

    private static let formats: [(RuleFormat, String?)] = [
        (.auto, nil), (.singBoxBinary, "sing-box .srs"), (.singBoxSource, "sing-box .json"),
        (.clash, "Clash"), (.clashDomain, "Clash domain"), (.clashIpCidr, "Clash ipcidr"),
    ]

    /// A file the app copied has no address and no schedule to edit.
    private var isRemote: Bool { existing?.remote ?? (source == nil) }

    var body: some View {
        Form {
            if let bound = Binding($draft) { fields(bound) }
        }
        .navigationTitle(id == nil ? L10n.setsNew : L10n.setsEdit)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
            ToolbarItem(placement: .confirmationAction) { Button(L10n.actionSave, action: save).disabled(draft == nil) }
        }
        .onChange(of: draft) { problem = nil }
        .alert(L10n.setsDeleteTitle(existing?.name ?? ""), isPresented: $deleting) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.actionDelete, role: .destructive) {
                if let id { engine.run { $0.removeRuleSets(ids: [id]) } }
                dismiss()
            }
        }
        .task { await load() }
    }

    @ViewBuilder
    private func fields(_ draft: Binding<RuleSetDraft>) -> some View {
        Section {
            Field(title: L10n.subName, text: draft.name, error: error(.name), keyboard: .default)
            if isRemote { Field(title: L10n.setsSource, text: draft.source, prompt: "https://", error: error(.url)) }
            if let problem, problem.kind == nil { Text(problem.text).foregroundStyle(Color.signalPoor) }
        }
        Section {
            TargetPicker(target: draft.target, own: existing?.name)
                .onChange(of: draft.wrappedValue.target) { _, new in if new == "reject" { draft.wrappedValue.ownGroup = false } }
            if draft.wrappedValue.target != "reject" {
                Toggle(isOn: draft.ownGroup) { RowText(title: L10n.setsOwnGroup, detail: L10n.setsOwnGroupDesc) }
            }
        }
        Section {
            Picker(L10n.setsFormat, selection: draft.format) {
                ForEach(Self.formats, id: \.0) { Text($0.1 ?? L10n.setsFormatAuto).tag($0.0) }
            }
            if isRemote {
                Picker(L10n.subInterval, selection: draft.intervalHours) {
                    ForEach(Set([6, 12, 24, 72, 168, draft.wrappedValue.intervalHours]).filter { $0 > 0 }.sorted(), id: \.self) {
                        Text(Times.interval($0 * 60)).tag($0)
                    }
                }
            }
            if let id, existing?.editable == true {
                LinkRow(title: L10n.setsEditContent, symbol: "square.and.pencil") { open(.source(ruleSet: id)) }
            }
        }
        if id != nil {
            Section { Button(L10n.actionDelete, role: .destructive) { deleting = true } }
        }
    }

    private func error(_ kind: InvalidInput) -> String? {
        problem?.kind == kind ? problem?.text : nil
    }

    private func load() async {
        guard draft == nil else { return }
        guard let id else {
            let file = source.map { URL(fileURLWithPath: $0).deletingPathExtension().lastPathComponent }
            let name = file.map { $0.split(separator: "-", maxSplits: 1).last.map(String.init) ?? $0 }
            draft = RuleSetDraft(name: name ?? "", source: source ?? "", format: .auto, target: "proxy")
            return
        }
        guard let found = try? await engine.call({ engine in engine.ruleSets().first { $0.id == id } }) else { return dismiss() }
        existing = found
        draft = RuleSetDraft(
            id: found.id, name: found.name, source: found.source, format: found.format,
            target: found.target, intervalHours: found.intervalHours, ownGroup: found.ownGroup
        )
    }

    private func save() {
        guard let wanted = draft else { return }
        Task {
            do {
                _ = try await engine.call { try $0.saveRuleSet(draft: wanted) }
                dismiss()
            } catch {
                problem = (invalidKind(error), describe(error))
            }
        }
    }
}

/// Rule-sets for well-known services, one switch each.
struct ServiceLibraryPage: View {
    @Environment(EngineClient.self) private var engine
    @State private var services: [ServiceInfo] = []

    private static let categories: [(ServiceCategory, () -> String)] = [
        (.aiDev, { L10n.categoryAi }), (.streaming, { L10n.categoryStreaming }), (.socialGaming, { L10n.categorySocial }),
        (.domesticPlatforms, { L10n.categoryDomestic }), (.general, { L10n.categoryGeneral }),
    ]

    var body: some View {
        List {
            ForEach(Self.categories, id: \.0) { category, title in
                Section(title()) {
                    ForEach(services.filter { $0.category == category }, id: \.id) { service in
                        Toggle(isOn: Binding(service.added) { on in engine.run { $0.setServiceAdded(id: service.id, added: on) } }) {
                            RowText(title: service.name, detail: targetText(service.defaultTarget))
                        }
                    }
                }
            }
        }
        .navigationTitle(L10n.setsLibrary)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: engine.routingRevision) {
            if let new = try? await engine.call({ $0.services() }), !Task.isCancelled { services = new }
        }
    }
}
