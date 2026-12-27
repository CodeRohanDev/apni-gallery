import SwiftUI
import Vision

/// Shows a photo; when several people are in view, the person zooms (or taps) until only one is. That face becomes a member's picture.
struct ChooseFace: View {
    let ask: Store.Choosing
    @Environment(Store.self) private var store
    @State private var photo: UIImage?
    @State private var faces: [CGRect]?
    @State private var failed = false
    @State private var busy = false
    @State private var size = CGSize.zero
    @State private var scale = 1.0
    @State private var pan = CGSize.zero
    @State private var tapped: CGRect?
    @State private var held: (scale: Double, pan: CGSize)?

    // Picture pixels -> screen
    private var fit: Double { photo.map { min(size.width / $0.size.width, size.height / $0.size.height) } ?? 1 }
    private func screen(_ r: CGRect) -> CGRect {
        guard let b = photo?.size else { return .zero }
        let k = fit * scale
        return CGRect(x: (r.minX - b.width / 2) * k + pan.width + size.width / 2, y: (r.minY - b.height / 2) * k + pan.height + size.height / 2, width: r.width * k, height: r.height * k)
    }
    private func middle(_ r: CGRect) -> CGPoint { let s = screen(r); return CGPoint(x: s.midX, y: s.midY) }
    private func move(to s: Double, _ p: CGSize) {
        guard let b = photo?.size else { return }
        scale = min(max(s, 1), 14)
        let x = b.width * fit * scale / 2, y = b.height * fit * scale / 2 // any part can be brought to the middle
        pan = CGSize(width: min(max(p.width, -x), x), height: min(max(p.height, -y), y))
    }

