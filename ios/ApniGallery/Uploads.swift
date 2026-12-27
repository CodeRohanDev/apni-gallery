import AVFoundation
import CryptoKit
import Network
import Photos
import UIKit

/// Queue of things to send to the family. Saved on disk, so it survives a restart.
@MainActor @Observable final class Uploads {
    static let shared = Uploads()
    struct Job: Codable, Equatable {
        var id = UUID().uuidString
        /// A photo in the phone's library, or a file in the incoming folder.
        var asset: String?, file: String?
        var name: String, mime: String, width: Int, height: Int, duration: Int64, taken: Int64
        var album: String?, wifi: Bool, viewers: [String]?
        var error: String?
        /// One photo can wait twice, for different people.
        var key: String { (asset ?? file ?? "") + "|" + (viewers ?? []).joined(separator: ",") }
    }

    private(set) var queue: [Job] = []
    private(set) var sending = false
    private(set) var fraction = 0.0
    /// Goes up with every finished one, so new uploads can be shown as they land.
    private(set) var done = 0
    /// Library ids of what the family already has from this phone.
    private(set) var sent: Set<String> = []
    var waiting: Int { queue.count { $0.error == nil } }
    var failed: [Job] { queue.filter { $0.error != nil } }

    @ObservationIgnored private let store = folder("uploads").appendingPathComponent("queue")
    @ObservationIgnored private let net = NWPathMonitor()
    @ObservationIgnored private var online = false
    @ObservationIgnored private var metered = false
    @ObservationIgnored private var run: Task<Void, Never>?
    @ObservationIgnored private var ticket = UIBackgroundTaskIdentifier.invalid

    private init() {
        queue = (try? JSONDecoder().decode([Job].self, from: Data(contentsOf: store))) ?? []
        sent = Set(UserDefaults.standard.stringArray(forKey: "sent") ?? [])
        net.pathUpdateHandler = { p in Task { @MainActor in
            let u = Uploads.shared
            u.online = p.status == .satisfied; u.metered = p.isExpensive || p.isConstrained
            u.start()
        } }
        net.start(queue: .global(qos: .utility))
    }
    private func save() { try? JSONEncoder().encode(queue).write(to: store, options: .atomic) }

    func add(_ items: [Item], album: String?, wifi: Bool, viewers: [String]? = nil) {
        let new = items.map { Job(asset: $0.home == .phone ? $0.id : nil, file: $0.file?.lastPathComponent, name: $0.name, mime: $0.mime, width: $0.width, height: $0.height, duration: $0.duration, taken: $0.taken, album: album, wifi: wifi, viewers: viewers?.sorted()) }
        let keys = Set(new.map(\.key))
        queue = queue.filter { !keys.contains($0.key) } + new
        save(); start()
    }
    func retry() { for i in queue.indices { queue[i].error = nil }; save(); start() }
    func dropFailed() { failed.forEach(tidy); queue.removeAll { $0.error != nil }; save() }
    private func tidy(_ j: Job) { if let f = j.file { try? FileManager.default.removeItem(at: Local.incoming.appendingPathComponent(f)) } }
    private func next() -> Job? { online ? queue.first { $0.error == nil && !(metered && $0.wifi) } : nil }

    /// ponytail: runs while the app is open, and about half a minute after leaving it; finished pieces are remembered by the server, so it goes on
    /// where it stopped. iOS 26's BGContinuedProcessingTask would let long videos finish in the background: add it once this runs on a real phone.
    func start() {
        guard run == nil, Api.shared.signedIn, next() != nil else { return }
        sending = true
        UIApplication.shared.isIdleTimerDisabled = true
        run = Task {
            ticket = UIApplication.shared.beginBackgroundTask { MainActor.assumeIsolated { self.run?.cancel(); self.leave() } }
            var any = false, again = false
            while !Task.isCancelled, let j = next() {
                fraction = 0
                do {
                    try await send(j)
                    if let a = j.asset { sent.insert(a); UserDefaults.standard.set(Array(sent), forKey: "sent") }
                    tidy(j); queue.removeAll { $0.id == j.id }; done += 1; any = true
                } catch let e as ApiError where (e.code >= 500 && e.code != 507) || e.code == 429 || e.code == 408 { again = true; break }
                catch let e as ApiError { if e.code == 401 { break }; fail(j, friendly(e)) }
                catch is CancellationError { break }
                catch let e as URLError { again = e.code != .cancelled; break }
                catch is Local.Gone { fail(j, tr("This file is no longer on the phone.", "यह फ़ाइल अब फ़ोन में नहीं है।")) }
                catch { fail(j, tr("It could not be read. If it is only in iCloud, check the internet.", "यह पढ़ी नहीं गई। अगर यह सिर्फ़ iCloud में है, तो इंटरनेट देखें।")) }
                save()
            }
            save()
            if any { _ = try? await Api.shared.call("POST", "/ring") } // one ring for the batch, not one per photo
            sending = false; run = nil
            UIApplication.shared.isIdleTimerDisabled = false
            leave()
            if again { try? await Task.sleep(for: .seconds(20)); start() }
        }
    }
    private func leave() { if ticket != .invalid { UIApplication.shared.endBackgroundTask(ticket); ticket = .invalid } }
    private func fail(_ j: Job, _ why: String) { if let i = queue.firstIndex(where: { $0.id == j.id }) { queue[i].error = why } }

