import Foundation

// Plain rules with no screen in them, the same as in the Android app. Tested by `swift test`.

// MARK: - The grid

struct Fit: Equatable { var from: Int; var until: Int; var height: Double }

/// Packs photos into full-width rows at their real shapes. [aspects] are width / height.
func justify(_ aspects: [Double], width: Double, target: Double, gap: Double) -> [Fit] {
    var out: [Fit] = []
    var from = 0
    var sum = 0.0
    for (i, a) in aspects.enumerated() {
        sum += a
        let room = width - gap * Double(i - from)
        guard sum * target >= room else { continue }
        // Close the row with or without this photo, whichever lands nearer the target height
        let with = room / sum
        let without = i > from ? (room + gap) / (sum - a) : .greatestFiniteMagnitude
        if without / target < target / with { out.append(Fit(from: from, until: i, height: without)); from = i; sum = a }
        else { out.append(Fit(from: from, until: i + 1, height: with)); from = i + 1; sum = 0 }
    }
    if from < aspects.count {
        let full = (width - gap * Double(aspects.count - from - 1)) / sum
        // A short last row stays natural size; a day with only a few photos shows them larger.
        out.append(Fit(from: from, until: aspects.count, height: min(full, target * (from == 0 ? 1.7 : 1.25))))
    }
    return out
}

func clock(_ ms: Int64) -> String {
    let s = (ms + 500) / 1000
    func two(_ n: Int64) -> String { n < 10 ? "0\(n)" : "\(n)" }
    return s >= 3600 ? "\(s / 3600):\(two(s / 60 % 60)):\(two(s % 60))" : "\(s / 60):\(two(s % 60))"
}

// MARK: - Dates

/// Years ago -> what was taken on this date then, most recent year first.
func memories(_ items: [Item], today: Date = Date(), calendar: Calendar = .gregorian) -> [(years: Int, items: [Item])] {
    let t = calendar.dateComponents([.year, .month, .day], from: today)
    var by: [Int: [Item]] = [:]
    for i in items {
        let d = calendar.dateComponents([.year, .month, .day], from: i.date)
        if d.month == t.month, d.day == t.day, d.year! < t.year! { by[t.year! - d.year!, default: []].append(i) }
    }
    return by.keys.sorted().map { ($0, by[$0]!) }
}

extension Calendar {
    /// Not the phone's own: someone may use the Indian or Buddhist calendar, the server counts in this one.
    static var gregorian: Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = .current; return c }
}

extension Day {
    /// This year's (or [year]'s) date; 29 February is kept on the 28th in short years.
    func date(in year: Int, _ calendar: Calendar = .gregorian) -> Date {
        let p = date.split(separator: "-").compactMap { Int($0) }
        let month = p.first ?? 1, day = p.last ?? 1
        let first = calendar.date(from: DateComponents(year: year, month: month, day: 1))!
        let most = calendar.range(of: .day, in: .month, for: first)!.count
        return calendar.date(from: DateComponents(year: year, month: month, day: min(day, most)))!
    }
    func next(_ today: Date = Date(), _ calendar: Calendar = .gregorian) -> Date {
        let start = calendar.startOfDay(for: today), year = calendar.component(.year, from: today)
        let d = date(in: year, calendar)
        return d < start ? date(in: year + 1, calendar) : d
    }
    func left(_ today: Date = Date(), _ calendar: Calendar = .gregorian) -> Int { calendar.dateComponents([.day], from: calendar.startOfDay(for: today), to: next(today, calendar)).day ?? 0 }
}

// MARK: - Search

/// Every word must match the start of some word, so "dec 2025 goa" narrows down.
func matches(_ text: String, _ query: String) -> Bool {
    query.lowercased().split(whereSeparator: { $0 == " " || $0 == "," }).allSatisfy { q in text.hasPrefix(q) || text.contains(" " + q) || (q.count > 3 && text.contains(q)) }
}

// MARK: - Family tree years

/// Is what was typed not a year that can be right? Empty is fine: often nobody knows.
func badYear(_ s: String, now: Int = Calendar.gregorian.component(.year, from: Date())) -> Bool { !s.isEmpty && !(1700...now).contains(Int(s) ?? 0) }
