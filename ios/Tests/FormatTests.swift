@testable import BoxPilot
import XCTest

final class FormatTests: XCTestCase {
    private let english = Locale(identifier: "en_US")

    func testSizesKeepThreeDigitsAtMost() {
        XCTAssertEqual(Bytes.size(0, locale: english), "0 B")
        XCTAssertEqual(Bytes.size(999, locale: english), "999 B")
        XCTAssertEqual(Bytes.size(1000, locale: english), "1 KB")
        XCTAssertEqual(Bytes.size(10_276_045, locale: english), "9.8 MB")
        XCTAssertEqual(Bytes.size(102_760_448, locale: english), "98 MB")
        XCTAssertEqual(Bytes.speed(10_276_045, locale: Locale(identifier: "ru_RU")), "9,8 MB/s")
    }

    func testAClockGrowsHoursOnlyWhenNeeded() {
        XCTAssertEqual(Times.clock(-5), "0:00")
        XCTAssertEqual(Times.clock(42), "0:42")
        XCTAssertEqual(Times.clock(725), "12:05")
        XCTAssertEqual(Times.clock(3849), "1:04:09")
    }

    func testAFlagThatRepeatsTheRegionBadgeIsDropped() {
        XCTAssertEqual(nodeTitle("🇭🇰 香港 04", region: "HK"), "香港 04")
        // Measured elsewhere: the provider's claim stays visible.
        XCTAssertEqual(nodeTitle("🇭🇰 香港 04", region: "NL"), "🇭🇰 香港 04")
        XCTAssertEqual(nodeTitle("🇭🇰", region: "HK"), "🇭🇰")
        XCTAssertEqual(nodeTitle("Plain", region: "US"), "Plain")
        XCTAssertEqual(nodeTitle("🇺🇸 West", region: nil), "🇺🇸 West")
    }

    func testStringsTakeTheirArguments() {
        XCTAssertFalse(L10n.navHome.contains("nav_home"), "the string table is missing")
        XCTAssertTrue(L10n.unitMs(42).contains("42"))
        XCTAssertTrue(L10n.countNodes(3).contains("3"))
        XCTAssertNotEqual(L10n.countNodes(1), L10n.countNodes(1).replacingOccurrences(of: "1", with: "2"))
    }

    func testEveryLicenceHasItsText() throws {
        let list = try LicenseList.load()
        XCTAssertGreaterThan(list.components.count, 100)
        XCTAssertTrue(list.components.allSatisfy { $0.text.map(list.texts.indices.contains) ?? true })
    }
}
