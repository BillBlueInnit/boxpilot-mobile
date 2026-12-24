import SwiftUI

struct TextRulesPage: View {
    @Environment(EngineClient.self) private var engine
    @Environment(\.open) private var open
    @State private var rules: [TextRule]?
    @State private var groups: [TextRuleGroup] = []
    @State private var editing: Editing?

    enum Editing: Identifiable, Hashable {
        case rule(TextRuleDraft)
        case group(TextRuleGroup)
        var id: Self { self }
    }

    private static let new = Editing.rule(TextRuleDraft(kind: .domainSuffix, value: "", target: "proxy"))

    var body: some View {
        List {
            let all = rules ?? []
            let loose = all.filter { $0.group == nil }
            if !loose.isEmpty { Section { ForEach(loose, id: \.line, content: row) } }
            ForEach(groups, id: \.id) { group in
                Section {
                    LinkRow(title: group.name, detail: summary(group), symbol: "doc.text") { editing = .group(group) }
                    ForEach(all.filter { $0.group == group.id }, id: \.line, content: row)
                }
            }
        }
        .onPage()
        .overlay {
            if rules?.isEmpty == true, groups.isEmpty {
                ContentUnavailableView {
                    Label(L10n.textEmpty, systemImage: "doc.text")
                } description: {
                    Text(L10n.textOrder)
                } actions: {
                    Button(L10n.rulesAdd) { editing = Self.new }.buttonStyle(.borderedProminent)
                }
            }
        }
        .navigationTitle(L10n.rulesText)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button(L10n.textEditSource, systemImage: "square.and.pencil") { open(.source(ruleSet: nil)) }
                Menu(L10n.actionAdd, systemImage: "plus") {
                    Button(L10n.rulesAdd) { editing = Self.new }
                    Button(L10n.textGroupNew) { editing = .group(TextRuleGroup(name: "", target: "proxy")) }
                }
            }
        }
        .task(id: engine.routingRevision) {
            let new = try? await engine.call { ($0.textRules(), $0.textRuleGroups()) }
            if !Task.isCancelled, let new {
                rules = new.0
                groups = new.1
            }
        }
        .sheet(item: $editing) { item in
            NavigationStack {
                switch item {
                case let .rule(draft): TextRuleForm(initial: draft, groups: groups)
                case let .group(group): TextGroupForm(initial: group)
                }
            }
            .showsMessages()
        }
    }

    private func summary(_ group: TextRuleGroup) -> String {
        [group.enabled ? nil : L10n.labelDisabled, targetText(group.target), group.ownGroup ? L10n.setsOwnGroup : nil]
            .compactMap { $0 }.joined(separator: " · ")
    }

    private func row(_ rule: TextRule) -> some View {
        LinkRow(
            title: rule.value.isEmpty ? rule.raw : rule.value,
            detail: detail(rule),
            detailColor: rule.error == nil ? .secondary : .signalPoor
        ) {
            // A line the core cannot read has no fields to edit, only its text.
            if let kind = rule.kind {
                editing = .rule(TextRuleDraft(
                    line: rule.line, kind: kind, value: rule.value, target: rule.target, enabled: rule.enabled, group: rule.group
                ))
            } else {
                open(.source(ruleSet: nil))
            }
        }
        .swipeActions {
            Button(L10n.actionDelete, systemImage: "trash", role: .destructive) { engine.run { try $0.removeTextRule(line: rule.line) } }
        }
    }

    private func detail(_ rule: TextRule) -> String {
        if rule.error != nil { return L10n.errorContent }
        if !rule.enabled { return L10n.labelDisabled }
        // Its group's row says where it goes.
        return [rule.kind?.label, rule.group == nil ? targetText(rule.target) : nil].compactMap { $0 }.joined(separator: " · ")
    }
}

private struct TextRuleForm: View {
    let initial: TextRuleDraft
    let groups: [TextRuleGroup]

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var draft: TextRuleDraft
    @State private var problem: String?

    init(initial: TextRuleDraft, groups: [TextRuleGroup]) {
        self.initial = initial
        self.groups = groups
        _draft = State(initialValue: initial)
    }

    var body: some View {
        Form {
            Section {
                Picker(L10n.ruleMatch, selection: $draft.kind) {
                    ForEach(TextRuleKind.allCases.filter { $0.isUseful || $0 == initial.kind }, id: \.self) { Text($0.label).tag($0) }
                }
                Field(title: draft.kind.label, text: $draft.value, error: problem)
            }
            Section {
                if !groups.isEmpty {
                    Picker(L10n.textGroup, selection: $draft.group) {
                        Text(L10n.labelNone).tag(String?.none)
                        ForEach(groups, id: \.id) { Text($0.name).tag(String?.some($0.id)) }
                    }
                }
                if draft.group == nil { TargetPicker(target: $draft.target) }
                if initial.line != nil { Toggle(L10n.ruleEnabled, isOn: $draft.enabled) }
            }
            if let line = initial.line {
                OrderSection { delta in
                    act { try $0.moveTextRule(line: line, delta: delta) }
                } onDelete: {
                    act { try $0.removeTextRule(line: line) }
                }
            }
        }
        .navigationTitle(initial.line == nil ? L10n.ruleNew : L10n.ruleEdit)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button(L10n.actionSave, action: save).disabled(draft.value.isEmpty || draft == initial)
            }
        }
        .onChange(of: draft) { problem = nil }
    }

    /// A move changes the line this form is about, so it ends here too.
    private func act(_ body: @escaping @Sendable (BoxPilot) throws -> Void) {
        Task { if await engine.attempt({ try body($0) }) != nil { dismiss() } }
    }

    private func save() {
        let wanted = draft
        Task {
            do {
                try await engine.call { try $0.saveTextRule(draft: wanted) }
                dismiss()
            } catch {
                problem = describe(error)
            }
        }
    }
}

