import SwiftUI
import UIKit

struct Paper {
    let en: String, hi: String, back: CGColor, wood: CGColor, ground: CGColor, onGround: CGColor, leaves: [CGColor], text: CGColor
    init(_ en: String, _ hi: String, _ back: UInt32, _ wood: UInt32, _ ground: UInt32, _ onGround: UInt32, _ leaves: [UInt32], _ text: UInt32) {
        self.en = en; self.hi = hi; self.back = paint(back); self.wood = paint(wood); self.ground = paint(ground); self.onGround = paint(onGround); self.leaves = leaves.map(paint); self.text = paint(text)
    }
}
func paint(_ hex: UInt32) -> CGColor { CGColor(red: CGFloat(hex >> 16 & 255) / 255, green: CGFloat(hex >> 8 & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: 1) }
let papers = [
    Paper("White", "सफ़ेद", 0xFFFFFF, 0x1C2478, 0x1C2478, 0xFFFFFF, [0x2D46F5, 0x17806A, 0x8FDCC0], 0x11153B),
    Paper("Pink", "गुलाबी", 0xFFC2DA, 0x1C2478, 0x1C2478, 0xFFC2DA, [0x17806A, 0x2D46F5, 0xFFFFFF], 0x11153B),
    Paper("Night", "रात", 0x0D1030, 0x7F8CFF, 0x2D46F5, 0xFFFFFF, [0xAEEBD2, 0x2FA585, 0x4E62FF], 0xFFFFFF),
]
private let yellow = paint(0xFFB31F), red = paint(0xF2562F)
let faceSize = 46.0

/// Shapes in y-down coordinates, wherever they end up: screen, picture or PDF.
extension CGContext {
    func dot(_ x: Double, _ y: Double, _ r: Double, _ c: CGColor) { setFillColor(c); fillEllipse(in: CGRect(x: x - r, y: y - r, width: 2 * r, height: 2 * r)) }
    func shape(_ p: CGPath, _ c: CGColor) { setFillColor(c); addPath(p); fillPath() }
    func stroke(_ p: CGPath, _ c: CGColor, _ w: Double) { setStrokeColor(c); setLineWidth(w); setLineCap(.round); setLineJoin(.round); addPath(p); strokePath() }
    func stroke(_ a: CGPoint, _ b: CGPoint, _ c: CGColor, _ w: Double) { let p = CGMutablePath(); p.move(to: a); p.addLine(to: b); stroke(p, c, w) }
    func turned(_ x: Double, _ y: Double, _ degrees: Double, _ draw: () -> Void) { saveGState(); translateBy(x: x, y: y); rotate(by: degrees * .pi / 180); draw(); restoreGState() }
    /// Grows out of one point.
    func grown(_ s: Double, _ x: Double, _ y: Double, _ draw: () -> Void) { saveGState(); translateBy(x: x, y: y); scaleBy(x: s, y: s); translateBy(x: -x, y: -y); draw(); restoreGState() }
}
func at(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: x, y: y) }

/// The whole family as one block-printed tree: the oldest at the trunk, the youngest in the crown. Vine.swift hangs the same family the other way up.
/// A sheet in the shape of A4 or A3, upright or lying down, whichever suits the tree. Sizes are in its own units; scale the context to fit.
class Poster {
    let tree: [Relative], title: String, paper: Paper
    let width: Double, height: Double
    let at: [String: CGPoint]
    let by: [String: Relative], grove: Grove, top: Int, kids: [String: [Relative]]
    /// [soil] is where the title ends and the plant begins.
    let col: Double, row: Double, soil: Double, lift: Double, shift: Double, big: Double
    private let photos: [String: UIImage]
    private let share: Double

