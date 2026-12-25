import Observation
import SwiftUI

/// Every page behind the four tabs.
enum Route: Hashable, Identifiable {
    case subscription(id: String?, url: String, name: String)
    case rule(id: String?, service: String?, host: String?)
    case ruleSet(id: String?, source: String?)
    /// The text rules, or the content of one rule-set.
    case source(ruleSet: String?)
    case node(key: String)
    case group(tag: String)
    case routeTest, ruleSets, serviceLibrary, textRules, pools
    case connections, logs, diagnostics
    case network, tests, sources, appearance, data, configuration, updates, about, licenses

    var id: Self { self }

    /// Editors with Save and Cancel cover the page until one of them is chosen.
    var isEditor: Bool {
        switch self {
        case .subscription, .rule, .ruleSet, .source: true
        default: false
        }
    }
}

/// Where one tab is. On a wide screen the first page of `path` stands beside
/// the list instead of over it.
@MainActor
@Observable
final class Router {
    var path: [Route] = []
    var editor: Route?
    var isWide = false

    func open(_ route: Route, fromList: Bool) {
        if route.isEditor {
            editor = route
        } else if fromList, isWide {
            // The list chooses what is shown; it does not stack pages up.
            path = [route]
        } else {
            path.append(route)
        }
    }

    /// The pages on top of the first one, for the stack beside the list.
    var rest: [Route] {
        get { Array(path.dropFirst()) }
        set { path = Array(path.prefix(1)) + newValue }
    }
}

extension EnvironmentValues {
    /// Opens a page from wherever this view stands.
    @Entry var open: @MainActor (Route) -> Void = { _ in }

    /// What stands beside this list, on a screen wide enough for both.
    @Entry var shownBeside: Route?
    @Entry var hasRoomBeside = false
}

extension View {
    /// Marks the row whose page is open beside the list.
    func marked(when route: Route) -> some View { modifier(MarkedRow(route: route)) }
}

private struct MarkedRow: ViewModifier {
    let route: Route
    @Environment(\.shownBeside) private var shown
    @Environment(\.accent) private var accent

    func body(content: Content) -> some View {
        content
            .listRowBackground(shown == route ? accent.opacity(0.16) : nil)
            .accessibilityAddTraits(shown == route ? .isSelected : [])
    }
}

/// A tab: its first page, and what that opens. Over it on a phone, beside it
/// where both fit.
struct TabPage<Root: View>: View {
    var twoPane = true
    @ViewBuilder let root: () -> Root

    @State private var router = Router()

    var body: some View {
        GeometryReader { geometry in
            let wide = twoPane && geometry.size.width >= Space.twoPaneWidth
            SwiftUI.Group {
                if wide {
                    HStack(spacing: 0) {
                        NavigationStack { list }
                            .frame(width: geometry.size.width * 0.42)
                        Divider().ignoresSafeArea()
                        NavigationStack(path: $router.rest) {
                            first.navigationDestination(for: Route.self) { page($0) }
                        }
                        .id(router.path.first)
                    }
                } else {
                    NavigationStack(path: $router.path) {
                        list.navigationDestination(for: Route.self) { page($0) }
                    }
                }
            }
            .onChange(of: wide, initial: true) { router.isWide = wide }
        }
        .sheet(item: $router.editor) { EditorSheet(route: $0) }
    }

    private var list: some View {
        root()
            .environment(\.open) { router.open($0, fromList: true) }
            .environment(\.shownBeside, router.isWide ? router.path.first : nil)
            .environment(\.hasRoomBeside, router.isWide)
    }

    private func page(_ route: Route) -> some View {
        PageView(route: route).environment(\.open) { router.open($0, fromList: false) }
    }

    @ViewBuilder private var first: some View {
        if let route = router.path.first {
            page(route)
        } else {
            Plane()
                .fill(.quaternary)
                .frame(width: 72, height: 72)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color.page)
                .accessibilityHidden(true)
        }
    }
}

/// An editor over the page, with a stack of its own for what it opens.
private struct EditorSheet: View {
    let route: Route
    @State private var router = Router()

    var body: some View {
        NavigationStack(path: $router.path) {
            page(route).navigationDestination(for: Route.self) { page($0) }
        }
        .sheet(item: $router.editor) { EditorSheet(route: $0) }
        .showsMessages()
        .interactiveDismissDisabled()
    }

    private func page(_ route: Route) -> some View {
        PageView(route: route).environment(\.open) { router.open($0, fromList: false) }
    }
}

struct PageView: View {
    let route: Route

    var body: some View {
        switch route {
        case let .subscription(id, url, name): SubscriptionEditor(id: id, url: url, name: name)
        case let .rule(id, service, host): RuleEditor(id: id, service: service, host: host)
        case let .ruleSet(id, source): RuleSetEditor(id: id, source: source)
        case let .source(ruleSet): SourceEditor(ruleSet: ruleSet)
        case let .node(key): NodePage(key: key)
        case let .group(tag): GroupPage(tag: tag)
        case .routeTest: RouteTestPage()
        case .ruleSets: RuleSetsPage()
        case .serviceLibrary: ServiceLibraryPage()
        case .textRules: TextRulesPage()
        case .pools: PoolsPage()
        case .connections: ConnectionsPage()
        case .logs: LogsPage()
        case .diagnostics: DiagnosticsPage()
        case .network: NetworkSettingsPage()
        case .tests: TestSettingsPage()
        case .sources: SourceSettingsPage()
        case .appearance: AppearancePage()
        case .data: DataPage()
        case .configuration: ConfigurationPage()
        case .updates: UpdatesPage()
        case .about: AboutPage()
        case .licenses: LicensesPage()
        }
    }
}