    var body: some View {
        let seen = (faces ?? []).filter { CGRect(origin: .zero, size: size).contains(middle($0)) }
        let one = tapped ?? (seen.count == 1 ? seen[0] : nil), many = one == nil && seen.count > 1
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Tile("xmark", tr("Close", "बंद करें"), fill: .white.opacity(0.12), on: .white, action: close)
                Text(tr("Picture of \(ask.member.name)", "\(ask.member.name) की फ़ोटो")).type(.titleLarge).lineLimit(1)
                Spacer(minLength: 0)
            }
            .padding(12)
            ZStack {
                Color.clear
                if failed { Text(tr("This photo could not be opened", "यह फ़ोटो नहीं खुली")).type(.bodyLarge) }
                else if let photo {
                    Image(uiImage: photo).resizable().scaledToFit().scaleEffect(scale).offset(pan)
                    ForEach((faces ?? []).indices, id: \.self) { i in
                        let f = faces![i], r = screen(f)
                        RoundedRectangle(cornerRadius: 14).stroke(f == one ? Color.marigold : .white.opacity(0.75), lineWidth: f == one ? 4 : 2).frame(width: r.width, height: r.height).position(x: r.midX, y: r.midY)
                    }
                } else { ProgressView().controlSize(.large).tint(.marigold) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity).clipped().contentShape(Rectangle())
            .onGeometryChange(for: CGSize.self) { $0.size } action: { size = $0 }
            .gesture(DragGesture(minimumDistance: 4).simultaneously(with: MagnifyGesture()).onChanged { v in
                let was = held ?? (scale, pan)
                held = was; tapped = nil
                let by = v.second?.magnification ?? 1, next = min(max(was.scale * by, 1), 14), k = next / was.scale
                let at = v.second.map { CGSize(width: $0.startLocation.x - size.width / 2, height: $0.startLocation.y - size.height / 2) } ?? .zero, step = v.first?.translation ?? .zero
                move(to: next, CGSize(width: (was.pan.width - at.width) * k + at.width + step.width, height: (was.pan.height - at.height) * k + at.height + step.height))
            }.onEnded { _ in held = nil })
            .onTapGesture { p in
                // A tap on a face brings it close, for hands that find pinching hard
                guard let b = photo?.size, let f = faces?.min(by: { far($0, p) < far($1, p) }) else { return }
                let goal = min(max(min(size.width, size.height) * 0.55 / (max(f.width, f.height) * fit), 1), 14)
                withAnimation(.easeInOut(duration: 0.3)) { tapped = f; move(to: goal, CGSize(width: -(f.midX - b.width / 2) * fit * goal, height: -(f.midY - b.height / 2) * fit * goal)) }
            }
            VStack(spacing: 14) {
                Text(words(one, many)).type(.titleSmall).multilineTextAlignment(.center).foregroundStyle(many ? .ink : .white).padding(.horizontal, 16).padding(.vertical, 12).background(many ? .marigold : .white.opacity(0.12), in: RoundedRectangle(cornerRadius: 20))
                BigButton(tr("Use this face", "यही चेहरा लें"), icon: "checkmark", kind: .marigold, enabled: one != nil, busy: busy) { if let one { use(one) } }
            }
            .padding(18)
        }
        .foregroundStyle(.white).background(Color.ink.ignoresSafeArea()).accessibilityAction(.escape, close)
        .task {
            let f = ask.photo
            guard let i = await Task.detached(operation: { Images.shrink(f, 2000) }).value else { failed = true; return }
            photo = i
            faces = await Task.detached { look(i) }.value
        }
    }
    private func far(_ f: CGRect, _ p: CGPoint) -> Double { let m = middle(f); return hypot(m.x - p.x, m.y - p.y) }
    private func close() { try? FileManager.default.removeItem(at: ask.photo); withAnimation { store.choosing = nil } }
    private func words(_ one: CGRect?, _ many: Bool) -> String {
        if failed { return tr("Go back and choose another one.", "वापस जाकर दूसरी चुनें।") }
        guard let faces else { return tr("Looking for faces", "चेहरे ढूँढ रहे हैं") }
        if faces.isEmpty { return tr("No clear face here. Choose a photo where the face is bigger.", "यहाँ कोई साफ़ चेहरा नहीं है। ऐसी फ़ोटो चुनें जिसमें चेहरा बड़ा हो।") }
        if many { return tr("There are more people here. Zoom in on one person, or tap their face.", "यहाँ एक से ज़्यादा लोग हैं। एक व्यक्ति पर ज़ूम करें, या उनका चेहरा दबाएँ।") }
        if one == nil { return tr("Move the photo until a face is in view.", "फ़ोटो खिसकाएँ जब तक चेहरा न दिखे।") }
        return tr("The whole family will see this picture.", "यह फ़ोटो पूरे परिवार को दिखेगी।")
    }
    private func use(_ f: CGRect) {
        guard let photo else { return }
        busy = true
        Task {
            guard let jpg = portrait(photo, f).jpegData(compressionQuality: 0.9) else { busy = false; return }
            await store.act(tr("Picture saved", "फ़ोटो लग गई")) { try await Api.shared.call("PUT", ask.member.path, raw: jpg) }.value
            close()
        }
    }
}
/// Every clear face, in the picture's own points from the top left.
private func look(_ i: UIImage) -> [CGRect] {
    guard let c = i.cgImage else { return [] }
    let q = VNDetectFaceRectanglesRequest()
    try? VNImageRequestHandler(cgImage: c, orientation: .up).perform([q]) // shrink() already turned it upright
    let w = i.size.width, h = i.size.height
    return (q.results ?? []).filter { $0.confidence > 0.5 }.map { CGRect(x: $0.boundingBox.minX * w, y: (1 - $0.boundingBox.maxY) * h, width: $0.boundingBox.width * w, height: $0.boundingBox.height * h) }
}
/// The face with room around it, as a 480 px square.
private func portrait(_ i: UIImage, _ f: CGRect) -> UIImage {
    let side = min(max(f.width, f.height) * 1.8, min(i.size.width, i.size.height)), k = 480 / side
    let x = min(max(f.midX - side / 2, 0), i.size.width - side), y = min(max(f.midY - side / 2, 0), i.size.height - side)
    let o = UIGraphicsImageRendererFormat(); o.scale = 1; o.opaque = true; o.preferredRange = .standard
    return UIGraphicsImageRenderer(size: CGSize(width: 480, height: 480), format: o).image { _ in i.draw(in: CGRect(x: -x * k, y: -y * k, width: i.size.width * k, height: i.size.height * k)) }
}