private struct TextGroupForm: View {
    let initial: TextRuleGroup

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var group: TextRuleGroup
    @State private var problem: String?

    init(initial: TextRuleGroup) {
        self.initial = initial
        _group = State(initialValue: initial)
    }

    private var isKnown: Bool { !initial.id.isEmpty }

    var body: some View {
        Form {
            Section { Field(title: L10n.subName, text: $group.name, error: problem, keyboard: .default) }
            Section {
                TargetPicker(target: $group.target, own: group.name)
                    .onChange(of: group.target) { _, new in if new == "reject" { group.ownGroup = false } }
                if group.target != "reject" {
                    Toggle(isOn: $group.ownGroup) { RowText(title: L10n.setsOwnGroup, detail: L10n.setsOwnGroupDesc) }
                }
                if isKnown { Toggle(L10n.ruleEnabled, isOn: $group.enabled) }
            } footer: {
                if isKnown { Text(L10n.textGroupDeleteNote) }
            }
            if isKnown {
                OrderSection { [id = initial.id] delta in
                    engine.run { $0.moveTextRuleGroup(id: id, delta: delta) }
                } onDelete: {
                    let id = initial.id
                    Task { if await engine.attempt({ try $0.removeTextRuleGroup(id: id) }) != nil { dismiss() } }
                }
            }
        }
        .navigationTitle(isKnown ? L10n.textGroupEdit : L10n.textGroupNew)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button(L10n.actionSave, action: save).disabled(group.name.isEmpty || group == initial)
            }
        }
        .onChange(of: group) { problem = nil }
    }

    private func save() {
        let wanted = group
        Task {
            do {
                _ = try await engine.call { try $0.saveTextRuleGroup(group: wanted) }
                dismiss()
            } catch {
                problem = describe(error)
            }
        }
    }
}

private struct OrderSection: View {
    let onMove: (Int32) -> Void
    let onDelete: () -> Void

    var body: some View {
        Section {
            Button(L10n.subMoveUp, systemImage: "arrow.up") { onMove(-1) }
            Button(L10n.subMoveDown, systemImage: "arrow.down") { onMove(1) }
            Button(L10n.actionDelete, systemImage: "trash", role: .destructive, action: onDelete)
        }
    }
}

/// A plain text editor for the rule list ([ruleSet] nil) or one rule-set.
struct SourceEditor: View {
    let ruleSet: String?

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var original: String?
    @State private var text = ""
    @State private var error: String?
    @State private var discarding = false

    var body: some View {
        VStack(alignment: .leading, spacing: Space.sm) {
            if let error {
                Text(error).font(.footnote).foregroundStyle(Color.signalPoor)
            } else if ruleSet == nil {
                Text(L10n.textFormatHint).font(.footnote).foregroundStyle(.secondary)
            }
            TextEditor(text: $text)
                .font(.callout.monospaced())
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
                .disabled(original == nil)
                .scrollContentBackground(.hidden)
                .padding(Space.sm)
                .background(Color.card, in: .rect(cornerRadius: Space.corner))
        }
        .padding(Space.lg)
        .background(Color.page)
        .navigationTitle(ruleSet == nil ? L10n.rulesText : L10n.setsEditContent)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(L10n.actionCancel) { if isChanged { discarding = true } else { dismiss() } }
            }
            ToolbarItem(placement: .confirmationAction) { Button(L10n.actionSave, action: save).disabled(!isChanged) }
        }
        .alert(L10n.textDiscardTitle, isPresented: $discarding) {
            Button(L10n.actionCancel, role: .cancel) {}
            Button(L10n.textDiscard, role: .destructive) { dismiss() }
        }
        .task {
            guard original == nil else { return }
            let ruleSet = self.ruleSet
            do {
                let loaded = try await engine.call { engine in
                    if let ruleSet { try engine.ruleSetSource(id: ruleSet) } else { engine.textRulesSource() }
                }
                text = loaded
                original = loaded
            } catch {
                self.error = describe(error)
            }
        }
    }

    private var isChanged: Bool { original != nil && text != original }

    private func save() {
        let (edited, ruleSet) = (self.text, self.ruleSet)
        Task {
            do {
                try await engine.call { engine in
                    if let ruleSet {
                        try engine.setRuleSetSource(id: ruleSet, text: edited)
                    } else {
                        try engine.setTextRulesSource(text: edited)
                    }
                }
                dismiss()
            } catch {
                self.error = describe(error)
            }
        }
    }
}
