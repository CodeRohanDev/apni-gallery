import UIKit

let vinePapers = [
    Paper("White", "सफ़ेद", 0xFFFFFF, 0x0F6B4F, 0x0B4F3C, 0xFFFFFF, [0x1E9A6A, 0x0F6B4F, 0x7CCB74], 0x0A2E27),
    Paper("Mint", "पुदीना", 0xCDF3E2, 0x0F6B4F, 0x0B4F3C, 0xCDF3E2, [0x1E9A6A, 0x0F6B4F, 0x62B55F], 0x0A2E27),
    Paper("Night", "रात", 0x08231F, 0x35B884, 0xB3125F, 0xFFFFFF, [0x35B884, 0x1B7F5E, 0xA5E07A], 0xFFFFFF),
]
private let magenta = paint(0xE0257F), rose = paint(0xFF7DB5), gold = paint(0xFFC94D)
private let head = faceSize * 1.38 // from the middle of an arch to its point

/// The family as a creeper hanging from a scalloped canopy: the oldest under the name, the youngest at the tips.
final class Vine: Poster {
    init(_ tree: [Relative], _ photos: [String: UIImage], _ title: String, _ paper: Paper) { super.init(tree, photos, title, paper, down: true) }
    private func pt(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: x, y: y) }

    /// Heart-shaped, like betel.
    private static let heart: CGPath = {
        let p = CGMutablePath(), root = CGPoint(x: 0.14, y: 0)
        p.move(to: root); p.addCurve(to: CGPoint(x: 1, y: 0), control1: CGPoint(x: -0.16, y: -0.5), control2: CGPoint(x: 0.42, y: -0.66))
        p.addCurve(to: root, control1: CGPoint(x: 0.42, y: 0.66), control2: CGPoint(x: -0.16, y: 0.5)); p.closeSubpath(); return p
    }()
    override var leafShape: CGPath { Self.heart }

    /// A window with a pointed arch.
    override func outline(_ x: Double, _ y: Double, _ s: Double) -> CGPath {
        let w = s * 0.94, r = s * 0.3, p = CGMutablePath(), tip = pt(x, y - s * 1.38)
        p.move(to: tip); p.addCurve(to: pt(x + w, y - s * 0.14), control1: pt(x + w * 0.16, y - s * 1.08), control2: pt(x + w, y - s * 0.92))
        p.addLine(to: pt(x + w, y + s - r)); p.addQuadCurve(to: pt(x + w - r, y + s), control: pt(x + w, y + s)); p.addLine(to: pt(x - w + r, y + s)); p.addQuadCurve(to: pt(x - w, y + s - r), control: pt(x - w, y + s))
        p.addLine(to: pt(x - w, y - s * 0.14)); p.addCurve(to: tip, control1: pt(x - w, y - s * 0.92), control2: pt(x - w * 0.16, y - s * 1.08)); p.closeSubpath()
        return p
    }
    override var fills: [(CGColor, CGColor)] { [(gold, paint(0x0A2E27)), (paint(0xFFC2DA), paint(0x0A2E27)), (paint(0xBFEFA8), paint(0x0A2E27)), (paint(0xB3125F), paint(0xFFFFFF))] }
    override func garland(_ g: CGContext, _ x: Double, _ y: Double) { for k in 0...14 { let t = Double(k) / 7 - 1; bloom(g, x + t * (faceSize - 4), y - 12 + (1 - t * t) * (faceSize + 6), 6.4) } }

    /// Bougainvillea: three papery petals around a small heart.
    private func petals(_ g: CGContext, _ x: Double, _ y: Double, _ r: Double, _ turn: Double, _ color: CGColor = magenta) {
        let p = CGMutablePath()
        p.move(to: .zero); p.addCurve(to: pt(0, -r * 1.25), control1: pt(-r * 0.95, -r * 0.45), control2: pt(-r * 0.5, -r * 1.15)); p.addCurve(to: .zero, control1: pt(r * 0.5, -r * 1.15), control2: pt(r * 0.95, -r * 0.45)); p.closeSubpath()
        g.turned(x, y, turn) {
            for k in 0..<3 { g.turned(0, 0, Double(k) * 120) { g.shape(p, color); g.stroke(pt(0, -r * 0.35), pt(0, -r * 0.92), paper.back, r * 0.09) } }
            g.dot(0, 0, r * 0.24, gold)
        }
    }
    private func spray(_ g: CGContext, _ x: Double, _ y: Double, _ seed: Int) { petals(g, x - 8, y - 2, 10, rnd(seed, 1) * 120, rose); petals(g, x + 8, y, 10, rnd(seed, 2) * 120); petals(g, x, y + 11, 11, rnd(seed, 3) * 120) }

    /// A tendril that curls up on itself.
    private func curl(_ g: CGContext, _ x: Double, _ y: Double, _ side: Double, _ size: Double) {
        let p = CGMutablePath(); p.move(to: pt(x, y))
        for k in 0...26 { let t = Double(k) / 26, a = -Double.pi / 2 + t * 3.4 * .pi, r = size * 0.5 * (1 - t * 0.82); p.addLine(to: pt(x + side * (size * 0.55 + cos(a) * r) * min(1, t * 5), y + size * 0.5 + sin(a) * r)) }
        g.stroke(p, paper.leaves[0], 2)
    }

    /// Two thin strands wound around each other.
    private func strand(_ g: CGContext, _ x0: Double, _ y0: Double, _ x1: Double, _ y1: Double, _ w: Double, _ seed: Int, _ grown: Double, leafy: Bool = true, flat: Bool = false) {
        if grown <= 0 { return }
        let long = hypot(x1 - x0, y1 - y0), p = bend(x0, y0, x1, y1, leafy && long > 60 ? (rnd(seed, 1) - 0.5) * 20 : 0, flat), n = max(6, Int(long / 4))
        for half in 0...1 {
            var points: [CGPoint] = []
            for i in 0...Int(Double(n) * min(grown, 1)) {
                let t = Double(i) / Double(n), q = p(t), wave = sin(t * long / 15 + Double(half) * .pi)
                let off = wave * w * 0.42 * min(1, min(t, 1 - t) * 8) // meet at both ends
                points.append(pt(q.x - q.dy * off, q.y + q.dx * off))
            }
            let path = CGMutablePath(); path.addLines(between: points); g.stroke(path, half == 0 ? paper.leaves[0] : paper.wood, max(w * 0.52, 2.6))
        }
        let steps = Int(long / 14)
        guard leafy, steps > 1 else { return }
        for i in 1..<steps {
            let t = Double(i) / Double(steps); if t > grown { break }
            let q = p(t), side = i % 2 == 0 ? 1.0 : -1.0
            let turn = 90 - side * (38 + rnd(seed, i) * 34), out = turn * .pi / 180, size = 24 + rnd(i, seed) * 11 // leaves hang, whichever way the stem runs
            if !room(q.x + cos(out) * size, q.y + sin(out) * size, 7) { continue }
            if i % 8 == 5 { spray(g, q.x + side * 13, q.y + 9, seed &+ i) }
            else if i % 5 == 2 { curl(g, q.x, q.y, side, 19) }
            else { leaf(g, q.x + cos(out) * 2, q.y + sin(out) * 2, turn, size, paper.leaves[Int(rnd(seed &+ 7, i) * 2.99)]) }
        }
    }

    override func draw(_ g: CGContext, grown: Double = 1, frame: Bool = true) {
        g.setFillColor(paper.back); g.fill(g.boundingBoxOfClipPath)
        if frame { lattice(g) }
        for (ids, xs) in grove.stems {
            let spots = ids.compactMap { at[$0] }
            guard let y = spots.first?.y, let first = xs.first else { continue }
            let w = min((ids.map(thick).max() ?? 6) * 0.5 + 5, 15), s = seed(ids[0])
            var px = shift + first * col, py = soil - 8
            for (k, column) in xs.enumerated() {
                let x = shift + column * col, qy = k < xs.count - 1 ? soil + lift + Double(k) * row : ids.count == 2 ? y - head - 34 : y - head
                strand(g, px, py, x, qy, w, s &+ k, stage(k, grown)); px = x; py = qy
            }
            if ids.count == 2 { for p in spots { strand(g, px, py, p.x, y - head + 2, w * 0.8, 0, age(xs.count - 1, grown), leafy: false, flat: true) } }
        }
        var done: Set<String> = []
        for r in tree {
            guard let p = at[r.id], let spot = grove.spots[r.id] else { continue }
            let x = p.x, y = p.y, now = age(spot.row, grown), own = kids[r.id] ?? [], under = y + faceSize + 6 + label(r)
            if own.isEmpty { // the tip of the vine
                if now >= 1 {
                    strand(g, x, under, x + (rnd(seed(r.id), 4) - 0.5) * 14, under + 22, 4, 0, 1, leafy: false)
                    leaf(g, x - 2, under + 7, 140, 19, paper.leaves[1]); leaf(g, x + 2, under + 7, 40, 19, paper.leaves[0]); spray(g, x, under + 25, seed(r.id))
                }
                continue
            }
            let m = mate(r), fx = m.map { (x + at[$0.id]!.x) / 2 } ?? x, low = m.map { max(under, y + faceSize + 6 + label($0)) } ?? under
            if let m {
                strand(g, x, y + 14, fx, y + faceSize, thick(r.id) * 0.35 + 3, 0, now, leafy: false, flat: true)
                if done.insert("+" + min(r.id, m.id)).inserted { strand(g, fx, y + faceSize - 2, fx, low, min(thick(r.id) * 0.4 + 4, 13), 0, now, leafy: false) }
            }
            for k in own {
                if let m, k.parents.contains(m.id), !done.insert(k.id).inserted { continue }
                guard let q = at[k.id] else { continue }
                strand(g, fx, low - 2, q.x, q.y - head + 2, min(thick(k.id) * 0.4 + 3.5, 12), seed(k.id), stage(grove.spots[k.id]!.row, grown))
            }
        }
        canopy(g, frame ? 44 : 0)
        for r in tree { if let m = mate(r), m.id > r.id, age(grove.spots[r.id]!.row, grown) >= 1 { swag(g, at[r.id]!, at[m.id]!) } }
        for r in tree {
            guard let p = at[r.id], let spot = grove.spots[r.id] else { continue }
            let a = age(spot.row, grown), s = seed(r.id)
            if a <= 0 { continue }
            g.grown(pop(a), p.x, p.y - head) {
                person(g, r, p.x, p.y)
                // The vine creeps over the arch
                for (k, turn) in [172.0, 147, 8, 33].enumerated() {
                    let side = k < 2 ? -1.0 : 1.0, far = k % 2 == 0 ? 3.0 : 22.0
                    leaf(g, p.x + side * far, p.y - head + far * 0.85, turn, 20 + rnd(s, k) * 6, paper.leaves[(k + abs(s % 2)) % 3])
                }
                petals(g, p.x, p.y - head + 4, 11, rnd(s, 8) * 120, s % 2 == 0 ? magenta : rose)
            }
        }
    }

    /// The flowers bride and groom put round each other, hung between two partners.
    private func swag(_ g: CGContext, _ a: CGPoint, _ b: CGPoint) {
        let x0 = min(a.x, b.x) + faceSize - 4, x1 = max(a.x, b.x) - faceSize + 4, n = max(4, Int(((x1 - x0) / 8.5).rounded()))
        for k in 0...n { let t = Double(k) / Double(n) * 2 - 1; petals(g, x0 + (x1 - x0) * Double(k) / Double(n), a.y + 2 + (1 - t * t) * 17, k * 2 == n ? 9 : 7, Double(k) * 47, k % 2 == 0 ? magenta : rose) }
    }

    private func canopy(_ g: CGContext, _ edge: Double) {
        let a = edge, b = width - edge, n = Int(((b - a) / 46).rounded()), w = (b - a) / Double(n), y = soil - 22
        for k in 0...n { // buds on threads, between the scallops
            let x = min(max(a + Double(k) * w, a + 9), b - 9), drop = k % 2 == 0 ? 30.0 : 17.0
            g.stroke(pt(x, y), pt(x, y + drop), paper.wood, 1.8); petals(g, x, y + drop + 3, 7.5, 180, k % 2 == 0 ? magenta : rose)
        }
        g.setFillColor(paper.ground); g.fill(CGRect(x: a, y: edge, width: b - a, height: y - edge))
        for k in 0..<n {
            let x = a + (Double(k) + 0.5) * w
            g.saveGState(); g.clip(to: CGRect(x: x - w / 2, y: y - 0.5, width: w, height: 23)); g.setFillColor(paper.ground); g.fillEllipse(in: CGRect(x: x - w / 2, y: y - 22, width: w, height: 44)); g.restoreGState()
            g.dot(x, y + 8, 3.6, gold)
        }
        g.stroke(pt(a, y - 10), pt(b, y - 10), gold, 2)
        let mid = (edge + y - 10) / 2
        line(g, title, width / 2, mid + 10 * big, 62 * big, 700, paper.onGround, b - a - 60)
        line(g, about, width / 2, mid + 40 * big, 19 * big, 500, paper.onGround, b - a - 60)
    }

    /// A garden trellis all the way round.
    private func lattice(_ g: CGContext) {
        let o = 20.0, i = 44.0, h = i - o
        func side(_ x0: Double, _ y0: Double, _ turn: Double, _ long: Double) {
            let n = Int((long / 24).rounded()), s = long / Double(n)
            g.turned(x0, y0, turn) {
                for k in 0..<n { let x = Double(k) * s; g.stroke(pt(x, 0), pt(x + s, h), paper.leaves[0], 1.8); g.stroke(pt(x, h), pt(x + s, 0), paper.leaves[0], 1.8) }
                for k in stride(from: 2, to: n, by: 4) { petals(g, (Double(k) + 0.5) * s, h / 2, 7, 0, k % 8 == 2 ? magenta : rose) }
            }
        }
        side(i, o, 0, width - 2 * i); side(width - o, i, 90, height - 2 * i); side(width - i, height - o, 180, width - 2 * i); side(o, height - i, 270, height - 2 * i)
        for e in [o, i] { g.stroke(CGPath(rect: CGRect(x: e, y: e, width: width - 2 * e, height: height - 2 * e), transform: nil), paper.wood, 2.5) }
        for x in [(o + i) / 2, width - (o + i) / 2] { for y in [(o + i) / 2, height - (o + i) / 2] { petals(g, x, y, 12, 0) } }
    }
}
