import AVFoundation
import SwiftUI
import UIKit

struct Act: Identifiable { let icon: String, label: String; var main = false; let run: (Item) -> Void; var id: String { label } }

/// Full screen, one at a time: pinch or double tap to zoom, swipe sideways for the next, up or down to close.
struct Viewer: View {
    let items: [Item]
    let start: String
    let subtitle: (Item) -> String?
    let details: (Item) -> [(String, String)]
    let actions: (Item) -> [Act]
    var like: ((Item) -> Void)? = nil
    var talk: ((Item) -> Void)? = nil
    let close: () -> Void

    @State private var current = ""
    @State private var chrome = true
    @State private var drag = 0.0
    @State private var info = false
    @State private var choosing = false
    /// Seconds per photo; 0 = no slideshow.
    @State private var slides = 0
    @State private var playback: Playback?
    @Environment(\.verticalSizeClass) private var tall

    private var item: Item? { items.first { $0.id == current } ?? items.first { $0.id == start } ?? items.first }
    private var tools: Bool { chrome && drag == 0 && slides == 0 }

    var body: some View {
        ZStack {
            Color.black.opacity(min(max(1 - abs(drag) / 550, 0.25), 1)).ignoresSafeArea()
            if let item {
                Pager(items: items, current: Binding(get: { item.id }, set: { current = $0 }), playback: playback, onTap: tap, onDrag: { drag = $0 }, onDrop: drop).ignoresSafeArea()
                if let playback, item.isVideo { VideoControls(playback: playback, shown: tools, lift: tall == .compact ? 8 : like != nil ? 156 : 96, auto: { if chrome, slides == 0 { withAnimation { chrome = false } } }) }
                if tools { bars(item) }
            }
        }
        .foregroundStyle(.white).statusBarHidden(!chrome || slides > 0).persistentSystemOverlays(chrome ? .automatic : .hidden)
        .onAppear { if current.isEmpty { current = start }; load() }
        .onChange(of: current) { load() }
        .onChange(of: items.isEmpty) { if items.isEmpty { close() } }
        .onDisappear { playback?.stop(); UIApplication.shared.isIdleTimerDisabled = Uploads.shared.sending; turn(.portrait, only: true) }
        .task(id: "\(current)\(slides)") { // the slideshow; videos play to their end
            guard slides > 0, let item, !item.isVideo else { return }
            try? await Task.sleep(for: .seconds(slides))
            if !Task.isCancelled { next() }
        }
        .onChange(of: playback?.ended) { if slides > 0, playback?.ended == true { next() } else if playback?.ended == true { withAnimation { chrome = true } } }
        .onChange(of: slides) { UIApplication.shared.isIdleTimerDisabled = slides > 0 || Uploads.shared.sending }
        .sheet(isPresented: $info) { if let item { Details(item: item, more: details(item)) } }
        .sheet(isPresented: $choosing) { Slideshow { slides = $0; chrome = false } }
        .accessibilityAction(.escape, close)
    }
    private func load() {
        guard let item else { return }
        if playback?.item.id != item.id { playback?.stop(); playback = item.isVideo ? Playback(item) : nil }
    }
    private func tap() { withAnimation(.easeOut(duration: 0.2)) { if slides > 0 { slides = 0; chrome = true } else { chrome.toggle() } } }
    private func drop(_ speed: Double) {
        if abs(drag) > 110 || (abs(speed) > 900 && speed * drag > 0) { close() } else { withAnimation(.spring(response: 0.28, dampingFraction: 0.8)) { drag = 0 } }
    }
    private func next() {
        guard let k = items.firstIndex(where: { $0.id == current }) else { return }
        if items.count == 1 { slides = 0; return }
        current = items[(k + 1) % items.count].id
    }

