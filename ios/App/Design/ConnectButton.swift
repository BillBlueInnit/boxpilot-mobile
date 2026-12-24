import SwiftUI

enum ConnectState { case off, busy, on, failed }

/// BoxPilot's paper plane, the same outline as the app icon.
struct Plane: Shape {
    func path(in rect: CGRect) -> Path {
        let points: [(CGFloat, CGFloat)] = [(0, 0.483), (1, 0), (0.633, 1), (0.433, 0.603)]
        var path = Path()
        path.addLines(points.map { CGPoint(x: rect.minX + $0.0 * rect.width, y: rect.minY + $0.1 * rect.height) })
        path.closeSubpath()
        return path
    }
}

/// A circle whose edge grows twelve soft lobes as `bloom` goes to 1.
private struct Flower: Shape {
    var bloom: CGFloat

    var animatableData: CGFloat {
        get { bloom }
        set { bloom = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let radius = min(rect.width, rect.height) / 2
        var path = Path()
        let steps = 240
        for step in 0 ... steps {
            let angle = CGFloat(step) / CGFloat(steps) * 2 * .pi
            let r = radius * (1 - bloom * 0.035 * (1 - cos(12 * angle)))
            let point = CGPoint(x: rect.midX + r * cos(angle), y: rect.midY + r * sin(angle))
            if step == 0 { path.move(to: point) } else { path.addLine(to: point) }
        }
        path.closeSubpath()
        return path
    }
}

/// The one control the home page is about. Shape, colour and words change
/// together, so the state never depends on colour alone.
struct ConnectButton: View {
    let state: ConnectState
    let label: String
    let status: String
    let action: () -> Void

    @Environment(\.accent) private var accent
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private let size: CGFloat = 184

    var body: some View {
        Button(action: action) {
            VStack(spacing: Space.md) {
                Plane()
                    .frame(width: 56, height: 56)
                    .rotationEffect(.degrees(state == .on ? -10 : 0))
                    .offset(y: state == .on ? -6 : 0)
                Text(label)
                    .font(.headline)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .frame(maxWidth: size * 0.62)
            }
            .foregroundStyle(foreground)
            .frame(width: size, height: size)
            .background { shape }
            .contentShape(.circle)
        }
        .buttonStyle(Pressed())
        .animation(reduceMotion ? nil : .smooth(duration: 0.5), value: state)
        .sensoryFeedback(.impact, trigger: state == .on)
        .accessibilityLabel(label)
        .accessibilityValue(status)
        .accessibilityIdentifier("connect")
    }

    @ViewBuilder private var shape: some View {
        if state == .busy, !reduceMotion {
            // One lobe of twelve looks like the next, so it can stop anywhere.
            TimelineView(.animation) { context in
                let turn = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 9) / 9
                Flower(bloom: 1).fill(background).rotationEffect(.degrees(turn * 360))
            }
        } else {
            Flower(bloom: state == .on || state == .busy ? 1 : 0).fill(background)
        }
    }

    private var background: Color {
        switch state {
        case .off, .busy: accent.opacity(0.18)
        case .on: accent
        case .failed: .signalPoor.opacity(0.18)
        }
    }

    private var foreground: Color {
        switch state {
        case .off, .busy: accent
        case .on: .white
        case .failed: .signalPoor
        }
    }

    private struct Pressed: ButtonStyle {
        func makeBody(configuration: Configuration) -> some View {
            configuration.label
                .scaleEffect(configuration.isPressed ? 0.95 : 1)
                .animation(.snappy(duration: 0.2), value: configuration.isPressed)
        }
    }
}
