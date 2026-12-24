import SwiftUI

/// The two-letter region code of a node. A globe stands for "not known yet".
struct RegionBadge: View {
    let code: String?

    var body: some View {
        SwiftUI.Group {
            if let code {
                Text(code)
                    .font(.caption.weight(.semibold))
                    .accessibilityLabel(regionName(code))
            } else {
                Image(systemName: "globe").font(.caption).accessibilityHidden(true)
            }
        }
        .frame(minWidth: 36, minHeight: 26)
        .background(Color(uiColor: .tertiarySystemFill), in: .rect(cornerRadius: 8))
        .foregroundStyle(.secondary)
    }
}

struct LatencyLabel: View {
    let latency: Latency

    var body: some View {
        if let label {
            Text(label.text)
                .font(.subheadline.monospacedDigit())
                .foregroundStyle(label.color)
        }
    }

    private var label: (text: String, color: Color)? {
        switch latency {
        case .unknown: return nil
        case .testing: return (L10n.nodesTesting, .secondary)
        case .unreachable: return (L10n.nodesUnreachable, .signalPoor)
        case let .measured(ms):
            return (L10n.unitMs(ms), ms < 200 ? .signalGood : ms < 500 ? .signalFair : .signalPoor)
        }
    }
}

/// A title with a line of explanation below it, as used in every list.
struct RowText: View {
    let title: String
    var detail: String?
    var detailColor: Color = .secondary
    var lines = 3

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).foregroundStyle(.primary).lineLimit(2)
            if let detail, !detail.isEmpty {
                Text(detail).font(.subheadline).foregroundStyle(detailColor).lineLimit(lines)
            }
        }
        .multilineTextAlignment(.leading)
    }
}

/// Opens something; [value] previews what is set there.
struct LinkRow: View {
    let title: String
    var detail: String?
    var detailColor: Color = .secondary
    var value: String?
    var symbol: String?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: Space.md) {
                if let symbol { RowSymbol(symbol) }
                RowText(title: title, detail: detail, detailColor: detailColor)
                Spacer(minLength: Space.sm)
                if let value { Text(value).foregroundStyle(.secondary).lineLimit(1) }
                Chevron()
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

struct Chevron: View {
    var body: some View {
        Image(systemName: "chevron.forward")
            .font(.footnote.weight(.semibold))
            .foregroundStyle(.tertiary)
            .accessibilityHidden(true)
    }
}

struct RowSymbol: View {
    let name: String
    let color: Color?

    /// Without a colour it takes the accent.
    init(_ name: String, color: Color? = nil) {
        self.name = name
        self.color = color
    }

    var body: some View {
        Image(systemName: name)
            .foregroundStyle(color.map(AnyShapeStyle.init) ?? AnyShapeStyle(.tint))
            .frame(width: 26)
            .accessibilityHidden(true)
    }
}

/// A choice from a menu with its explanation below. As part of the label the
/// explanation would push the value onto a line of its own.
struct PickerRow<Value: Hashable, Options: View>: View {
    let title: String
    let detail: String?
    let selection: Binding<Value>
    @ViewBuilder let options: () -> Options

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Picker(title, selection: selection, content: options)
            if let detail { Text(detail).font(.subheadline).foregroundStyle(.secondary) }
        }
    }
}

/// One of several exclusive options, or one of many with a check mark.
struct ChoiceRow: View {
    let title: String
    var detail: String?
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack {
                RowText(title: title, detail: detail)
                Spacer(minLength: Space.sm)
                Image(systemName: "checkmark")
                    .foregroundStyle(.tint)
                    .fontWeight(.semibold)
                    .opacity(selected ? 1 : 0)
                    .accessibilityHidden(true)
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// A node in a list.
struct NodeRow: View {
    let node: NodeInfo
    let metric: NodeMetric?
    let selected: Bool

    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        // Large text needs a second line more than the list needs to be short.
        let lines = textSize.isAccessibilitySize ? 3 : 1
        HStack(spacing: Space.md) {
            RegionBadge(code: node.region?.code)
            VStack(alignment: .leading, spacing: 2) {
                Text(node.title).fontWeight(selected ? .semibold : .regular).lineLimit(lines)
                Text(node.summary(metric)).font(.subheadline).foregroundStyle(.secondary).lineLimit(lines)
            }
            Spacer(minLength: Space.sm)
            VStack(alignment: .trailing, spacing: 2) {
                LatencyLabel(latency: metric?.speedTesting == true ? .testing : metric?.shownLatency ?? .unknown)
                mark
            }
            if selected {
                Image(systemName: "checkmark").foregroundStyle(.tint).fontWeight(.semibold).accessibilityHidden(true)
            }
        }
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }

    @ViewBuilder private var mark: some View {
        switch node.scope {
        case .dedicated: symbol("lock", L10n.scopeDedicated)
        case .manualOnly: symbol("hand.tap", L10n.scopeManual)
        case .groups: symbol("checklist", L10n.scopeGroups)
        case .shared: if node.favorite { symbol("star.fill", L10n.nodesFilterFavorites) }
        }
    }

    private func symbol(_ name: String, _ label: String) -> some View {
        Image(systemName: name).font(.caption).foregroundStyle(.secondary).accessibilityLabel(label)
    }
}

/// A form field with its error below it.
struct Field: View {
    let title: String
    @Binding var text: String
    var prompt: String?
    var error: String?
    var keyboard: UIKeyboardType = .URL

    var body: some View {
        VStack(alignment: .leading, spacing: Space.xs) {
            TextField(title, text: $text, prompt: prompt.map { Text($0) })
                .keyboardType(keyboard)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .accessibilityLabel(title)
            if let error {
                Text(error).font(.footnote).foregroundStyle(Color.signalPoor)
            }
        }
    }
}

/// Shows the engine's messages above whatever is on screen. Sheets cover the
/// page below, so each one needs its own.
private struct Messages: ViewModifier {
    @Environment(EngineClient.self) private var engine
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var transition: AnyTransition {
        reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity)
    }

    func body(content: Content) -> some View {
        content
            .overlay(alignment: .bottom) {
                if let message = engine.message {
                    Label(message.text, systemImage: message.isError ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(message.isError ? Color.signalPoor : .primary)
                        .padding(.horizontal, Space.lg)
                        .padding(.vertical, Space.md)
                        .background(.regularMaterial, in: .rect(cornerRadius: Space.corner))
                        .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
                        .padding(.horizontal, Space.lg)
                        .padding(.bottom, 64)
                        .transition(transition)
                        .onTapGesture { engine.message = nil }
                        .accessibilityHidden(true)
                }
            }
            .animation(.snappy, value: engine.message)
            .task(id: engine.message) {
                guard let shown = engine.message else { return }
                try? await Task.sleep(for: .seconds(shown.isError ? 5 : 3))
                if !Task.isCancelled, engine.message == shown { engine.message = nil }
            }
    }
}

extension View {
    func showsMessages() -> some View { modifier(Messages()) }

    /// For a list that can be empty: without rows it would turn white.
    func onPage() -> some View { scrollContentBackground(.hidden).background(Color.page) }
}

extension Binding {
    /// A binding that reads one value and sends every change to the engine,
    /// which answers with the new state.
    init(_ value: Value, set: @escaping (Value) -> Void) {
        self.init(get: { value }, set: set)
    }
}

/// Whether an optional value is there, for dialogs that show it.
extension Binding where Value == Bool {
    init<T>(isPresent optional: Binding<T?>) {
        self.init(get: { optional.wrappedValue != nil }, set: { if !$0 { optional.wrappedValue = nil } })
    }
}