    private var glass: Color { .ink.opacity(0.72) }
    @ViewBuilder private func bars(_ item: Item) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Tile("arrow.left", tr("Back", "वापस"), fill: glass, on: .white, action: close)
                VStack(spacing: 0) {
                    Text(format(item.date, "d MMM yyyy, h:mm a")).type(.titleSmall)
                    if let s = subtitle(item) { Text(s).type(.bodySmall).opacity(0.8) }
                }
                .lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 16).padding(.vertical, 6).background(glass, in: RoundedRectangle(cornerRadius: 20)).frame(maxWidth: .infinity)
                if items.count > 1 { Tile("play.rectangle.on.rectangle", tr("Slideshow", "स्लाइडशो"), fill: glass, on: .white) { choosing = true } }
                Tile("info", tr("Details", "जानकारी"), fill: glass, on: .white) { info = true }
            }
            .padding(12)
            Spacer()
            if !(tall == .compact && item.isVideo) {
                if let like, let talk {
                    HStack(spacing: 8) {
                        Button { like(item) } label: {
                            HStack(spacing: 8) {
                                Image(systemName: item.liked ? "heart.fill" : "heart").font(.system(size: 20, weight: .semibold)).foregroundStyle(item.liked ? Color(0xE0244F) : .white).symbolEffect(.bounce, value: item.liked)
                                if item.likes > 0 { Text("\(item.likes)").type(.titleSmall).foregroundStyle(item.liked ? .ink : .white) }
                            }
                            .padding(.horizontal, 18).frame(height: 48).background(item.liked ? .blush : glass, in: Capsule())
                        }
                        .accessibilityLabel(tr("Like", "पसंद करें")).accessibilityAddTraits(item.liked ? .isSelected : []).sensoryFeedback(.impact, trigger: item.liked)
                        Button { talk(item) } label: {
                            HStack(spacing: 8) { Image(systemName: "bubble").font(.system(size: 19, weight: .semibold)); Text(item.comments > 0 ? "\(item.comments)" : tr("Comment", "टिप्पणी")).type(.titleSmall) }
                                .padding(.horizontal, 18).frame(height: 48).background(glass, in: Capsule())
                        }
                        .accessibilityLabel(tr("Comments", "टिप्पणियाँ"))
                        Spacer()
                    }
                    .buttonStyle(.plain).frame(maxWidth: 480).padding(.horizontal, 12)
                }
                let list = actions(item)
                if !list.isEmpty {
                    HStack(spacing: 4) {
                        ForEach(list) { a in
                            Button { a.run(item) } label: {
                                VStack(spacing: 4) { Image(systemName: a.icon).font(.system(size: 19, weight: .semibold)).frame(height: 24); Text(a.label).type(.labelMedium).lineLimit(1).minimumScaleFactor(0.7) }
                                    .foregroundStyle(a.main ? .ink : .white).padding(.vertical, 9).frame(maxWidth: .infinity).background(a.main ? .marigold : .clear, in: RoundedRectangle(cornerRadius: 24)).contentShape(Rectangle())
                            }
                        }
                    }
                    .buttonStyle(.plain).padding(6).background(glass, in: RoundedRectangle(cornerRadius: 30)).frame(maxWidth: 480).padding(12)
                }
            }
        }
        .transition(.opacity)
    }
}

private struct Slideshow: View {
    let begin: (Int) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.look) private var look
    var body: some View {
        Sheet {
            Text(tr("Slideshow", "स्लाइडशो")).type(.headlineSmall)
            Text(tr("How long should each photo stay?", "हर फ़ोटो कितनी देर रहे?")).type(.bodyLarge).foregroundStyle(look.c.onSoft).padding(.top, 4).padding(.bottom, 16)
            HStack(spacing: 10) { ForEach([3, 5, 10], id: \.self) { s in BigButton(tr("\(s) s", "\(s) से."), kind: .marigold) { dismiss(); begin(s) } } }
            Text(tr("To see it on a TV: open Control Centre, tap Screen Mirroring, choose the TV, then start.", "टीवी पर देखने के लिए: Control Centre खोलें, Screen Mirroring दबाएँ, टीवी चुनें, फिर शुरू करें।")).type(.bodySmall).foregroundStyle(look.c.onSoft).padding(.top, 12)
        }
    }
}

private struct Details: View {
    let item: Item
    let more: [(String, String)]
    @State private var name: String?
    @State private var size: Int64 = 0
    @Environment(\.look) private var look
    var body: some View {
        Sheet {
            if let n = item.name.isEmpty ? name : item.name { Text(n).type(.titleLarge, hindi: hasDevanagari(n)).padding(.bottom, 14) }
            row(tr("Date", "तारीख़"), format(item.date, "d MMMM yyyy, h:mm a"))
            if max(item.size, size) > 0 { row(tr("Size", "साइज़"), bytes(max(item.size, size))) }
            if item.width > 0 { row(tr("Dimensions", "आकार"), "\(item.width) × \(item.height)") }
            if item.isVideo, item.duration > 0 { row(tr("Length", "लंबाई"), clock(item.duration)) }
            ForEach(more, id: \.0) { row($0.0, $0.1) }
        }
        .task { if item.home == .phone, let a = Local.asset(item.id) { name = Local.name(a); size = Local.size(a) } }
    }
    private func row(_ k: String, _ v: String) -> some View {
        HStack(alignment: .top) { Text(k).type(.bodyLarge).foregroundStyle(look.c.onSoft).frame(width: 120, alignment: .leading); Text(v).type(.titleSmall, hindi: prefs.hindi || hasDevanagari(v)).frame(maxWidth: .infinity, alignment: .leading) }.padding(.vertical, 9)
    }
}