    init(_ tree: [Relative], _ photos: [String: UIImage], _ title: String, _ paper: Paper, down: Bool = false) {
        self.tree = tree; self.photos = photos; self.title = title; self.paper = paper
        by = Dictionary(tree.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let grove = ApniGallery.grove(tree)
        self.grove = grove
        let top = grove.spots.values.map(\.row).max() ?? 0
        self.top = top; share = 1 / (Double(top) + 1.6)
        kids = Dictionary(tree.map { p in (p.id, tree.filter { $0.parents.contains(p.id) }) }, uniquingKeysWith: { a, _ in a })
        let left = grove.spots.values.map(\.x).min() ?? 0, right = grove.spots.values.map(\.x).max() ?? 0
        let across = (right - left + 1.2) * 128 + 110, big = min(max(across / 800, 1), 1.7)
        self.big = big
        let up: Double = 160 + Double(top) * 250 + 190 + 200 * big + (down ? 70 : 0) // room for the flowers under the last names
        let root2 = 2.0.squareRoot(), width: Double, height: Double
        if up >= across { width = max(across, up / root2, 580); height = width * root2 } else { height = max(up, across / root2, 580); width = height * root2 }
        self.width = width; self.height = height
        let col = min(128 * (width - 110) / (across - 110), 180)
        // Spare height makes the branches longer, not the margins wider
        let more = (height - up) / (Double(top) + 1.6)
        let row = 250 + more, lift = 190 + more * 0.6, soil = down ? 200 * big : height - 200 * big, shift = width / 2 - (left + right) / 2 * col
        self.col = col; self.row = row; self.lift = lift; self.soil = soil; self.shift = shift
        at = grove.spots.mapValues { s in
            let away = lift + Double(s.row) * row
            return CGPoint(x: shift + s.x * col, y: down ? soil + away : soil - away)
        }
    }

    private static let plain: CGPath = {
        let p = CGMutablePath(); p.move(to: .zero)
        p.addCurve(to: ApniGallery.at(1, 0), control1: ApniGallery.at(0.25, -0.42), control2: ApniGallery.at(0.75, -0.36))
        p.addCurve(to: .zero, control1: ApniGallery.at(0.75, 0.36), control2: ApniGallery.at(0.25, 0.42)); p.closeSubpath(); return p
    }()
    var leafShape: CGPath { Self.plain }
    /// Always the same "chance", so a tree looks the same every time.
    func rnd(_ a: Int, _ b: Int) -> Double {
        var h = Int32(truncatingIfNeeded: a) &* 374_761_393 &+ Int32(truncatingIfNeeded: b) &* 668_265_263
        h = (h ^ Int32(bitPattern: UInt32(bitPattern: h) >> 13)) &* 1_274_126_177
        return Double((h ^ Int32(bitPattern: UInt32(bitPattern: h) >> 16)) & 0xFFFF) / 65535
    }
    func seed(_ id: String) -> Int { Int(hash32(id)) }

    func leaf(_ g: CGContext, _ x: Double, _ y: Double, _ turn: Double, _ size: Double, _ color: CGColor) {
        g.turned(x, y, turn) {
            g.scaleBy(x: size, y: size); g.shape(leafShape, color)
            g.stroke(ApniGallery.at(0.16, 0), ApniGallery.at(0.74, 0), paper.back, 0.045) // the vein left uncut by the printer's block
        }
    }
    func bloom(_ g: CGContext, _ x: Double, _ y: Double, _ r: Double) {
        for k in 0..<8 { let a = Double(k) * .pi / 4; g.dot(x + cos(a) * r * 0.62, y + sin(a) * r * 0.62, r * 0.42, yellow) }
        g.dot(x, y, r * 0.6, yellow); g.dot(x, y, r * 0.3, red)
    }
    /// Letters stay letters in a PDF, so the print is sharp at any size.
    func line(_ g: CGContext, _ s: String, _ x: Double, _ y: Double, _ size: Double, _ weight: Double, _ color: CGColor, _ most: Double) {
        func set(_ size: Double) -> CTLine { CTLineCreateWithAttributedString(NSAttributedString(string: s, attributes: [.font: typeface(size, weight, hindi: hasDevanagari(s)), NSAttributedString.Key(kCTForegroundColorAttributeName as String): color])) }
        func wide(_ l: CTLine) -> Double { CTLineGetTypographicBounds(l, nil, nil, nil) }
        var l = set(size)
        let w = wide(l)
        if w > most {
            let small = size * max(most / w, 0.72); l = set(small)
            if wide(l) > most {
                let dots = CTLineCreateWithAttributedString(NSAttributedString(string: "…", attributes: [.font: typeface(small, weight, hindi: false), NSAttributedString.Key(kCTForegroundColorAttributeName as String): color]))
                l = CTLineCreateTruncatedLine(l, most, .end, dots) ?? l
            }
        }
        g.saveGState(); g.translateBy(x: x - wide(l) / 2, y: y); g.scaleBy(x: 1, y: -1); g.textMatrix = .identity; g.textPosition = .zero; CTLineDraw(l, g); g.restoreGState()
    }

    /// A point on a branch and which way it is heading.
    struct P { let x: Double, y: Double, dx: Double, dy: Double }
    /// The bend between two people, from 0 to 1. It leaves and arrives upright, or leaves sideways when [flat].
    func bend(_ x0: Double, _ y0: Double, _ x1: Double, _ y1: Double, _ sway: Double, _ flat: Bool) -> (Double) -> P {
        let my = (y0 + y1) / 2, cy0 = flat ? y0 : my, cx0 = flat ? (x0 + x1) / 2 : x0
        return { t in
            let u = 1 - t, a = u * u * u, b = 3 * u * u * t, c = 3 * u * t * t, d = t * t * t
            let x: Double = a * x0 + b * cx0 + (c + d) * x1 + sway * sin(t * 2 * .pi)
            let y: Double = a * y0 + b * cy0 + c * my + d * y1
            let dx: Double = 3 * u * u * (cx0 - x0) + 6 * u * t * (x1 - cx0) + sway * 2 * .pi * cos(t * 2 * .pi)
            let dy: Double = 3 * u * u * (cy0 - y0) + 6 * u * t * (my - cy0) + 3 * t * t * (y1 - my)
            let n = max(hypot(dx, dy), 0.001)
            return P(x: x, y: y, dx: dx / n, dy: dy / n)
        }
    }

    /// A branch that thins from [w0] to [w1], leaving straight up and arriving straight up; leaves sprout where there is room.
    private func limb(_ g: CGContext, _ x0: Double, _ y0: Double, _ x1: Double, _ y1: Double, _ w0: Double, _ w1: Double, _ seed: Int, _ grown: Double, leafy: Bool = true, flat: Bool = false) {
        if grown <= 0 { return }
        let n = 28, last = max(1, Int((Double(n) * min(grown, 1)).rounded()))
        let p = bend(x0, y0, x1, y1, leafy ? (rnd(seed, 1) - 0.5) * 14 : 0, flat)
        var l: [CGPoint] = [], r: [CGPoint] = []
        for i in 0...last {
            let t = Double(i) / Double(n), q = p(t), w = (w0 + (w1 - w0) * t) / 2
            l.append(ApniGallery.at(q.x + q.dy * w, q.y - q.dx * w)); r.append(ApniGallery.at(q.x - q.dy * w, q.y + q.dx * w))
        }
        let path = CGMutablePath(); path.addLines(between: l + r.reversed()); path.closeSubpath(); g.shape(path, paper.wood)
        let tip = p(Double(last) / Double(n)); g.dot(tip.x, tip.y, (w0 + (w1 - w0) * Double(last) / Double(n)) / 2, paper.wood)
        let steps = Int(hypot(x1 - x0, y1 - y0) / 15)
        guard leafy, steps > 1 else { return }
        for i in 1..<steps {
            let t = Double(i) / Double(steps); if t > grown { break }
            let q = p(t), side = i % 2 == 0 ? 1.0 : -1.0
            let turn = atan2(q.dy, q.dx) * 180 / .pi + side * (48 + rnd(seed, i) * 26), out = turn * .pi / 180, size = 25 + rnd(i, seed) * 14
            if !room(q.x + cos(out) * size, q.y + sin(out) * size, 6) { continue }
            if i % 7 == 3 {
                let bx = q.x + cos(out) * 24, by = q.y + sin(out) * 24
                g.stroke(ApniGallery.at(q.x, q.y), ApniGallery.at(bx, by), paper.wood, 2.4); bloom(g, bx, by, 9)
            } else { leaf(g, q.x + cos(out) * 3, q.y + sin(out) * 3, turn, size, paper.leaves[Int(rnd(seed &+ 7, i) * 2.99)]) }
        }
    }
    func room(_ x: Double, _ y: Double, _ more: Double) -> Bool {
        !at.values.contains { p in hypot(x - p.x, y - p.y) < faceSize + 8 + more || (abs(x - p.x) < 62 + more && y > p.y && y < p.y + faceSize + 46 + more) }
    }
    // Generation g grows during its own share of the time: first its branches, then the people
    func age(_ row: Int, _ grown: Double) -> Double { min(max((grown - (Double(row) + 0.35) * share) / share, 0), 1) }
    func stage(_ row: Int, _ grown: Double) -> Double { min(max((grown - (Double(row) - 0.5) * share) / share, 0), 1) }
    /// Lands with a small bounce.
    func pop(_ a: Double) -> Double { 1 + 1.9 * pow(a - 1, 3) + 0.9 * pow(a - 1, 2) }
    private func heads(_ id: String, _ seen: inout Set<String>) -> Int {
        guard seen.insert(id).inserted else { return 0 }
        var n = 1
        for k in kids[id] ?? [] { n += heads(k.id, &seen) }
        return n
    }
    private lazy var widths: [String: Double] = Dictionary(tree.map { r in var seen: Set<String> = []; return (r.id, min(6 + 5.5 * Double(heads(r.id, &seen) - 1).squareRoot(), 30)) }, uniquingKeysWith: { a, _ in a })
    func thick(_ id: String) -> Double { widths[id] ?? 6 }
    func mate(_ r: Relative) -> Relative? { r.partner.flatMap { by[$0] }.flatMap { grove.spots[$0.id]?.row == grove.spots[r.id]?.row ? $0 : nil } }

    /// [grown] runs from bare ground (0) to the finished tree (1).
    func draw(_ g: CGContext, grown: Double = 1, frame: Bool = true) {
        g.setFillColor(paper.back); g.fill(g.boundingBoxOfClipPath)
        if frame { border(g) }
        for (ids, xs) in grove.stems {
            guard let y = ids.compactMap({ at[$0]?.y }).first, let first = xs.first else { continue }
            let w = (ids.map(thick).max() ?? 6) + 5, end = ids.count == 2 ? y - faceSize - 8 : y
            var px = shift + first * col, py = soil + 6
            for (k, column) in xs.enumerated() {
                let x = shift + column * col, qy = k == xs.count - 1 ? end : soil - lift - Double(k) * row
                limb(g, px, py, x, qy, k == 0 ? w * 1.75 : w, w, seed(ids[0]) &+ k, stage(k, grown)); px = x; py = qy
            }
        }
        var done: Set<String> = []
        for r in tree {
            guard let p = at[r.id], let own = kids[r.id], !own.isEmpty else { continue }
            let now = age(grove.spots[r.id]!.row, grown), m = mate(r), rooted = grove.stems.contains { $0.ids.contains(r.id) }
            // Two branches lean together and go on as one
            let fx = m.map { (p.x + at[$0.id]!.x) / 2 } ?? p.x, fy = p.y - faceSize - 8
            if m != nil, !rooted { limb(g, p.x, p.y, fx, fy, thick(r.id) * 0.8, thick(r.id), 0, now, leafy: false, flat: true) }
            for k in own {
                if let m, k.parents.contains(m.id), !done.insert(k.id).inserted { continue }
                guard let q = at[k.id] else { continue }
                limb(g, fx, m != nil ? fy + 3 : p.y, q.x, q.y + faceSize + 6 + label(k), thick(k.id) + 2.5, thick(k.id) * 0.5, seed(k.id), stage(grove.spots[k.id]!.row, grown))
            }
        }
        ground(g)
        for r in tree { appear(g, r, grown) { self.wreath(g, r, $0.x, $0.y) } }
        for r in tree { if let m = mate(r), m.id > r.id, age(grove.spots[r.id]!.row, grown) >= 1 { knot(g, at[r.id]!, at[m.id]!) } }
        for r in tree { appear(g, r, grown) { self.person(g, r, $0.x, $0.y) } }
    }
    private func appear(_ g: CGContext, _ r: Relative, _ grown: Double, _ draw: (CGPoint) -> Void) {
        guard let p = at[r.id], let s = grove.spots[r.id] else { return }
        let a = age(s.row, grown)
        if a > 0 { g.grown(pop(a), p.x, p.y + faceSize) { draw(p) } }
    }

    private func wreath(_ g: CGContext, _ r: Relative, _ x: Double, _ y: Double) {
        let seed = self.seed(r.id), n = 13
        for k in 0..<n {
            let a = -90 + (Double(k) - Double(n - 1) / 2) * 21 + (rnd(seed, k) - 0.5) * 7, rad = a * .pi / 180
            leaf(g, x + cos(rad) * (faceSize - 4), y + sin(rad) * (faceSize - 4), a, 26 + Double(k % 2) * 9, paper.leaves[(k + abs(seed % 3)) % 2 * (k % 4 == 1 ? 2 : 1)])
        }
    }

    /// The knotted cloth of a wedding, between two partners.
    private func knot(_ g: CGContext, _ a: CGPoint, _ b: CGPoint) {
        let x0 = min(a.x, b.x) + faceSize - 5, x1 = max(a.x, b.x) - faceSize + 5, x = (x0 + x1) / 2, y = (a.x < b.x ? a.y : b.y) + 6
        let cloth = CGMutablePath()
        cloth.move(to: ApniGallery.at(x0, y)); cloth.addQuadCurve(to: ApniGallery.at(x, y + 8), control: ApniGallery.at((x0 + x) / 2, y + 15)); cloth.addQuadCurve(to: ApniGallery.at(x1, y), control: ApniGallery.at((x1 + x) / 2, y + 15))
        cloth.move(to: ApniGallery.at(x - 8, y + 29)); cloth.addLine(to: ApniGallery.at(x, y + 8)); cloth.addLine(to: ApniGallery.at(x + 8, y + 29))
        g.stroke(cloth, paper.back, 11); g.stroke(cloth, red, 6.5)
        g.dot(x, y + 8, 9.5, paper.back); g.dot(x, y + 8, 7, yellow)
    }

    /// Behind the first letter of someone without a picture.
    var fills: [(CGColor, CGColor)] { [(yellow, paint(0x11153B)), (paint(0xFFC2DA), paint(0x11153B)), (paint(0xAEEBD2), paint(0x11153B)), (paint(0x2D46F5), paint(0xFFFFFF))] }
    /// The shape around a face, [s] from the middle to its side.
    func outline(_ x: Double, _ y: Double, _ s: Double) -> CGPath { CGPath(ellipseIn: CGRect(x: x - s, y: y - s, width: 2 * s, height: 2 * s), transform: nil) }
    func garland(_ g: CGContext, _ x: Double, _ y: Double) { for k in 0...14 { let a = .pi * Double(k) / 14; bloom(g, x + cos(a) * (faceSize - 2), y - 4 + sin(a) * (faceSize + 1), 6.6) } }

    /// A name too long for its place goes on two lines, broken where the halves are most alike.
    private lazy var names: [String: [String]] = Dictionary(tree.map { r in
        let n = r.name.trimmingCharacters(in: .whitespaces), parts = n.split(separator: " ").map(String.init)
        let w = (n as NSString).size(withAttributes: [.font: typeface(17.5, 700, hindi: hasDevanagari(n))]).width
        if w < 128 || parts.count < 2 { return (r.id, [n]) }
        let cut = (1..<parts.count).min { abs(parts[..<$0].joined(separator: " ").count - n.count / 2) < abs(parts[..<$1].joined(separator: " ").count - n.count / 2) }!
        return (r.id, [parts[..<cut].joined(separator: " "), parts[cut...].joined(separator: " ")])
    }, uniquingKeysWith: { a, _ in a })
    func label(_ r: Relative) -> Double { 7 + Double(names[r.id]?.count ?? 1) * 17 + (r.born != nil || r.died != nil ? 14 : 0) }

    func person(_ g: CGContext, _ r: Relative, _ x: Double, _ y: Double) {
        g.shape(outline(x, y, faceSize + 3), paper.back); g.shape(outline(x, y, faceSize), paper.wood)
        let inner = outline(x, y, faceSize - 4)
        if let photo = photos[r.id], photo.size.width > 0, photo.size.height > 0 {
            let box = inner.boundingBox, k = max(box.width / photo.size.width, box.height / photo.size.height), w = photo.size.width * k, h = photo.size.height * k
            g.saveGState(); g.addPath(inner); g.clip(); g.interpolationQuality = .high
            UIGraphicsPushContext(g); photo.draw(in: CGRect(x: box.midX - w / 2, y: box.midY - h / 2, width: w, height: h)); UIGraphicsPopContext()
            g.restoreGState()
        } else {
            let (back, on) = fills[steady(r.id, 4)]
            g.shape(inner, back); line(g, r.name.trimmingCharacters(in: .whitespaces).prefix(1).uppercased(), x, y + 13, 37, 700, on, 70)
        }
        // Those who have passed on wear a garland, as their picture does at home
        if r.died != nil { garland(g, x, y) }
        let y0 = y + faceSize + 9, name = names[r.id] ?? [r.name]
        g.shape(CGPath(roundedRect: CGRect(x: x - 61, y: y0 - 7, width: 122, height: label(r) + 7), cornerWidth: 9, cornerHeight: 9, transform: nil), paper.back)
        for (i, s) in name.enumerated() { line(g, s, x, y0 + 15 + Double(i) * 17, name.count > 1 ? 16 : 17.5, 700, paper.text, 116) }
        if let y = r.years { line(g, y, x, y0 + 14 + Double(name.count) * 17, 12.5, 500, paper.text, 116) }
    }

    var about: String {
        if tree.count == 1 { return tr("The first of the family", "परिवार की शुरुआत") }
        return top == 0 ? tr("\(tree.count) people", "\(tree.count) लोग") : tr("\(tree.count) people, \(top + 1) generations", "\(tree.count) लोग, \(top + 1) पीढ़ियाँ")
    }

    private func ground(_ g: CGContext) {
        let a = 44.0, b = width - 44, low = height - 44
        for k in 0..<Int((b - a) / 26) {
            let x = a + 16 + Double(k) * 26 + rnd(k, 5) * 10, t = (x - a) / (b - a), y = soil + 22 - 44 * t * (1 - t) * 2 + 6
            if k % 4 == 2 { g.stroke(ApniGallery.at(x, y), ApniGallery.at(x, y - 19), paper.wood, 2.4); bloom(g, x, y - 22, 8.5) }
            else { leaf(g, x, y, -90 + (rnd(k, 9) - 0.5) * 50, 20 + rnd(k, 3) * 12, paper.leaves[k % 2]) }
        }
        let hill = CGMutablePath()
        hill.move(to: ApniGallery.at(a, soil + 24)); hill.addQuadCurve(to: ApniGallery.at(b, soil + 24), control: ApniGallery.at(width / 2, soil - 20)); hill.addLine(to: ApniGallery.at(b, low)); hill.addLine(to: ApniGallery.at(a, low)); hill.closeSubpath()
        g.shape(hill, paper.ground)
        line(g, title, width / 2, soil + 92 * big, 66 * big, 700, paper.onGround, b - a - 60)
        line(g, about, width / 2, soil + 124 * big, 19 * big, 500, paper.onGround, b - a - 60)
    }

    /// A block-printed edge: petals side by side, all pointing in, a flower on each corner.
    private func border(_ g: CGContext) {
        let m = 26.0
        g.stroke(CGPath(rect: CGRect(x: m - 8, y: m - 8, width: width - 2 * m + 16, height: height - 2 * m + 16), transform: nil), paper.wood, 2.5)
        g.stroke(CGPath(rect: CGRect(x: 44, y: 44, width: width - 88, height: height - 88), transform: nil), paper.wood, 1.4)
        func side(_ x0: Double, _ y0: Double, _ turn: Double, _ long: Double) {
            let n = Int(((long - 24) / 17).rounded()), step = (long - 24) / Double(n)
            g.turned(x0, y0, turn) {
                for k in 0..<n {
                    let x = 12 + step * (Double(k) + 0.5)
                    if k % 2 == 0 { leaf(g, x, -7, 90, 21, paper.leaves[(k / 2) % 2]) } else { g.dot(x, 3, 3.4, k % 4 == 1 ? yellow : red) }
                }
            }
        }
        let w = width - 2 * m, h = height - 2 * m
        side(m, m, 0, w); side(width - m, m, 90, h); side(width - m, height - m, 180, w); side(m, height - m, 270, h)
        for x in [m + 3, width - m - 3] { for y in [m + 3, height - m - 3] { g.dot(x, y, 13, paper.back); bloom(g, x, y, 11) } }
    }
}
extension Relative {
    var years: String? {
        switch (born, died) { case let (b?, d?): "\(b) – \(d)"; case let (nil, d?): "– \(d)"; case let (b?, nil): "\(b)"; default: nil }
    }
}

/// The pictures of everyone in the tree, by who they are.
func loadFaces(_ info: Family?) async -> [String: UIImage] {
    var out: [String: UIImage] = [:]
    for r in info?.tree ?? [] { let m = r.asMember(info); if m.photo > 0, let i = await Images.shared.face(m) { out[r.id] = i } }
    return out
}

/// A poster that stands still. Made again only when [key] changes.
struct Still: View {
    let key: String
    let make: () -> Poster
    let draw: (Poster, CGContext, CGSize) -> Void
    @State private var poster: Poster?
    var body: some View {
        Canvas { g, size in if let poster { g.withCGContext { c in c.clip(to: CGRect(origin: .zero, size: size)); draw(poster, c, size) } } }.task(id: key) { poster = make() }
    }
}
