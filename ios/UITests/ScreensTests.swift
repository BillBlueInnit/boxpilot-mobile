import XCTest

/// Pictures of the app with nodes in it, for people to look at. They need a
/// subscription to load: `BOXPILOT_SUBSCRIPTION` holds its address.
final class ScreensTests: AppTestCase {
    private var step = 0

    private func picture(_ name: String) {
        step += 1
        // Lets transitions end; a picture halfway through one shows nothing.
        Thread.sleep(forTimeInterval: 1)
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = String(format: "%02d-%@", step, name)
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    func testScreens() throws {
        guard let address = ProcessInfo.processInfo.environment["BOXPILOT_SUBSCRIPTION"] else {
            throw XCTSkip("BOXPILOT_SUBSCRIPTION is not set")
        }
        var link = URLComponents(string: "clash://install-config")!
        link.queryItems = [URLQueryItem(name: "url", value: address), URLQueryItem(name: "name", value: "Test Provider")]
        app.open(try XCTUnwrap(link.url))
        let save = app.buttons["Save"]
        XCTAssertTrue(save.waitForExistence(timeout: 10))
        save.tap()

        select(.nodes)
        // A node is read out after its region.
        let node = app.buttons.matching(NSPredicate(format: "label CONTAINS 'US West 01'")).firstMatch
        XCTAssertTrue(node.waitForExistence(timeout: 20), "the subscription did not load")
        node.tap()
        picture("nodes")
        app.buttons["Groups"].tap()
        picture("groups")
        app.buttons["Subscriptions"].tap()
        picture("subscriptions")

        select(.home)
        picture("home")
        select(.rules)
        picture("rules")
        open("Rule sets")
        picture("rule-sets")
        select(.settings)
        open("Network and DNS")
        picture("network")

        // The other end of what has to fit: Chinese, dark, and large text.
        app.terminate()
        app.launchArguments = [
            "-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN", "-theme", "dark",
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityM",
        ]
        app.launch()
        for tab in [Tab.home, .nodes, .rules, .settings] {
            select(tab)
            picture("large-dark-\(tab)")
        }
    }
}