// MARK: - Pages

/// Apple's own page turner; it and the zooming scroll view know how to share a finger.
private struct Pager: UIViewControllerRepresentable {
    let items: [Item]
    @Binding var current: String
    let playback: Playback?
    let onTap: () -> Void, onDrag: (Double) -> Void, onDrop: (Double) -> Void

    func makeCoordinator() -> Turner { Turner(self) }
    func makeUIViewController(context: Context) -> UIPageViewController {
        let p = UIPageViewController(transitionStyle: .scroll, navigationOrientation: .horizontal, options: [.interPageSpacing: 12])
        p.dataSource = context.coordinator; p.delegate = context.coordinator; p.view.backgroundColor = .clear
        if let first = context.coordinator.page(current) { p.setViewControllers([first], direction: .forward, animated: false) }
        return p
    }
    func updateUIViewController(_ p: UIPageViewController, context: Context) {
        let c = context.coordinator
        if c.parent.items != items { c.index = Dictionary(items.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { a, _ in a }) }
        c.parent = self
        guard let shown = p.viewControllers?.first as? PageController else { return }
        if shown.item.id != current, let new = c.page(current) {
            let forward = (c.index[current] ?? 0) > (c.index[shown.item.id] ?? 0)
            // Without animation when the photo on screen was just deleted
            p.setViewControllers([new], direction: forward ? .forward : .reverse, animated: c.index[shown.item.id] != nil)
            new.attach(playback)
        } else { shown.attach(playback) }
    }

    final class Turner: NSObject, UIPageViewControllerDataSource, UIPageViewControllerDelegate {
        var parent: Pager
        var index: [String: Int]
        init(_ p: Pager) { parent = p; index = Dictionary(p.items.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { a, _ in a }) }
        func page(_ id: String) -> PageController? { index[id].flatMap { parent.items[safe: $0] }.map(make) }
        private func make(_ i: Item) -> PageController {
            let p = PageController(i)
            p.onTap = { [weak self] in self?.parent.onTap() }; p.onDrag = { [weak self] in self?.parent.onDrag($0) }; p.onDrop = { [weak self] in self?.parent.onDrop($0) }
            return p
        }
        private func beside(_ v: UIViewController, _ by: Int) -> UIViewController? { (v as? PageController).flatMap { index[$0.item.id] }.flatMap { parent.items[safe: $0 + by] }.map(make) }
        func pageViewController(_ p: UIPageViewController, viewControllerBefore v: UIViewController) -> UIViewController? { beside(v, -1) }
        func pageViewController(_ p: UIPageViewController, viewControllerAfter v: UIViewController) -> UIViewController? { beside(v, 1) }
        func pageViewController(_ p: UIPageViewController, didFinishAnimating finished: Bool, previousViewControllers: [UIViewController], transitionCompleted done: Bool) {
            if done, let v = p.viewControllers?.first as? PageController { parent.current = v.item.id }
        }
    }
}

private final class PlayerView: UIView {
    override static var layerClass: AnyClass { AVPlayerLayer.self }
    var screen: AVPlayerLayer { layer as! AVPlayerLayer }
}

/// One photo or video that can be pinched. A video's picture is laid over its still.
private final class PageController: UIViewController, UIScrollViewDelegate, UIGestureRecognizerDelegate {
    let item: Item
    var onTap: () -> Void = {}, onDrag: (Double) -> Void = { _ in }, onDrop: (Double) -> Void = { _ in }
    private let scroll = UIScrollView(), box = UIView(), picture = UIImageView(), film = PlayerView()
    private let state = LoadState()
    private var playback: Playback?
    private var jobs: [Task<Void, Never>] = []
    private var aspect: CGFloat

    init(_ i: Item) { item = i; aspect = i.aspect; super.init(nibName: nil, bundle: nil) }
    required init?(coder: NSCoder) { nil }
    deinit { jobs.forEach { $0.cancel() } }

