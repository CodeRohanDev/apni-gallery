import AVFoundation
import Photos
import SwiftUI
import UIKit

/// Loads every picture the app shows: from the phone's library, the family's server, or a file.
final class Images: @unchecked Sendable {
    static let shared = Images()
    private let memory = NSCache<NSString, UIImage>()
    private let manager = PHCachingImageManager()
    private let dir: URL
    private init() {
        memory.totalCostLimit = 180_000_000
        dir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("photos", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    }

    private func keep(_ i: UIImage, _ key: String) { memory.setObject(i, forKey: key as NSString, cost: Int(i.size.width * i.scale * i.size.height * i.scale * 4)) }
    func ready(_ i: Item, _ points: CGFloat) -> UIImage? { memory.object(forKey: key(i, points) as NSString) }
    private func key(_ i: Item, _ points: CGFloat) -> String { i.id + (points > 260 ? "-l" : "-s") }

    /// A tile's picture; from the phone's library first a rough one, then a sharp one.
    func thumb(_ i: Item, points: CGFloat) -> AsyncStream<UIImage> {
        AsyncStream { out in
            let key = key(i, points)
            if let m = memory.object(forKey: key as NSString) { out.yield(m); out.finish(); return }
            if i.home == .phone {
                guard let a = Local.asset(i.id) else { out.finish(); return }
                let o = PHImageRequestOptions()
                o.deliveryMode = .opportunistic; o.resizeMode = .fast; o.isNetworkAccessAllowed = true
                let side = points * 3 // the sharpest iPhone screens
                let id = manager.requestImage(for: a, targetSize: CGSize(width: side, height: side), contentMode: .aspectFill, options: o) { [weak self] image, info in
                    let rough = info?[PHImageResultIsDegradedKey] as? Bool ?? false
                    if let image { if !rough { self?.keep(image, key) }; out.yield(image) }
                    if !rough { out.finish() }
                }
                out.onTermination = { [manager] end in if case .cancelled = end { manager.cancelImageRequest(id) } }
                return
            }
            let t = Task.detached(priority: .userInitiated) { [self] in
                var image: UIImage?
                if let f = i.file { image = i.isVideo ? await Self.frame(AVURLAsset(url: f), points * 3) : Self.shrink(f, points * 3) }
                else if let f = try? await fetch("/media/\(i.id)/thumb", "\(i.id).thumb") { image = Self.shrink(f, 1000) }
                if let image { keep(image, key); out.yield(image) }
                out.finish()
            }
            out.onTermination = { _ in t.cancel() }
        }
    }

    /// The whole photo, up to 4096 px. ponytail: one bitmap (~50 MB), sharp to about 3x; tile it if deeper zoom matters.
    func full(_ i: Item, progress: @escaping (Double) -> Void) async throws -> UIImage {
        if i.home == .phone {
            guard let a = Local.asset(i.id) else { throw Local.Gone() }
            let o = PHImageRequestOptions()
            o.deliveryMode = .highQualityFormat; o.isNetworkAccessAllowed = true; o.version = .current
            o.progressHandler = { p, _, _, _ in progress(p) }
            return try await withCheckedThrowingContinuation { c in
                manager.requestImage(for: a, targetSize: CGSize(width: 4096, height: 4096), contentMode: .aspectFit, options: o) { image, info in
                    if let image { c.resume(returning: image) } else { c.resume(throwing: info?[PHImageErrorKey] as? Error ?? Local.Gone()) }
                }
            }
        }
        let f = try await file(i, progress: progress)
        return try await Task.detached(priority: .userInitiated) { guard let s = Self.shrink(f, 4096) else { throw Local.Gone() }; return s }.value
    }
    /// The file of a family photo or video, fetched once.
    func file(_ i: Item, progress: ((Double) -> Void)? = nil) async throws -> URL {
        if let f = i.file { return f }
        return try await fetch("/media/\(i.id)/file", "\(i.id).full", progress: progress, size: i.size)
    }
    func face(_ m: Member) async -> UIImage? {
        let key = "\(m.id)-\(m.photo)"
        if let i = memory.object(forKey: key as NSString) { return i }
        guard let f = try? await fetch(m.path, "face-" + key.replacingOccurrences(of: ":", with: "-")), let i = Self.shrink(f, 600) else { return nil }
        keep(i, key)
        return i
    }

    // MARK: Fetching and keeping

    private func fetch(_ path: String, _ name: String, progress: ((Double) -> Void)? = nil, size: Int64 = 0) async throws -> URL {
        let to = dir.appendingPathComponent(name)
        if FileManager.default.fileExists(atPath: to.path) {
            try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: to.path) // what is looked at stays longest
            return to
        }
        let api = Api.shared, r = api.request("GET", path)
        let box = Running()
        let (part, response): (URL, URLResponse) = try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                let t = api.session.downloadTask(with: r) { url, response, error in
                    guard let url, let response else { c.resume(throwing: error ?? URLError(.unknown)); return }
                    // The file is gone as soon as this returns
                    let mine = to.appendingPathExtension(UUID().uuidString)
                    do { try FileManager.default.moveItem(at: url, to: mine); c.resume(returning: (mine, response)) } catch { c.resume(throwing: error) }
                }
                if let progress { box.watch = t.progress.observe(\.completedUnitCount) { p, _ in progress(size > 0 ? min(1, Double(t.countOfBytesReceived) / Double(size)) : p.fractionCompleted) } }
                box.start(t)
            }
        } onCancel: { box.stop() }
        do {
            try await api.check(response, (response as? HTTPURLResponse)?.statusCode == 200 ? nil : try? Data(contentsOf: part), path)
            if FileManager.default.fileExists(atPath: to.path) { try FileManager.default.removeItem(at: part) } else { try FileManager.default.moveItem(at: part, to: to) }
        } catch { try? FileManager.default.removeItem(at: part); throw error }
        return to
    }
    /// A download and the way to stop it, whichever comes first.
    private final class Running: @unchecked Sendable {
        private let lock = NSLock(); private var task: URLSessionTask?; private var stopped = false
        var watch: NSKeyValueObservation?
        func start(_ t: URLSessionTask) { lock.withLock { task = t }; t.resume(); if lock.withLock({ stopped }) { t.cancel() } }
        func stop() { lock.withLock { stopped = true; return task }?.cancel() }
    }

    /// Keeps the photos looked at last, up to 1 GB.
    func tidy() {
        Task.detached(priority: .background) { [dir] in
            let keys: Set<URLResourceKey> = [.fileSizeKey, .contentModificationDateKey]
            let all = ((try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: Array(keys))) ?? []).compactMap { u -> (URL, Int, Date)? in
                guard let v = try? u.resourceValues(forKeys: keys) else { return nil }
                return (u, v.fileSize ?? 0, v.contentModificationDate ?? .distantPast)
            }.sorted { $0.2 > $1.2 }
            var sum = 0
            for (u, size, _) in all { sum += size; if sum > 1_000_000_000 { try? FileManager.default.removeItem(at: u) } }
        }
    }
    /// Signed out: nothing of the family's stays behind.
    func forget() {
        memory.removeAllObjects()
        for u in (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? [] { try? FileManager.default.removeItem(at: u) }
    }

    // MARK: Decoding

    /// Upright, and never larger than [side], so a huge photo doesn't fill the memory.
    static func shrink(_ f: URL, _ side: CGFloat) -> UIImage? {
        guard let s = CGImageSourceCreateWithURL(f as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary),
              let i = CGImageSourceCreateThumbnailAtIndex(s, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceShouldCacheImmediately: true, kCGImageSourceThumbnailMaxPixelSize: side] as CFDictionary) else { return nil }
        return UIImage(cgImage: i)
    }
    static func frame(_ a: AVAsset, _ side: CGFloat) async -> UIImage? {
        let g = AVAssetImageGenerator(asset: a)
        g.appliesPreferredTrackTransform = true; g.maximumSize = CGSize(width: side, height: side)
        return (try? await g.image(at: .zero)).map { UIImage(cgImage: $0.image) }
    }
}

/// A picture that fills its place, or fits inside it.
struct Pic: View {
    let item: Item
    var points: CGFloat = 180
    var fit = false
    @State private var image: UIImage?
    @Environment(\.look) private var look
    var body: some View {
        Color.clear.overlay {
            if let image = image ?? Images.shared.ready(item, points) { Image(uiImage: image).resizable().aspectRatio(contentMode: fit ? .fit : .fill) }
        }
        .background(fit ? .clear : look.c.soft).clipped().contentShape(Rectangle())
        .task(id: item.id) {
            image = nil
            for await i in Images.shared.thumb(item, points: points) { image = i }
        }
    }
}
struct FacePic: View {
    let member: Member
    @State private var image: UIImage?
    var body: some View {
        Color.clear.overlay { if let image { Image(uiImage: image).resizable().scaledToFill() } }.clipped()
            .task(id: "\(member.id)\(member.photo)") { image = await Images.shared.face(member) }
    }
}
