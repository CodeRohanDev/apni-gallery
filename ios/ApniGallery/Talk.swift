import AVFoundation
import SwiftUI

/// Hearts and comments on one family photo.
struct TalkSheet: View {
    let item: Item
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @Environment(\.dismiss) private var dismiss
    @State private var talk: Talk?
    @State private var words = ""
    @State private var busy = false
    @State private var voice = Recorder()

    var body: some View {
        Sheet {
            Text(tr("Comments", "टिप्पणियाँ")).type(.headlineSmall).padding(.bottom, 10)
            if let talk, let info = store.info {
                if !talk.likes.isEmpty { HStack(spacing: 8) { Image(systemName: "heart.fill").foregroundStyle(.vermilion); Text(talk.likes.map { info.name($0) }.joined(separator: ", ")).type(.titleSmall) }.padding(.bottom, 6) }
                if talk.comments.isEmpty { Text(tr("Write the first one.", "पहली टिप्पणी लिखें।")).type(.bodyLarge).foregroundStyle(look.c.onSoft).padding(.vertical, 14) }
                ForEach(talk.comments) { line($0, info) }
            } else { ProgressView().frame(maxWidth: .infinity).padding(20) }
            speak.padding(.top, 8)
            if voice.file == nil {
                HStack(spacing: 10) {
                    Field(label: tr("Write a comment", "टिप्पणी लिखें"), text: $words, most: 500)
                    Tile("paperplane.fill", tr("Send comment", "टिप्पणी भेजें"), fill: .marigold, on: .ink, size: 56) {
                        let t = words.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !t.isEmpty, !busy { run { try await Api.shared.call("POST", "/media/\(item.id)/comments", ["text": t]); words = "" } }
                    }
                }
                .padding(.top, 8)
            }
        }
        .task { run {} }.onDisappear { voice.drop(); Speaker.shared.stop() }
    }
    private func run(_ f: @escaping () async throws -> Void) {
        busy = true
        Task {
            do { try await f(); let t: Talk = try await Api.shared.get("/media/\(item.id)/talk"); talk = t; store.commented(item.id, t.comments.count) }
            catch { store.say(friendly(error)); if talk == nil { dismiss() } }
            busy = false
        }
    }
    private func line(_ l: Talk.Line, _ f: Family) -> some View {
        HStack(alignment: .top, spacing: 12) {
            if let m = f.member(l.member_id) { Avatar(member: m, size: 40) }
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 8) { Text(f.name(l.member_id)).type(.titleSmall); Text(format(Date(timeIntervalSince1970: Double(l.created_at) / 1000), "d MMM, h:mm a")).type(.bodySmall).foregroundStyle(look.c.onSoft) }
                if let ms = l.voice { VoiceBubble(id: l.id, ms: ms) } else { Text(l.text).type(.bodyLarge, hindi: prefs.hindi || hasDevanagari(l.text)) }
            }
            Spacer(minLength: 0)
            if l.member_id == f.me || f.isAdmin { Button { run { try await Api.shared.call("DELETE", "/comments/\(l.id)") } } label: { Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(look.c.onSoft).frame(width: 40, height: 40).contentShape(Rectangle()) }.disabled(busy).accessibilityLabel(tr("Delete comment", "टिप्पणी हटाएँ")) }
        }
        .padding(.vertical, 7)
    }

    /// A mic button; while recording, a bar with the time, cancel and send.
    @ViewBuilder private var speak: some View {
        if voice.file == nil {
            BigButton(tr("Speak a comment", "बोलकर टिप्पणी करें"), icon: "mic.fill", kind: .quiet, enabled: !busy, height: 50) { Task { if let e = await voice.start() { store.say(e) } } }
        } else {
            HStack(spacing: 12) {
                Tile("xmark", tr("Discard recording", "रिकॉर्डिंग हटाएँ"), fill: .ink.opacity(0.12), on: .ink) { voice.drop() }
                if voice.on { Image(systemName: "mic.fill").symbolEffect(.pulse) }
                TimelineView(.periodic(from: .now, by: 0.2)) { _ in Text(voice.on ? tr("Speak now, \(clock(voice.length))", "बोलिए, \(clock(voice.length))") : tr("Ready, \(clock(voice.length))", "तैयार, \(clock(voice.length))")).type(.titleMedium).monospacedDigit() }
                Spacer(minLength: 0)
                Tile("paperplane.fill", tr("Send recording", "रिकॉर्डिंग भेजें"), fill: .ink, on: .white, size: 56) {
                    voice.stop()
                    guard !busy, let f = voice.file else { return }
                    let ms = voice.length
                    if ms < 500 { voice.drop(); store.say(tr("Too short. Tap the mic and speak.", "बहुत छोटा है। माइक दबाकर बोलें।")); return }
                    run { try await Api.shared.call("POST", "/media/\(item.id)/voice?ms=\(ms)", raw: try Data(contentsOf: f)); voice.drop() } // kept until it has arrived
                }
            }
            .foregroundStyle(.ink).padding(8).background(.blush, in: Capsule())
        }
    }
}