    override func viewDidLoad() {
        super.viewDidLoad()
        scroll.delegate = self; scroll.maximumZoomScale = 6; scroll.showsVerticalScrollIndicator = false; scroll.showsHorizontalScrollIndicator = false
        scroll.contentInsetAdjustmentBehavior = .never; scroll.decelerationRate = .fast; scroll.bouncesZoom = true
        picture.contentMode = .scaleAspectFit; picture.isAccessibilityElement = true; picture.accessibilityLabel = (item.isVideo ? tr("Video", "वीडियो") : tr("Photo", "फ़ोटो")) + ", " + format(item.date, "d MMMM yyyy")
        film.screen.videoGravity = .resizeAspect; film.isHidden = true
        view.addSubview(scroll); scroll.addSubview(box); box.addSubview(picture); box.addSubview(film)
        if item.isFamily, !item.isVideo {
            let ring = UIHostingController(rootView: LoadingFrame(state: state, aspect: aspect))
            ring.view.backgroundColor = .clear; ring.view.isUserInteractionEnabled = false; ring.safeAreaRegions = []
            addChild(ring); view.addSubview(ring.view); ring.didMove(toParent: self)
            ring.view.frame = view.bounds; ring.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        }

        let one = UITapGestureRecognizer(target: self, action: #selector(tapped)), two = UITapGestureRecognizer(target: self, action: #selector(twice(_:)))
        two.numberOfTapsRequired = 2; one.require(toFail: two)
        let pull = UIPanGestureRecognizer(target: self, action: #selector(pulled(_:))); pull.delegate = self; pull.maximumNumberOfTouches = 1
        [one, two, pull].forEach(view.addGestureRecognizer)
        if item.isVideo { let hold = UILongPressGestureRecognizer(target: self, action: #selector(held(_:))); hold.minimumPressDuration = 0.4; view.addGestureRecognizer(hold) }

        jobs.append(Task { [weak self, item] in for await i in Images.shared.thumb(item, points: 340) { guard let self else { return }; if !self.state.done { self.show(i) } } })
        if !item.isVideo {
            jobs.append(Task { [weak self, item, state] in
                do {
                    let i = try await Images.shared.full(item) { p in Task { @MainActor in state.part = max(state.part, p) } }
                    guard let self else { return }
                    state.done = true; self.show(i)
                } catch { if !Task.isCancelled { state.failed = true } }
            })
        }
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        if scroll.frame.size != view.bounds.size { scroll.zoomScale = 1; scroll.frame = view.bounds; fit() }
    }
    private func show(_ i: UIImage) {
        picture.image = i
        if i.size.height > 0, abs(i.size.width / i.size.height - aspect) > 0.02 { aspect = i.size.width / i.size.height; if scroll.zoomScale == 1 { fit() } }
    }
    private func fit() {
        let s = view.bounds.size, w = min(s.width, s.height * aspect)
        box.frame = CGRect(x: 0, y: 0, width: w, height: w / max(aspect, 0.01)); picture.frame = box.bounds; film.frame = box.bounds
        scroll.contentSize = box.frame.size; centre()
    }
    private func centre() {
        let s = scroll.bounds.size, c = box.frame.size
        scroll.contentInset = UIEdgeInsets(top: max(0, (s.height - c.height) / 2), left: max(0, (s.width - c.width) / 2), bottom: max(0, (s.height - c.height) / 2), right: max(0, (s.width - c.width) / 2))
    }
    func viewForZooming(in s: UIScrollView) -> UIView? { box }
    func scrollViewDidZoom(_ s: UIScrollView) { centre() }

    func attach(_ p: Playback?) {
        guard item.isVideo, p?.item.id == item.id, playback !== p, let p else { return }
        playback = p
        film.screen.player = p.player; film.isHidden = false // clear until the first frame, so the still shows through
    }
    override func viewDidDisappear(_ animated: Bool) { super.viewDidDisappear(animated); scroll.zoomScale = 1; if parent == nil { film.screen.player = nil } }

    @objc private func tapped() { onTap() }
    @objc private func twice(_ g: UITapGestureRecognizer) {
        let x = g.location(in: view).x / max(1, view.bounds.width)
        if let playback, x < 0.36 || x > 0.64 { playback.skip(x < 0.5 ? -10 : 10); return }
        if scroll.zoomScale > 1.05 { scroll.setZoomScale(1, animated: true); return }
        let at = g.location(in: box), s = CGSize(width: scroll.bounds.width / 2.6, height: scroll.bounds.height / 2.6)
        scroll.zoom(to: CGRect(x: at.x - s.width / 2, y: at.y - s.height / 2, width: s.width, height: s.height), animated: true)
    }
    @objc private func held(_ g: UILongPressGestureRecognizer) { if g.state == .began { playback?.fast = true } else if g.state != .changed { playback?.fast = false } }
    @objc private func pulled(_ g: UIPanGestureRecognizer) {
        let y = g.translation(in: view).y
        switch g.state {
        case .changed: view.transform = CGAffineTransform(translationX: 0, y: y).scaledBy(x: max(0.8, 1 - abs(y) / 2000), y: max(0.8, 1 - abs(y) / 2000)); onDrag(y)
        case .ended, .cancelled:
            onDrop(g.velocity(in: view).y)
            if abs(y) <= 110 { UIView.animate(withDuration: 0.3, delay: 0, usingSpringWithDamping: 0.8, initialSpringVelocity: 0) { self.view.transform = .identity } }
        default: break
        }
    }
    func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
        guard let p = g as? UIPanGestureRecognizer else { return true }
        let v = p.velocity(in: view)
        return scroll.zoomScale <= 1.01 && abs(v.y) > abs(v.x) * 1.2
    }
}

// MARK: - The frame that fills as a photo arrives

@MainActor @Observable private final class LoadState { var part = 0.02; var done = false; var failed = false }

/// Draws itself around the photo as the full one arrives, then fades away.
private struct LoadingFrame: View {
    let state: LoadState
    let aspect: CGFloat
    @State private var slow = false // photos already on the phone open without a flash
    var body: some View {
        GeometryReader { g in
            let w = min(g.size.width, g.size.height * aspect), h = w / max(aspect, 0.01)
            let part = state.done ? 1 : state.part
            ZStack {
                if slow, !state.failed {
                    Group {
                        Outline().stroke(.black.opacity(0.28), lineWidth: 8) // seen on white photos too
                        Outline().stroke(.white.opacity(0.35), lineWidth: 5)
                        Outline().trim(from: 0, to: part).stroke(AngularGradient(colors: [.blush, .sprig, Color(0x8FA0FF), .marigold, .blush], center: .center), style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
                            .animation(.easeOut(duration: state.done ? 0.22 : 0.35), value: part)
                    }
                    .padding(7.5).frame(width: w, height: h).opacity(state.done ? 0 : 1).animation(.easeOut(duration: 0.35).delay(state.done ? 0.26 : 0), value: state.done)
                    .accessibilityElement().accessibilityLabel(tr("Loading photo", "फ़ोटो खुल रही है")).accessibilityValue("\(Int(part * 100))%")
                }
                if state.failed {
                    Text(tr("Full photo didn't load, showing a preview", "पूरी फ़ोटो नहीं खुली, झलक दिख रही है")).type(.bodySmall).foregroundStyle(.white).padding(.horizontal, 16).padding(.vertical, 8).background(Color.ink.opacity(0.8), in: Capsule())
                        .frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, 210)
                }
            }
            .frame(width: g.size.width, height: g.size.height)
        }
        .ignoresSafeArea().task { try? await Task.sleep(for: .seconds(0.15)); slow = !state.done }
    }
}
/// A rounded frame that starts at the middle of its top edge and goes clockwise.
private struct Outline: Shape {
    func path(in b: CGRect) -> Path {
        let r = min(22, min(b.width, b.height) / 2)
        var p = Path()
        p.move(to: CGPoint(x: b.midX, y: b.minY))
        p.addArc(tangent1End: CGPoint(x: b.maxX, y: b.minY), tangent2End: CGPoint(x: b.maxX, y: b.midY), radius: r)
        p.addArc(tangent1End: CGPoint(x: b.maxX, y: b.maxY), tangent2End: CGPoint(x: b.midX, y: b.maxY), radius: r)
        p.addArc(tangent1End: CGPoint(x: b.minX, y: b.maxY), tangent2End: CGPoint(x: b.minX, y: b.midY), radius: r)
        p.addArc(tangent1End: CGPoint(x: b.minX, y: b.minY), tangent2End: CGPoint(x: b.midX, y: b.minY), radius: r)
        p.closeSubpath()
        return p
    }
}
