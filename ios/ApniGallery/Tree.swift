import PhotosUI
import SwiftUI

struct TreeScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var chosen: String?
    @State private var faces: [String: UIImage] = [:]
    @State private var poster: Poster?
    @State private var ask: Ask?
    @State private var picking = false
    @State private var picked: PhotosPickerItem?
    @State private var pictureOf: Relative?
    private enum Ask: Identifiable { case print, add(Relative), edit(Relative); var id: String { switch self { case .print: "print"; case .add(let r): "add" + r.id; case .edit(let r): "edit" + r.id } } }

    private var tree: [Relative] { store.info?.tree ?? [] }
    var body: some View {
        let who = tree.first { $0.id == chosen }
        PageBox(back: { if chosen != nil { chosen = nil } else { store.go(.none) } }) {
            VStack(spacing: 0) {
                Header(title: tr("Family tree", "परिवार का पेड़"), subtitle: tree.isEmpty ? nil : tr("Tap someone to open them", "किसी को छूकर खोलें"), onBack: { store.go(.none) }) {
                    if !tree.isEmpty { Tile("printer.fill", tr("Print or send", "छापें या भेजें"), fill: .marigold, on: .ink) { chosen = nil; ask = .print } }
                }
                if let info = store.info {
                    if tree.isEmpty {
                        Empty(title: tr("Start with yourself", "ख़ुद से शुरू करें"), text: tr("Then add your parents, brothers and sisters, and children. The whole family sees the tree and can add to it.", "फिर माता-पिता, भाई-बहन और बच्चे जोड़ें। पूरा परिवार इसे देखेगा और इसमें जोड़ सकेगा।"), start: 2, action: tr("Add me", "मुझे जोड़ें")) {
                            store.act { try await Api.shared.call("POST", "/tree", ["name": info.member(info.me)?.name ?? "?", "member_id": info.me]) }
                        }
                    } else {
                        Slide(options: [("tree.fill", tr("Tree", "पेड़")), ("leaf.fill", tr("Vine", "बेल"))], chosen: Binding(get: { prefs.vine ? 1 : 0 }, set: { chosen = nil; prefs.vine = $0 == 1 }), height: 50).padding(.horizontal, 16).padding(.bottom, 12)
                        ZStack(alignment: .bottom) {
                            if let poster { TableTop(poster: poster, chosen: $chosen, me: tree.first { $0.memberId == info.me }?.id).id(prefs.vine).ignoresSafeArea(edges: .bottom) }
                            if let who { About(r: who, info: info, add: { ask = .add(who) }, edit: { ask = .edit(who) }) { pictureOf = who; picking = true }.transition(.move(edge: .bottom).combined(with: .opacity)) }
                        }
                        .frame(maxHeight: .infinity).animation(.spring(response: 0.34, dampingFraction: 0.8), value: who?.id)
                    }
                } else { Empty(title: tr("Join your family first", "पहले परिवार से जुड़ें"), text: tr("The tree is shared with everyone in the Family tab.", "यह पेड़ परिवार में सबको दिखता है।"), start: 2) }
            }
        }
        .task(id: store.info?.tree) { faces = await loadFaces(store.info) }
        .onChange(of: "\(tree.hashValue)\(faces.count)\(prefs.vine)\(prefs.treeTitle)\(prefs.treePaper)\(prefs.hindi)", initial: true) { draw() }
        .onChange(of: faces) { draw() }
        .photosPicker(isPresented: $picking, selection: $picked, matching: .images)
        .onChange(of: picked) {
            guard let p = picked, let r = pictureOf else { return }
            picked = nil
            Task { if let c = try? await p.loadTransferable(type: Copied.self) { store.choosing = Store.Choosing(photo: c.url, member: r.asMember(store.info)) } else { store.say(tr("This photo could not be opened", "यह फ़ोटो नहीं खुली")) } }
        }
        .sheet(item: $ask) { a in
            if let info = store.info {
                switch a {
                case .print: if let poster { PrintSheet(poster: poster) }
                case .add(let of):
                    PersonSheet(title: tr("Add to \(of.name)", "\(of.name) से जोड़ें"), start: nil, relations: free(of), info: info) { o, relation in store.act { try await Api.shared.call("POST", "/tree", o.merging(["of": of.id, "relation": relation]) { a, _ in a }) } }
                case .edit(let r):
                    PersonSheet(title: tr("Change \(r.name)", "\(r.name) को बदलें"), start: r, relations: [], info: info, onRemove: info.isAdmin || r.ownerId == info.me ? { chosen = nil; store.act { try await Api.shared.call("DELETE", "/tree/\(r.id)") } } : nil) { o, _ in store.act { try await Api.shared.call("PATCH", "/tree/\(r.id)", o) } }
                }
            }
        }
    }
    private func draw() {
        if tree.isEmpty { poster = nil; return }
        let t = prefs.treeTitle.trimmingCharacters(in: .whitespaces), name = t.isEmpty ? tr("Our family", "हमारा परिवार") : t
        poster = prefs.vine ? Vine(tree, faces, name, vinePapers[prefs.treePaper]) : Poster(tree, faces, name, papers[prefs.treePaper])
    }
    private func free(_ of: Relative) -> [(String, String)] {
        var l: [(String, String)] = []
        if of.parents.count < 2 { l.append(("parent", tr("Parent", "माता या पिता"))) }
        if of.partner == nil { l.append(("partner", tr("Husband or wife", "पति या पत्नी"))) }
        l.append(("child", tr("Child", "बच्चा")))
        if !of.parents.isEmpty { l.append(("sibling", tr("Brother or sister", "भाई या बहन"))) }
        return l
    }
}