@MainActor @Observable final class Recorder: NSObject, AVAudioRecorderDelegate {
    private(set) var file: URL?
    private(set) var on = false
    @ObservationIgnored private var recorder: AVAudioRecorder?
    @ObservationIgnored private var took: Int64 = 0
    /// Milliseconds; up to a minute.
    var length: Int64 { on ? Int64((recorder?.currentTime ?? 0) * 1000) : took }

    /// What went wrong, or nil.
    func start() async -> String? {
        guard await AVAudioApplication.requestRecordPermission() else { return tr("Allow the microphone in phone settings to speak a comment", "बोलने के लिए फ़ोन की सेटिंग में माइक की इजाज़त दें") }
        Speaker.shared.stop()
        let f = FileManager.default.temporaryDirectory.appendingPathComponent("say-\(UUID().uuidString).m4a")
        do {
            try AVAudioSession.sharedInstance().setCategory(.playAndRecord, options: .defaultToSpeaker); try AVAudioSession.sharedInstance().setActive(true)
            let r = try AVAudioRecorder(url: f, settings: [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 64_000])
            r.delegate = self
            guard r.record(forDuration: 60) else { throw Local.Gone() }
            recorder = r; file = f; took = 0; on = true
            return nil
        } catch { return tr("The microphone is busy. Close other apps and try again.", "माइक व्यस्त है। दूसरी ऐप बंद करके फिर कोशिश करें।") }
    }
    func stop() {
        guard on, let r = recorder else { return }
        took = min(Int64(r.currentTime * 1000), 60_000); on = false; r.stop(); recorder = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
    func drop() { stop(); if let file { try? FileManager.default.removeItem(at: file) }; file = nil; took = 0 }
    // The minute is over, or a call came in: keep what was said, ready to send
    nonisolated func audioRecorderDidFinishRecording(_ r: AVAudioRecorder, successfully ok: Bool) { Task { @MainActor in if self.on { self.took = 60_000; self.on = false; self.recorder = nil; if !ok { self.drop() } } } }
}

/// Plays one spoken comment at a time.
@MainActor @Observable final class Speaker: NSObject, AVAudioPlayerDelegate {
    static let shared = Speaker()
    private(set) var id: String?
    @ObservationIgnored private var player: AVAudioPlayer?
    var part: Double { player.map { $0.duration > 0 ? $0.currentTime / $0.duration : 0 } ?? 0 }
    func play(_ id: String, _ d: Data) throws {
        stop()
        try AVAudioSession.sharedInstance().setCategory(.playback); try AVAudioSession.sharedInstance().setActive(true)
        let p = try AVAudioPlayer(data: d); p.delegate = self; p.play(); player = p; self.id = id
    }
    func stop() { player?.stop(); player = nil; id = nil }
    nonisolated func audioPlayerDidFinishPlaying(_ p: AVAudioPlayer, successfully ok: Bool) { Task { @MainActor in self.stop() } }
}

private struct VoiceBubble: View {
    let id: String, ms: Int64
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var loading = false
    @State private var sound: Data?
    var body: some View {
        let on = Speaker.shared.id == id
        Button {
            if on { Speaker.shared.stop(); return }
            loading = true
            Task {
                do { let d = if let sound { sound } else { try await Api.shared.call("GET", "/comments/\(id)/voice") }; sound = d; try Speaker.shared.play(id, d) } catch { store.say(friendly(error)) }
                loading = false
            }
        } label: {
            HStack(spacing: 10) {
                ZStack { Circle().fill(.marigold); if loading { ProgressView().tint(.ink) } else { Image(systemName: on ? "stop.fill" : "play.fill").font(.system(size: 15)).foregroundStyle(.ink) } }.frame(width: 40, height: 40)
                TimelineView(.animation(minimumInterval: 0.08, paused: !on)) { _ in GeometryReader { g in ZStack(alignment: .leading) { Capsule().fill(look.c.edge); Capsule().fill(look.c.primary).frame(width: g.size.width * (on ? Speaker.shared.part : 0)) } }.frame(height: 6) }
                Text(clock(ms)).type(.titleSmall).padding(.trailing, 8)
            }
            .padding(8).background(look.c.soft, in: Capsule()).frame(maxWidth: 260)
        }
        .buttonStyle(.plain).disabled(loading).accessibilityLabel(on ? tr("Stop", "रोकें") : tr("Play voice comment", "आवाज़ सुनें"))
    }
}
