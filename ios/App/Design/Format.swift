import Foundation

enum Bytes {
    private static let units = ["B", "KB", "MB", "GB", "TB"]

    /// Three significant digits at most: 9.8 MB, 98 MB, 982 MB.
    static func size(_ bytes: UInt64, locale: Locale = .current) -> String {
        var value = Double(bytes)
        var unit = 0
        while value >= 999.5, unit < units.count - 1 {
            value /= 1024
            unit += 1
        }
        let digits = unit == 0 || value >= 99.95 ? 0 : 1
        let number = value.formatted(.number.precision(.fractionLength(0 ... digits)).locale(locale))
        return "\(number) \(units[unit])"
    }

    static func speed(_ bytesPerSecond: UInt64, locale: Locale = .current) -> String {
        size(bytesPerSecond, locale: locale) + "/s"
    }
}

enum Times {
    /// 0:42, 12:05, 1:04:09.
    static func clock(_ seconds: Int64) -> String {
        let s = max(0, seconds)
        let minutes = s / 60 % 60
        return s >= 3600
            ? String(format: "%lld:%02lld:%02lld", s / 3600, minutes, s % 60)
            : String(format: "%lld:%02lld", minutes, s % 60)
    }

    static func date(_ unixSeconds: Int64) -> String {
        Date(timeIntervalSince1970: TimeInterval(unixSeconds)).formatted(date: .abbreviated, time: .omitted)
    }

    /// "5 min ago"; days beyond a month read as a date.
    static func relative(_ unixSeconds: Int64?) -> String {
        guard let unixSeconds, unixSeconds > 0 else { return L10n.timeNever }
        let minutes = max(0, (Int64(Date().timeIntervalSince1970) - unixSeconds) / 60)
        switch minutes {
        case ..<1: return L10n.timeJustNow
        case ..<60: return L10n.timeMinutesAgo(minutes)
        case ..<(60 * 24): return L10n.timeHoursAgo(minutes / 60)
        case ..<(60 * 24 * 30): return L10n.timeDaysAgo(minutes / (60 * 24))
        default: return date(unixSeconds)
        }
    }

    /// 90 -> "90 min", 720 -> "12 h", 2880 -> "2 d".
    static func interval(_ minutes: UInt32) -> String {
        if minutes >= 1440, minutes % 1440 == 0 { return L10n.unitDays(minutes / 1440) }
        if minutes >= 60, minutes % 60 == 0 { return L10n.unitHours(minutes / 60) }
        return L10n.unitMinutes(minutes)
    }
}

/// The region's name in the user's language, or the code when there is none.
func regionName(_ code: String) -> String {
    Locale.current.localizedString(forRegionCode: code) ?? code
}

/// The name without a flag that repeats the region badge beside it. A flag that
/// says something else stays: the provider's claim and the measured exit differ.
func nodeTitle(_ name: String, region: String?) -> String {
    guard let region, region.count == 2 else { return name }
    let flag = String(String.UnicodeScalarView(region.uppercased().unicodeScalars.compactMap {
        UnicodeScalar(0x1F1E6 + $0.value - 65)
    }))
    guard name.hasPrefix(flag) else { return name }
    let rest = name.dropFirst(flag.count).trimmingCharacters(in: .whitespaces)
    return rest.isEmpty ? name : rest
}

extension NodeInfo {
    var title: String { nodeTitle(name, region: region?.code) }

    /// "Hysteria 2 · Provider · 12 MB/s": what helps to choose, no more.
    func summary(_ metric: NodeMetric?) -> String {
        var parts = [protocolName(self.protocol), local ? L10n.nodesLocal : source]
        if let speed = metric?.speed { parts.append(Bytes.speed(speed)) }
        return (parts + labels).joined(separator: " · ")
    }
}

extension NodeMetric {
    /// The value a node is judged by: a real request beats the URL test.
    var shownLatency: Latency {
        if latency == .testing || realLatency == .testing { return .testing }
        return realLatency == .unknown ? latency : realLatency
    }
}