// MARK: - The table

/// The poster on the table: drag it, pinch it, tap a person.
private struct TableTop: UIViewRepresentable {
    let poster: Poster
    @Binding var chosen: String?
    let me: String?
    func makeUIView(context: Context) -> TableView { TableView() }
    func updateUIView(_ v: TableView, context: Context) { v.choose = { id in DispatchQueue.main.async { chosen = id } }; v.show(poster, me: me); v.pick(chosen) }
}

private final class TableView: UIScrollView, UIScrollViewDelegate {
    private final class Sheet: UIView {
        var poster: Poster?, grown = 0.0
        override func draw(_ r: CGRect) { if let g = UIGraphicsGetCurrentContext() { poster?.draw(g, grown: grown) } }
    }
    private let sheet = Sheet(), ring = CAShapeLayer()
    private var me: String?, chosen: String?, laid = CGSize.zero, link: CADisplayLink?, began: CFTimeInterval = 0
    var choose: (String?) -> Void = { _ in }

    init() {
        super.init(frame: .zero)
        delegate = self; showsVerticalScrollIndicator = false; showsHorizontalScrollIndicator = false; contentInsetAdjustmentBehavior = .never; decelerationRate = .fast
        sheet.backgroundColor = .clear; sheet.contentMode = .redraw
        sheet.layer.shadowColor = UIColor(cgColor: paint(0x11153B)).cgColor; sheet.layer.shadowOpacity = 0.25; sheet.layer.shadowRadius = 14; sheet.layer.shadowOffset = CGSize(width: 0, height: 6)
        ring.fillColor = nil; ring.strokeColor = paint(0xFFB31F); ring.lineWidth = 6; ring.isHidden = true; sheet.layer.addSublayer(ring)
        addSubview(sheet)
        let one = UITapGestureRecognizer(target: self, action: #selector(tapped(_:))), two = UITapGestureRecognizer(target: self, action: #selector(twice(_:)))
        two.numberOfTapsRequired = 2; one.require(toFail: two); addGestureRecognizer(one); addGestureRecognizer(two)
    }
    required init?(coder: NSCoder) { nil }

    func show(_ p: Poster, me: String?) {
        self.me = me
        guard sheet.poster !== p else { return }
        let old = sheet.poster; sheet.poster = p
        if old?.width != p.width || old?.height != p.height { laid = .zero; setNeedsLayout() }
        sheet.setNeedsDisplay(); label()
    }
    private var foot: CGFloat { chosen == nil ? 40 : bounds.height * 0.7 } // the panel covers the lower part
    override func layoutSubviews() {
        super.layoutSubviews()
        guard laid != bounds.size, bounds.width > 0, let p = sheet.poster else { return }
        laid = bounds.size
        zoomScale = 1; sheet.frame = CGRect(x: 0, y: 0, width: p.width, height: p.height); contentSize = sheet.bounds.size
        sheet.layer.shadowPath = CGPath(rect: sheet.bounds, transform: nil)
        let fit = min((bounds.width - 20) / p.width, (bounds.height - 50) / p.height)
        minimumZoomScale = fit; maximumZoomScale = fit * 8
        // Big families start close enough to read a name, around yourself
        zoomScale = fit >= 0.48 ? fit : 0.62
        centre()
        let at = me.flatMap { p.at[$0] } ?? CGPoint(x: p.width / 2, y: p.height / 2)
        contentOffset = place(at, zoomScale, 0.5)
        if link == nil, began == 0 { began = CACurrentMediaTime(); link = CADisplayLink(target: self, selector: #selector(grow)); link?.add(to: .main, forMode: .common) }
        sharpen(); label()
    }
    override func didMoveToWindow() { super.didMoveToWindow(); if window == nil { link?.invalidate(); link = nil; sheet.grown = 1 } } // a link holds its target
    @objc private func grow() {
        let t = UIAccessibility.isReduceMotionEnabled ? 1 : min(1, (CACurrentMediaTime() - began) / 1.9)
        sheet.grown = 1 - pow(1 - t, 2.2)
        if t >= 1 { link?.invalidate(); link = nil; sharpen() }
        sheet.setNeedsDisplay()
    }
    /// Sharp at the present zoom, coarser while it grows.
    /// ponytail: one picture of the whole sheet, at most 24 million points (96 MB). Zoomed far into a very big tree it gets a little soft; a CATiledLayer would cure that.
    private func sharpen() {
        guard let p = sheet.poster else { return }
        let want = min(zoomScale * traitCollection.displayScale * (link == nil ? 1 : 0.6), (24_000_000 / (p.width * p.height)).squareRoot())
        if abs(sheet.contentScaleFactor - want) > 0.01 { sheet.contentScaleFactor = want; sheet.setNeedsDisplay() }
    }
    private func centre() {
        let s = contentSize
        contentInset = UIEdgeInsets(top: max(10, (bounds.height - 40 - s.height) / 2), left: max(10, (bounds.width - s.width) / 2), bottom: foot, right: max(10, (bounds.width - s.width) / 2))
    }
    private func place(_ p: CGPoint, _ s: CGFloat, _ down: CGFloat) -> CGPoint {
        let w = sheet.bounds.width * s, h = sheet.bounds.height * s
        func kept(_ v: CGFloat, _ low: CGFloat, _ high: CGFloat) -> CGFloat { min(max(v, low), max(low, high)) }
        let x = w <= bounds.width - 20 ? (w - bounds.width) / 2 : kept(p.x * s - bounds.width / 2, -10, w - bounds.width + 10)
        let y = h <= bounds.height - 50 && chosen == nil ? -(bounds.height - 40 - h) / 2 : kept(p.y * s - bounds.height * down, chosen == nil ? -10 : -bounds.height * down, h - bounds.height + foot)
        return CGPoint(x: x, y: y)
    }
    func viewForZooming(in s: UIScrollView) -> UIView? { sheet }
    func scrollViewDidZoom(_ s: UIScrollView) { centre() }
    func scrollViewDidEndZooming(_ s: UIScrollView, with v: UIView?, atScale: CGFloat) { sharpen() }

    private func person(_ at: CGPoint) -> String? { sheet.poster?.at.first { CGRect(x: $1.x - 50, y: $1.y - 62, width: 100, height: 152).contains(at) }?.key }
    @objc private func tapped(_ g: UITapGestureRecognizer) { choose(person(g.location(in: sheet))) }
    @objc private func twice(_ g: UITapGestureRecognizer) {
        let near = zoomScale > minimumZoomScale * 1.3
        if near { setZoomScale(minimumZoomScale, animated: true); return }
        let at = g.location(in: sheet), s = minimumZoomScale * 2.4
        zoom(to: CGRect(x: at.x - bounds.width / s / 2, y: at.y - bounds.height / s / 2, width: bounds.width / s, height: bounds.height / s), animated: true)
    }
    func pick(_ id: String?) {
        guard id != chosen, let p = sheet.poster, laid != .zero else { return }
        chosen = id
        CATransaction.begin(); CATransaction.setDisableActions(true)
        ring.isHidden = true
        if let id, let at = p.at[id] { ring.path = p.outline(at.x, at.y, 53); ring.isHidden = false }
        CATransaction.commit()
        UIView.animate(withDuration: 0.42, delay: 0, usingSpringWithDamping: 1, initialSpringVelocity: 0, options: [.allowUserInteraction, .beginFromCurrentState]) {
            if let id, let at = p.at[id] {
                let s = min(max(self.zoomScale, 0.8), self.maximumZoomScale)
                self.zoomScale = s; self.centre(); self.contentOffset = self.place(at, s, 0.3)
            } else {
                self.centre()
                let mid = CGPoint(x: (self.contentOffset.x + self.bounds.width / 2) / self.zoomScale, y: (self.contentOffset.y + self.bounds.height / 2) / self.zoomScale)
                self.contentOffset = self.place(mid, self.zoomScale, 0.5)
            }
        } completion: { _ in self.sharpen(); self.label() }
    }
    /// Everyone can be found by VoiceOver.
    private func label() {
        guard let p = sheet.poster else { return }
        sheet.accessibilityElements = p.tree.compactMap { r in
            guard let at = p.at[r.id] else { return nil }
            let e = Person(accessibilityContainer: sheet); e.accessibilityLabel = [r.name, r.years].compactMap { $0 }.joined(separator: ", "); e.accessibilityTraits = r.id == chosen ? [.button, .selected] : .button
            e.accessibilityFrameInContainerSpace = CGRect(x: at.x - 50, y: at.y - 50, width: 100, height: 140); e.open = { [weak self] in self?.choose(r.id) }
            return e
        }
    }
    private final class Person: UIAccessibilityElement { var open: () -> Void = {}; override func accessibilityActivate() -> Bool { open(); return true } }
}

// MARK: - Sheets

private struct PrintSheet: View {
    let poster: Poster
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @Environment(\.dismiss) private var dismiss
    @State private var busy = false
    var body: some View {
        @Bindable var p = prefs
        Sheet {
            Text(tr("Print or send", "छापें या भेजें")).type(.headlineSmall)
            Still(key: "\(ObjectIdentifier(poster))") { poster } draw: { p, g, size in g.scaleBy(x: size.width / p.width, y: size.width / p.width); p.draw(g) }
                .aspectRatio(poster.width / poster.height, contentMode: .fit).frame(maxHeight: 300).shadow(color: .ink.opacity(0.25), radius: 8, y: 4).frame(maxWidth: .infinity).padding(.vertical, 16)
            Chips(names: (poster is Vine ? vinePapers : papers).map { tr($0.en, $0.hi) }, chosen: prefs.treePaper) { prefs.treePaper = $0 }
            Field(label: tr("Family name, for example Sharma family", "परिवार का नाम, जैसे शर्मा परिवार"), text: $p.treeTitle, most: 40, caps: .words).padding(.top, 14)
            BigButton(tr("PDF for printing", "छापने के लिए PDF"), icon: "printer.fill", kind: .marigold, busy: busy) { make("pdf") }.padding(.top, 16)
            BigButton(tr("Send as a picture", "तस्वीर बनाकर भेजें"), icon: "square.and.arrow.up", kind: .quiet, enabled: !busy) { make("jpg") }.padding(.top, 10)
            Text(tr("A3 looks best on a wall. A4 works too.", "दीवार के लिए A3 सबसे अच्छा है। A4 भी चलेगा।")).type(.bodyMedium).foregroundStyle(look.c.onSoft).padding(.top, 12)
        }
    }
    private func make(_ kind: String) {
        busy = true
        let clean = prefs.treeTitle.trimmingCharacters(in: .whitespaces).components(separatedBy: CharacterSet(charactersIn: "/\\:*?\"<>|")).joined(separator: "_")
        let file = FileManager.default.temporaryDirectory.appendingPathComponent((clean.isEmpty ? "Family tree" : clean) + "." + kind)
        Task {
            await Task.yield() // so the button can show that it is busy
            do {
                if kind == "pdf" { try pdf(to: file) } else { try picture(to: file) }
                dismiss()
                try? await Task.sleep(for: .seconds(0.5)) // one sheet has to leave before the next comes
                store.sharing = Store.Shared(urls: [file])
            } catch { store.say(tr("Could not save it. Check free space on the phone.", "सेव नहीं हुआ। फ़ोन में ख़ाली जगह देखें।")) }
            busy = false
        }
    }
    private func pdf(to file: URL) throws {
        let flat = poster.width > poster.height, page = CGRect(x: 0, y: 0, width: flat ? 1191 : 842, height: flat ? 842 : 1191) // A3
        try UIGraphicsPDFRenderer(bounds: page).writePDF(to: file) { c in c.beginPage(); let s = page.width / poster.width; c.cgContext.scaleBy(x: s, y: s); poster.draw(c.cgContext) }
    }
    private func picture(to file: URL) throws {
        let s = 3508 / max(poster.width, poster.height), f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = true; f.preferredRange = .standard
        let i = UIGraphicsImageRenderer(size: CGSize(width: (poster.width * s).rounded(.down), height: (poster.height * s).rounded(.down)), format: f)
        try i.jpegData(withCompressionQuality: 0.93) { c in c.cgContext.scaleBy(x: s, y: s); poster.draw(c.cgContext) }.write(to: file, options: .atomic)
    }
}

private struct About: View {
    let r: Relative, info: Family
    let add: () -> Void, edit: () -> Void, picture: () -> Void
    @Environment(\.look) private var look
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 0) {
                    Text(r.name).type(.headlineSmall, hindi: prefs.hindi || hasDevanagari(r.name)).lineLimit(2)
                    if let years { Text(years).type(.bodyLarge).foregroundStyle(look.c.onSoft) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if r.memberId == nil || info.isAdmin || r.memberId == info.me { Tile("camera.fill", tr("Choose a picture of \(r.name)", "\(r.name) की फ़ोटो चुनें"), action: picture) }
                Tile("pencil", tr("Change \(r.name)", "\(r.name) को बदलें"), action: edit)
            }
            BigButton(tr("Add a relative", "रिश्तेदार जोड़ें"), icon: "person.badge.plus", kind: .marigold, action: add)
        }
        .padding(18).background(look.c.card, in: RoundedRectangle(cornerRadius: 30)).shadow(color: .ink.opacity(0.18), radius: 16, y: 6).padding(14)
    }
    private var years: String? {
        if let b = r.born, r.died == nil { return tr("Born \(b), about \(Calendar.gregorian.component(.year, from: Date()) - b)", "जन्म \(b), क़रीब \(Calendar.gregorian.component(.year, from: Date()) - b) साल") }
        if let d = r.died, r.born == nil { return tr("Died \(d)", "निधन \(d)") }
        return r.years
    }
}

private struct PersonSheet: View {
    let title: String, start: Relative?, relations: [(String, String)], info: Family
    var onRemove: (() -> Void)? = nil
    let onOk: ([String: Any?], String) -> Void
    @State private var relation = 0
    @State private var name = ""
    @State private var born = ""
    @State private var died = ""
    @State private var member: String?
    @State private var removing = false
    @Environment(\.look) private var look
    @Environment(\.dismiss) private var dismiss

