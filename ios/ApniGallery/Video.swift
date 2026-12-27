import AVFoundation
import Photos
import SwiftUI

/// Turns the whole app, for a wide video. [only] = just if it was turned by us.
@MainActor func turn(_ to: UIInterfaceOrientationMask, only: Bool = false) {
    guard !only || turned, let s = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
    turned = !only && to != .portrait
    s.requestGeometryUpdate(.iOS(interfaceOrientations: to))
}
@MainActor private var turned = false

/// One playing video and everything its buttons show.
@MainActor @Observable final class Playback {
    let item: Item
    @ObservationIgnored let player = AVPlayer()
    private(set) var playing = false
    private(set) var waiting = true
    private(set) var ended = false
    private(set) var error = false
    private(set) var length: Double
    private(set) var position = 0.0
    /// Seconds, shown briefly after a double tap.
    private(set) var jump = 0
    /// While a finger is held down.
    var fast = false { didSet { if player.rate > 0 { player.rate = rate } } }
    var speed: Float = 1 { didSet { player.defaultRate = speed; if player.rate > 0 { player.rate = rate } } }
    // Kept while the app is open, so the next video starts the same way
    static var muted = false
    static var looping = false
    var muted = Playback.muted { didSet { player.isMuted = muted; Self.muted = muted } }
    var looping = Playback.looping { didSet { Self.looping = looping } }
    private var rate: Float { fast ? 2 : speed }

    @ObservationIgnored private var watches: [NSKeyValueObservation] = []
    @ObservationIgnored private var tick: Any?
    @ObservationIgnored private var end: NSObjectProtocol?
    @ObservationIgnored private var hide: Task<Void, Never>?

    init(_ i: Item) {
        item = i; length = Double(i.duration) / 1000
        // Sound even with the ring switch off, as in Apple's own Photos when a video is opened
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        player.isMuted = muted
        watches = [
            player.observe(\.timeControlStatus) { [weak self] _, _ in Task { @MainActor in self?.look() } },
        ]
        tick = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 5), queue: .main) { [weak self] t in MainActor.assumeIsolated { if t.isNumeric { self?.position = t.seconds } } }
        Task { await load() }
    }
    private func load() async {
        let i: AVPlayerItem?
        if item.home == .phone { i = await phone() }
        else if let f = item.file { i = AVPlayerItem(url: f) }
        else {
            // The login goes along with every request, so it streams without being downloaded first. The address has no ending, so the kind is told too.
            let r = Api.shared.request("GET", "/media/\(item.id)/file")
            i = AVPlayerItem(asset: AVURLAsset(url: r.url!, options: ["AVURLAssetHTTPHeaderFieldsKey": r.allHTTPHeaderFields ?? [:], AVURLAssetOverrideMIMETypeKey: item.mime]))
        }
        guard let i else { error = true; waiting = false; return }
        watches.append(i.observe(\.status) { [weak self] _, _ in Task { @MainActor in self?.look() } })
        end = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: i, queue: .main) { [weak self] _ in MainActor.assumeIsolated { self?.finished() } }
        player.replaceCurrentItem(with: i)
        play()
    }
    private func look() {
        let s = player.timeControlStatus
        playing = s != .paused; waiting = s == .waitingToPlayAtSpecifiedRate
        guard let i = player.currentItem else { return }
        if i.status == .failed { error = true; waiting = false } else if i.duration.isNumeric { length = i.duration.seconds }
    }
    private func phone() async -> AVPlayerItem? {
        guard let a = Local.asset(item.id) else { return nil }
        let o = PHVideoRequestOptions(); o.isNetworkAccessAllowed = true; o.deliveryMode = .automatic
        return await withCheckedContinuation { c in PHImageManager.default().requestPlayerItem(forVideo: a, options: o) { i, _ in c.resume(returning: i) } }
    }
    private func finished() { if looping { player.seek(to: .zero); player.rate = rate } else { ended = true } }
    func play() { if ended { ended = false; player.seek(to: .zero) }; try? AVAudioSession.sharedInstance().setActive(true); player.defaultRate = speed; player.rate = rate }
    func toggle() { if playing { player.pause() } else { play() } }
    func seek(_ s: Double, exact: Bool = true) {
        ended = false; position = s
        let slack = exact ? CMTime.zero : CMTime(seconds: 0.5, preferredTimescale: 600)
        player.seek(to: CMTime(seconds: s, preferredTimescale: 600), toleranceBefore: slack, toleranceAfter: slack)
    }
    func skip(_ s: Int) {
        seek(min(max(position + Double(s), 0), max(length, 0)))
        jump = jump * s > 0 ? jump + s : s
        hide?.cancel(); hide = Task { try? await Task.sleep(for: .seconds(0.65)); if !Task.isCancelled { jump = 0 } }
    }
    func stop() {
        player.pause(); player.replaceCurrentItem(with: nil)
        watches = []
        if let tick { player.removeTimeObserver(tick) }; tick = nil
        if let end { NotificationCenter.default.removeObserver(end) }; end = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) // their music goes on
    }
}

struct VideoControls: View {
    @Bindable var playback: Playback
    let shown: Bool
    let lift: CGFloat
    /// Called when the controls should step aside by themselves.
    let auto: () -> Void
    @State private var seeking: Double?
    @State private var speeds = false
    private var glass: Color { .ink.opacity(0.72) }

