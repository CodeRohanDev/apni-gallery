import SwiftUI

private enum Patch { case person, leaf, hills, flower, rings }
private struct Piece { let patch: Patch, bg: Color, a: Color, b: Color }
private let pieces = [
    Piece(patch: .person, bg: .marigold, a: .ink, b: .blush), Piece(patch: .leaf, bg: .blush, a: .cobalt, b: .ink), Piece(patch: .hills, bg: .sprig, a: .cobalt, b: .marigold), Piece(patch: .person, bg: .cobalt, a: .blush, b: .marigold),
    Piece(patch: .rings, bg: Color(0xDDE2FF), a: .cobalt, b: .marigold), Piece(patch: .person, bg: .sprig, a: .ink, b: .marigold), Piece(patch: .flower, bg: .cobalt, a: .marigold, b: .blush), Piece(patch: .leaf, bg: .marigold, a: .vermilion, b: .ink),
    Piece(patch: .hills, bg: .blush, a: .vermilion, b: .marigold), Piece(patch: .person, bg: .blush, a: .cobalt, b: .ink), Piece(patch: .rings, bg: .marigold, a: .ink, b: .blush), Piece(patch: .flower, bg: .sprig, a: .blush, b: .cobalt),
]

/// The app's picture language: a patchwork of family, places and flowers. Now and then one patch turns.
struct Quilt: View {
    let columns: Int, rows: Int
    var start = 0
    @State private var shown = false
    @State private var turns: [Int: Double] = [:]
    @Environment(\.accessibilityReduceMotion) private var still

    private func piece(_ i: Int) -> Piece { pieces[(i * 5 + i / columns + start) % pieces.count] }
    var body: some View {
        GeometryReader { g in
            let s = g.size.width / CGFloat(columns)
            ForEach(0..<(columns * rows), id: \.self) { i in
                PatchView(piece: piece(i)).frame(width: s, height: s)
                    .rotationEffect(.degrees(turns[i] ?? 0)).scaleEffect(shown ? 1 : 0.001)
                    .animation(still ? nil : .spring(response: 0.45, dampingFraction: 0.62).delay(Double(i % columns + i / columns) * 0.07), value: shown)
                    .offset(x: CGFloat(i % columns) * s, y: CGFloat(i / columns) * s)
            }
        }
        .aspectRatio(CGFloat(columns) / CGFloat(rows), contentMode: .fit).accessibilityHidden(true)
        .task {
            shown = true
            // People stay upright; "Reduce Motion" in the phone's settings stops this too
            let movable = (0..<(columns * rows)).filter { ![.person, .hills].contains(piece($0).patch) }
            while !movable.isEmpty, !still, !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1.7))
                let i = movable.randomElement()!
                withAnimation(.spring(response: 0.45, dampingFraction: 0.6)) { turns[i, default: 0] += 90 }
            }
        }
    }
}

private struct PatchView: View {
    let piece: Piece
    var body: some View {
        Canvas { g, size in
            let s = size.width
            func dot(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat, _ c: Color) { g.fill(Path(ellipseIn: CGRect(x: (x - r) * s, y: (y - r) * s, width: 2 * r * s, height: 2 * r * s)), with: .color(c)) }
            func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x * s, y: y * s) }
            g.fill(Path(CGRect(origin: .zero, size: size)), with: .color(piece.bg))
            switch piece.patch {
            case .person: dot(0.5, 0.98, 0.36, piece.a); dot(0.5, 0.42, 0.17, piece.b)
            case .leaf:
                g.fill(Path { $0.move(to: p(0, 0)); $0.addQuadCurve(to: p(1, 1), control: p(1, 0)); $0.addQuadCurve(to: p(0, 0), control: p(0, 1)) }, with: .color(piece.a))
                dot(0.5, 0.5, 0.1, piece.b)
            case .hills:
                dot(0.68, 0.32, 0.13, piece.b)
                g.fill(Path { $0.addLines([p(-0.1, 1), p(0.36, 0.42), p(0.82, 1)]) }, with: .color(piece.a))
                g.fill(Path { $0.addLines([p(0.42, 1), p(0.76, 0.6), p(1.1, 1)]) }, with: .color(piece.a.opacity(0.65)))
            case .flower:
                for (x, y) in [(0.32, 0.32), (0.68, 0.32), (0.32, 0.68), (0.68, 0.68)] as [(CGFloat, CGFloat)] { dot(x, y, 0.2, piece.a) }
                dot(0.5, 0.5, 0.13, piece.b)
            case .rings: dot(0, 1, 0.92, piece.a); dot(0, 1, 0.66, piece.bg); dot(0, 1, 0.4, piece.b)
            }
        }
        .clipShape(GeometryRound(part: 0.2)).padding(1.5)
    }
}
/// Corners that grow with the shape.
struct GeometryRound: Shape {
    let part: CGFloat
    func path(in r: CGRect) -> Path { Path(roundedRect: r, cornerRadius: min(r.width, r.height) * part) }
}