    private var order: Bool { if let b = Int(born), let d = Int(died) { d < b } else { false } }
    private var clean: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
    var body: some View {
        let taken = Set(info.tree.compactMap(\.memberId)), members = info.members.filter { $0.active && (!taken.contains($0.id) || $0.id == start?.memberId) }
        Sheet {
            Text(title).type(.headlineSmall).padding(.bottom, 14)
            if !relations.isEmpty { Chips(names: relations.map(\.1), chosen: relation) { relation = $0 } }
            if !members.isEmpty {
                Text(tr("Do they use this app?", "क्या ये यह ऐप चलाते हैं?")).type(.titleSmall).padding(.top, 14).padding(.bottom, 8)
                Chips(names: [tr("No", "नहीं")] + members.map(\.name), chosen: (members.firstIndex { $0.id == member } ?? -1) + 1) { i in let m = i == 0 ? nil : members[i - 1]; member = m?.id; if let m, clean.isEmpty { name = m.name } }
            }
            Field(label: tr("Name", "नाम"), text: $name, caps: .words).padding(.top, 14)
            HStack(alignment: .top, spacing: 10) {
                Field(label: tr("Year of birth", "जन्म का साल"), text: $born, most: 4, error: born.count == 4 && badYear(born) ? tr("Check the year", "साल देखें") : nil, keyboard: .numberPad)
                Field(label: tr("Year of death", "निधन का साल"), text: $died, most: 4, error: died.count == 4 && (badYear(died) || order) ? tr("Check the year", "साल देखें") : nil, keyboard: .numberPad)
            }
            .padding(.top, 10)
            Text(tr("Leave a year empty if you don't know it.", "साल न पता हो तो ख़ाली छोड़ दें।")).type(.bodySmall).foregroundStyle(look.c.onSoft).padding(.top, 6)
            BigButton(tr("Save", "सेव करें"), kind: .marigold, enabled: !clean.isEmpty && !badYear(born) && !badYear(died) && !order) {
                dismiss(); onOk(["name": clean, "born": Int(born), "died": Int(died), "member_id": member], relations[safe: relation]?.0 ?? "")
            }
            .padding(.top, 16)
            if onRemove != nil { BigButton(tr("Take out of the tree", "पेड़ से हटाएँ"), icon: "trash", kind: .quiet) { removing = true }.padding(.top, 10) }
        }
        .onAppear { if let start, name.isEmpty { name = start.name; born = start.born.map(String.init) ?? ""; died = start.died.map(String.init) ?? ""; member = start.memberId } }
        .sheet(isPresented: $removing) {
            Confirm(title: tr("Take \(start?.name ?? "") out?", "\(start?.name ?? "") को हटाएँ?"), text: tr("Everyone in the family will stop seeing them in the tree. Relatives stay, but lose their link through this person. No photo is deleted.", "परिवार में किसी को ये पेड़ में नहीं दिखेंगे। रिश्तेदार रहेंगे, पर इनसे जुड़ी कड़ी टूट जाएगी। कोई फ़ोटो नहीं हटेगी।"), yes: tr("Take out", "हटाएँ")) { dismiss(); onRemove?() }
        }
    }
}