    var body: some View {
        ZStack {
            if playback.error { pill(tr("This video can't be played", "यह वीडियो नहीं चल पाया")) }
            else if playback.waiting { Circle().trim(from: 0, to: 0.7).stroke(Color.marigold, style: StrokeStyle(lineWidth: 4, lineCap: .round)).frame(width: 84, height: 84).modifier(Spin()) }
            if playback.fast { pill("2x").frame(maxHeight: .infinity, alignment: .top).padding(.top, 80) }
            if playback.jump != 0 { pill((playback.jump > 0 ? "+" : "") + "\(playback.jump) s").frame(maxWidth: .infinity, alignment: playback.jump > 0 ? .trailing : .leading).padding(.horizontal, 36) }
            if shown, !playback.error {
                HStack(spacing: 26) {
                    round("gobackward.10", tr("Back 10 seconds", "10 सेकंड पीछे"), 52) { playback.skip(-10) }
                    round(playback.playing ? "pause.fill" : playback.ended ? "arrow.counterclockwise" : "play.fill", playback.playing ? tr("Pause", "रोकें") : tr("Play", "चलाएँ"), 74, fill: .marigold, on: .ink) { playback.toggle() }
                    round("goforward.10", tr("Forward 10 seconds", "10 सेकंड आगे"), 52) { playback.skip(10) }
                }
                bar.frame(maxHeight: .infinity, alignment: .bottom).padding(.horizontal, 12).padding(.bottom, lift)
            }
        }
        .foregroundStyle(.white).animation(.easeOut(duration: 0.2), value: shown)
        .task(id: "\(shown)\(playback.playing)\(seeking != nil)\(speeds)") {
            guard shown, playback.playing, seeking == nil, !speeds else { return }
            try? await Task.sleep(for: .seconds(3.5))
            if !Task.isCancelled { auto() }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)) { _ in playback.player.pause() }
    }
    private var bar: some View {
        VStack(spacing: 2) {
            if speeds {
                HStack(spacing: 4) {
                    ForEach([0.5, 0.75, 1, 1.25, 1.5, 2] as [Float], id: \.self) { s in
                        Button { playback.speed = s; speeds = false } label: {
                            Text(name(s)).type(.labelMedium).foregroundStyle(s == playback.speed ? .ink : .white).frame(maxWidth: .infinity).frame(height: 40).background(s == playback.speed ? .marigold : .white.opacity(0.12), in: Capsule())
                        }
                    }
                }
                .padding(.top, 6)
            }
            let end = max(playback.length, 0.1)
            Slider(value: Binding(get: { min(seeking ?? playback.position, end) }, set: { seeking = $0; playback.seek($0, exact: false) }), in: 0...end) { on in if !on, let s = seeking { playback.seek(s); seeking = nil } }
                .tint(.marigold).accessibilityLabel(tr("Position", "कहाँ तक"))
            HStack(spacing: 0) {
                Text("\(clock(Int64((seeking ?? playback.position) * 1000))) / \(clock(Int64(playback.length * 1000)))").type(.titleSmall).monospacedDigit().lineLimit(1)
                Spacer()
                Button { withAnimation { speeds.toggle() } } label: { Text(name(playback.speed)).type(.titleSmall).foregroundStyle(playback.speed == 1 ? .white : .marigold).frame(minWidth: 48, minHeight: 44) }.accessibilityLabel(tr("Speed", "रफ़्तार"))
                mini(playback.muted ? "speaker.slash.fill" : "speaker.wave.2.fill", playback.muted ? tr("Sound on", "आवाज़ चालू करें") : tr("Mute", "आवाज़ बंद करें"), playback.muted) { playback.muted.toggle() }
                mini("repeat", tr("Repeat", "बार-बार चलाएँ"), playback.looping) { playback.looping.toggle() }
                mini("rotate.right", tr("Rotate screen", "स्क्रीन घुमाएँ"), false) {
                    let wide = (UIApplication.shared.connectedScenes.first as? UIWindowScene)?.interfaceOrientation.isLandscape == true
                    turn(wide ? .portrait : .landscape)
                }
            }
        }
        .buttonStyle(.plain).padding(.horizontal, 14).padding(.vertical, 6).frame(maxWidth: 640).background(glass, in: RoundedRectangle(cornerRadius: 28))
    }
    private func name(_ s: Float) -> String { (s == s.rounded() ? "\(Int(s))" : "\(s)") + "x" }
    private func pill(_ s: String) -> some View { Text(s).type(.titleMedium).padding(.horizontal, 20).padding(.vertical, 10).background(glass, in: Capsule()) }
    private func round(_ icon: String, _ label: String, _ size: CGFloat, fill: Color? = nil, on: Color = .white, _ run: @escaping () -> Void) -> some View {
        Button(action: run) { Image(systemName: icon).font(.system(size: size * 0.42, weight: .semibold)).foregroundStyle(on).contentTransition(.symbolEffect(.replace)).frame(width: size, height: size).background(fill ?? glass, in: Circle()) }.buttonStyle(.plain).accessibilityLabel(label)
    }
    private func mini(_ icon: String, _ label: String, _ on: Bool, _ run: @escaping () -> Void) -> some View {
        Button(action: run) { Image(systemName: icon).font(.system(size: 17, weight: .semibold)).foregroundStyle(on ? .marigold : .white).frame(width: 44, height: 44).contentShape(Rectangle()) }.accessibilityLabel(label).accessibilityAddTraits(on ? .isSelected : [])
    }
}
private struct Spin: ViewModifier {
    @State private var on = false
    func body(content: Content) -> some View { content.rotationEffect(.degrees(on ? 360 : 0)).animation(.linear(duration: 0.9).repeatForever(autoreverses: false), value: on).onAppear { on = true } }
}