    private func send(_ j: Job) async throws {
        let api = Api.shared
        let work = FileManager.default.temporaryDirectory.appendingPathComponent("send-\(j.id)", isDirectory: true)
        try? FileManager.default.removeItem(at: work)
        try FileManager.default.createDirectory(at: work, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: work) }

        // A copy, because the place is taken out of it: the family's must not tell where it was taken, yours keeps it
        var name = j.name, mime = j.mime
        let file: URL
        if let id = j.asset {
            guard let a = Local.asset(id) else { throw Local.Gone() }
            let o = try await Local.original(a, to: work)
            file = o.url; name = o.name; mime = o.mime
        } else {
            let from = Local.incoming.appendingPathComponent(j.file ?? "")
            guard FileManager.default.fileExists(atPath: from.path) else { throw Local.Gone() }
            file = work.appendingPathComponent(from.lastPathComponent)
            try FileManager.default.copyItem(at: from, to: file)
        }
        let video = mime.hasPrefix("video/")
        let (cleaned, size, sha, small) = try await Task.detached(priority: .utility) {
            let c = try clean(file, video: video)
            let (n, h) = try digest(file)
            return (c, n, h, await thumbnail(file, video: video))
        }.value
        // The library knows when a photo was taken; a file from the picker tells it itself
        let taken = j.asset == nil ? cleaned.taken.map { Int64($0.timeIntervalSince1970 * 1000) } ?? j.taken : j.taken
        let d = try await api.call("POST", "/media", ["sha256": sha, "name": String(name.suffix(255)), "mime": mime, "size": size, "width": j.width, "height": j.height, "duration": j.duration, "taken_at": taken, "album_id": j.album, "viewers": j.viewers])
        let up = try JSONDecoder().decode(UploadStart.self, from: d)
        if up.complete { return }
        if let small { try await api.call("PUT", "/media/\(up.id)/thumb", raw: small) }

        let h = try FileHandle(forReadingFrom: file)
        defer { try? h.close() }
        var part = 1, gone: Int64 = 0
        while gone < size {
            try Task.checkCancellation()
            guard let piece = try h.read(upToCount: up.part_size), !piece.isEmpty else { throw Local.Gone() }
            if !up.done.contains(part) { try await api.call("PUT", "/media/\(up.id)/part/\(part)", raw: piece) }
            gone += Int64(piece.count); part += 1
            fraction = Double(gone) / Double(size)
        }
        try await api.call("POST", "/media/\(up.id)/complete")
    }

    /// Queues what was put into a chosen album since it was switched on (or last looked).
    func auto(_ albums: [PhoneAlbum]) {
        guard !prefs.auto.isEmpty, Api.shared.signedIn else { return }
        var new: [String] = []
        for a in albums { if let seen = prefs.auto[a.id] {
            let had = Set(seen), fresh = a.ids.filter { !had.contains($0) }
            if fresh.isEmpty { continue }
            // Mark first: a photo is offered once, even if the person later removes it from the queue
            prefs.auto[a.id] = seen + fresh
            new += fresh
        } }
        let waiting = Set(queue.compactMap(\.asset))
        let items = Set(new).subtracting(sent).subtracting(waiting).compactMap { Local.asset($0) }.map(Local.item)
        if !items.isEmpty { add(items, album: nil, wifi: prefs.autoWifi) }
    }
}

private func digest(_ f: URL) throws -> (Int64, String) {
    let h = try FileHandle(forReadingFrom: f)
    defer { try? h.close() }
    var sha = SHA256(), n: Int64 = 0
    while try autoreleasepool(invoking: {
        guard let d = try h.read(upToCount: 1 << 20), !d.isEmpty else { return false }
        sha.update(data: d); n += Int64(d.count); return true
    }) {}
    return (n, sha.finalize().map { String(format: "%02x", $0) }.joined())
}
/// About 1000 px, so family tiles look sharp. The server takes up to 500 kB.
private func thumbnail(_ f: URL, video: Bool) async -> Data? {
    guard let i = video ? await Images.frame(AVURLAsset(url: f), 1000) : Images.shrink(f, 1000) else { return nil }
    return [0.82, 0.6, 0.35].lazy.compactMap { i.jpegData(compressionQuality: $0) }.first { $0.count <= 490_000 }
}
