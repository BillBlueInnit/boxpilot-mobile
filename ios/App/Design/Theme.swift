import SwiftUI

/// The spacing steps used everywhere; anything else is a mistake.
enum Space {
    static let xs: CGFloat = 4
    static let sm: CGFloat = 8
    static let md: CGFloat = 12
    static let lg: CGFloat = 16
    static let xl: CGFloat = 24

    /// Readable measure for the home page on wide screens.
    static let contentWidth: CGFloat = 640

    /// From this width a list and what it opens fit side by side.
    static let twoPaneWidth: CGFloat = 840

    static let corner: CGFloat = 20
}

/// Colours that carry a meaning. They follow light and dark by themselves.
extension Color {
    static let signalGood = Color.green
    static let signalFair = Color.orange
    static let signalPoor = Color.red
    static let upload = Color.teal
    static let card = Color(uiColor: .secondarySystemGroupedBackground)
    static let page = Color(uiColor: .systemGroupedBackground)
}

enum ThemeMode: String, CaseIterable, Identifiable {
    case system, light, dark

    var id: Self { self }

    var label: String {
        switch self {
        case .system: L10n.setThemeSystem
        case .light: L10n.setThemeLight
        case .dark: L10n.setThemeDark
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}

enum Accent: String, CaseIterable, Identifiable {
    case brand, teal, green, amber, rose

    var id: Self { self }

    var label: String {
        switch self {
        case .brand: L10n.setColorBrand
        case .teal: L10n.setColorTeal
        case .green: L10n.setColorGreen
        case .amber: L10n.setColorAmber
        case .rose: L10n.setColorRose
        }
    }

    var color: Color {
        switch self {
        case .brand: Color("AccentColor")
        case .teal: .teal
        case .green: .green
        case .amber: .orange
        case .rose: .pink
        }
    }
}

extension EnvironmentValues {
    /// The chosen accent as a colour, where `.tint` as a style is not enough.
    @Entry var accent: Color = Accent.brand.color
}

/// Keys of the values the app keeps itself; everything else is the engine's.
enum Preference {
    static let theme = "theme"
    static let accent = "accent"
}
