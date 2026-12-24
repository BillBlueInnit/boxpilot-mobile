import XCTest

/// What every UI test needs. The simulator has no packet tunnel, so nothing
/// here connects.
class AppTestCase: XCTestCase {
    /// The tabs by their symbol, which is the same in every language.
    enum Tab: String, CaseIterable {
        case home = "house"
        case nodes = "globe.asia.australia"
        case rules = "point.topleft.down.to.point.bottomright.curvepath"
        case settings = "gearshape"
    }

    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
    }

    func select(_ tab: Tab) {
        let named = app.buttons[tab.rawValue].firstMatch
        if named.waitForExistence(timeout: 20) { return named.tap() }
        // An iPad may leave the symbols out; the order is the same.
        let placed = app.tabBars.buttons.element(boundBy: Tab.allCases.firstIndex(of: tab)!)
        XCTAssertTrue(placed.exists, "no tab \(tab)")
        placed.tap()
    }

    func row(_ name: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
    }

    /// Lists only hold the rows on screen, so a row further down has to be
    /// scrolled to before it exists.
    func open(_ name: String) {
        let row = row(name)
        _ = row.waitForExistence(timeout: 3)
        for _ in 0 ..< 6 where !(row.exists && row.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(row.exists, "no row \(name)")
        row.tap()
    }

    func back() {
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }
}

/// Walks through the real app.
final class JourneyTests: AppTestCase {
    func testEveryPageOpens() throws {
        // One run should name every page that has a problem.
        continueAfterFailure = true
        select(.settings)
        for page in ["Network and DNS", "Node testing", "Subscriptions and rule sources", "Appearance", "Data", "About"] {
            open(page)
            XCTAssertTrue(app.navigationBars[page].waitForExistence(timeout: 5), page)
            try audit()
            back()
        }
        select(.rules)
        for page in ["Rule sets", "Text rules", "Node pools"] {
            open(page)
            XCTAssertTrue(app.navigationBars[page].waitForExistence(timeout: 5), page)
            try audit()
            back()
        }
        select(.home)
        for page in ["Connections", "Logs", "Diagnostics"] {
            open(page)
            XCTAssertTrue(app.navigationBars[page].waitForExistence(timeout: 5), page)
            back()
        }
    }

    func testARuleIsAddedAndDeleted() throws {
        select(.rules)
        open("Add rule")
        let kind = app.buttons["condition-0"]
        XCTAssertTrue(kind.waitForExistence(timeout: 5))
        // The menu shows a symbol; a screen reader has to hear the kind.
        XCTAssertEqual(kind.value as? String, "Service")
        try audit()
        kind.tap()
        app.buttons["Domain suffix"].tap()
        let field = app.textFields["Domain suffix"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("office.example")
        open("Direct")
        app.buttons["Save"].tap()
        open("office.example")
        open("Delete")
        app.alerts.buttons["Delete"].tap()
        XCTAssertTrue(row("office.example").waitForNonExistence(timeout: 5))
    }

    /// Names, sizes and contrast, as far as the system can judge them.
    private func audit() throws {
        try app.performAccessibilityAudit(for: [.sufficientElementDescription, .hitRegion, .trait])
    }
}
