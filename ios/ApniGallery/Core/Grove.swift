import Foundation

/// Where someone stands: columns across, generations up from the oldest.
struct Spot: Equatable { var x: Double; var row: Int }
/// [stems] are trunks: who stands at the top, and the columns passed from the ground up.
struct Grove { var spots: [String: Spot] = [:]; var stems: [(ids: [String], xs: [Double])] = [] }

private let apart = 1.12 // columns between two partners
private final class Cell {
    let ids: [String], row: Int, born: Int
    var x = 0.0
    var up: [Cell] = [], down: [Cell] = []
    init(_ ids: [String], _ row: Int, _ born: Int) { self.ids = ids; self.row = row; self.born = born }
    var wide: Double { ids.isEmpty ? 0.4 : ids.count == 1 ? 1.04 : 1.04 + apart }
    func grow(_ u: Cell) { if !up.contains(where: { $0 === u }) { up.append(u); u.down.append(self) } }
}
private func middle(_ l: [Cell]) -> Double { l.reduce(0) { $0 + $1.x } / Double(l.count) }

/// Gives every person a place: couples side by side, children above their parents, as few crossing branches as a few sweeps can find.
func grove(_ all: [Relative]) -> Grove {
    if all.isEmpty { return Grove() }
    let by = Dictionary(all.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
    var rows: [String: Int] = [:]
    for seed in all where rows[seed.id] == nil {
        var part = [seed.id]; rows[seed.id] = 0
        var k = 0
        while k < part.count {
            let r = by[part[k]]!, at = rows[r.id]!
            k += 1
            func go(_ id: String, _ row: Int) { if by[id] != nil, rows[id] == nil { rows[id] = row; part.append(id) } }
            if let p = r.partner { go(p, at) }
            r.parents.forEach { go($0, at - 1) }
            for c in all where c.parents.contains(r.id) { go(c.id, at + 1) }
        }
        let low = part.map { rows[$0]! }.min()!
        part.forEach { rows[$0]! -= low }
    }
    var home: [String: Cell] = [:]
    var cells: [Cell] = []
    for r in all where home[r.id] == nil {
        let p = r.partner.flatMap { by[$0] }.flatMap { home[$0.id] == nil && rows[$0.id] == rows[r.id] && $0.id != r.id ? $0 : nil }
        let c = Cell([r.id] + (p.map { [$0.id] } ?? []), rows[r.id]!, r.born ?? p?.born ?? 9999)
        cells.append(c); c.ids.forEach { home[$0] = c }
    }
    for r in all { for p in r.parents { if let d = home[p], let u = home[r.id], d !== u { d.grow(u) } } }
    // A trunk that starts higher up still has to reach the ground, so it keeps a narrow place in every row below
    var trunks: [(Cell, [Cell])] = []
    for top in cells where top.down.isEmpty {
        var steps: [Cell] = []; var above = top
        for row in stride(from: top.row - 1, through: 0, by: -1) { let s = Cell([], row, 0); s.grow(above); steps.append(s); above = s }
        trunks.append((top, steps.reversed()))
    }
    for t in trunks { cells += t.1 }
    let last = cells.map(\.row).max()!
    var levels = (0...last).map { row in cells.filter { $0.row == row } }

    func settle(_ l: [Cell], _ want: [Double]) {
        // Closest to where each wants to be without overlapping: pool neighbours that push each other
        var edge = 0.0
        var offs: [Double] = []
        for (i, c) in l.enumerated() { if i > 0 { edge += (l[i - 1].wide + c.wide) / 2 }; offs.append(edge) }
        var sums: [(sum: Double, n: Int)] = []
        for i in l.indices {
            sums.append((want[i] - offs[i], 1))
            while sums.count > 1, sums[sums.count - 2].sum / Double(sums[sums.count - 2].n) > sums[sums.count - 1].sum / Double(sums[sums.count - 1].n) {
                let b = sums.removeLast(); sums[sums.count - 1].sum += b.sum; sums[sums.count - 1].n += b.n
            }
        }
        var i = 0
        for s in sums { for _ in 0..<s.n { l[i].x = s.sum / Double(s.n) + offs[i]; i += 1 } }
    }
    for l in levels { settle(l, l.map { _ in 0 }) }
    let lines = cells.flatMap { d in d.up.map { (d, $0) } }
    func cost() -> Double {
        var n = 0.0
        for i in lines.indices {
            let (a, b) = lines[i]; n += abs(a.x - b.x)
            for j in 0..<i { let (c, d) = lines[j]; if a.row == c.row, (a.x - c.x) * (b.x - d.x) < 0 { n += 50 } }
        }
        return n
    }
    var best = cells.map(\.x), least = Double.greatestFiniteMagnitude
    for turn in 0..<30 {
        let upward = turn % 2 == 0
        for k in upward ? Array(levels.indices) : levels.indices.reversed() {
            let sorted = levels[k].enumerated().map { (n, c) -> (n: Int, cell: Cell, want: Double) in
                let l = upward ? (c.down.isEmpty ? c.up : c.down) : (c.up.isEmpty ? c.down : c.up)
                return (n, c, l.isEmpty ? c.x : middle(l))
            }.sorted { a, b in // stable, so equal ones keep their order
                let p = (a.want * 20).rounded(), q = (b.want * 20).rounded()
                return p != q ? p < q : a.cell.born != b.cell.born ? a.cell.born < b.cell.born : a.n < b.n
            }
            levels[k] = sorted.map(\.cell)
            settle(levels[k], sorted.map(\.want))
        }
        for _ in 0..<12 { for l in levels { settle(l, l.map { c in let n = c.up + c.down; return n.isEmpty ? c.x : middle(n) }) } }
        let now = cost()
        if now < least - 0.01 { least = now; best = cells.map(\.x) }
    }
    for (i, c) in cells.enumerated() { c.x = best[i] }
    var out = Grove()
    for c in cells {
        if c.ids.count == 1 { out.spots[c.ids[0]] = Spot(x: c.x, row: c.row) }
        guard c.ids.count == 2 else { continue }
        // Each partner stands on the side their own parents are on
        func from(_ id: String) -> Double? { let l = by[id]!.parents.compactMap { home[$0] }; return l.isEmpty ? nil : middle(l) }
        let swap: Bool
        switch (from(c.ids[0]), from(c.ids[1])) {
        case let (a?, b?): swap = a > b
        case let (a?, nil): swap = a > c.x + 0.01
        case let (nil, b?): swap = b <= c.x + 0.01
        default: swap = false
        }
        out.spots[c.ids[swap ? 1 : 0]] = Spot(x: c.x - apart / 2, row: c.row)
        out.spots[c.ids[swap ? 0 : 1]] = Spot(x: c.x + apart / 2, row: c.row)
    }
    out.stems = trunks.map { ($0.0.ids, $0.1.map(\.x) + [$0.0.x]) }
    return out
}
