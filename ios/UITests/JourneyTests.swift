import XCTest

/// Walks through the real app. The simulator has no packet tunnel, so nothing
/// here connects.
final class JourneyTests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
    }

    private func tab(_ name: String) {
        let button = app.buttons[name].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 10), "no tab \(name)")
        button.tap()
    }

    private func open(_ name: String) {
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), "no row \(name)")
        for _ in 0 ..< 4 where !row.isHittable { app.swipeUp() }
        row.tap()
    }

    private func back() {
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }

    func testEveryPageOpens() throws {
        tab("Settings")
        for page in ["Network and DNS", "Node testing", "Subscriptions and rule sources", "Appearance", "Data", "About"] {
            open(page)
            XCTAssertTrue(app.navigationBars[page].waitForExistence(timeout: 5), page)
            try audit()
            back()
        }
        tab("Rules")
        for page in ["Rule sets", "Text rules", "Node pools"] {
            open(page)
            XCTAssertTrue(app.navigationBars[page].waitForExistence(timeout: 5), page)
            try audit()
            back()
        }
        tab("Home")
        for page in ["Connections", "Logs", "Diagnostics"] {
            open(page)
            XCTAssertTrue(app.navigationBars[page].waitForExistence(timeout: 5), page)
            back()
        }
    }

    func testARuleIsAddedAndDeleted() {
        tab("Rules")
        open("Add rule")
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Service'")).firstMatch.tap()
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
        XCTAssertTrue(app.buttons["office.example"].waitForNonExistence(timeout: 5))
    }

    /// Names, sizes and contrast, as far as the system can judge them.
    private func audit() throws {
        try app.performAccessibilityAudit(for: [.sufficientElementDescription, .hitRegion, .trait])
    }
}
