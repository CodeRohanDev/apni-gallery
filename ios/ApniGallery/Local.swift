import AVFoundation
import Photos
import UIKit
import UniformTypeIdentifiers

struct PhoneAlbum: Identifiable, Hashable { let id: String, name: String, ids: [String] }

/// Photos and videos on this phone, through Apple's photo library.
enum Local {
    static var status: PHAuthorizationStatus { PHPhotoLibrary.authorizationStatus(for: .readWrite) }
    static var allowed: Bool { status == .authorized || status == .limited }

    static func item(_ a: PHAsset) -> Item {
        // The real name and type cost a lookup each, so they are read only when needed: see `original`
        Item(id: a.localIdentifier, home: .phone, name: "", mime: a.mediaType == .video ? "video/quicktime" : "image/heic", width: a.pixelWidth, height: a.pixelHeight,
             duration: Int64(a.duration * 1000), taken: Int64((a.creationDate ?? a.modificationDate ?? Date()).timeIntervalSince1970 * 1000), favourite: a.isFavorite)
    }
    /// So a tile doesn't have to ask the library while scrolling. Filled again with every load.
    private static let known = NSCache<NSString, PHAsset>()
    static func asset(_ id: String) -> PHAsset? { known.object(forKey: id as NSString) ?? PHAsset.fetchAssets(withLocalIdentifiers: [id], options: nil).firstObject }
    static func assets(_ items: [Item]) -> [PHAsset] {
        var out: [PHAsset] = []
        PHAsset.fetchAssets(withLocalIdentifiers: items.filter { $0.home == .phone }.map(\.id), options: nil).enumerateObjects { a, _, _ in out.append(a) }
        return out
    }

    static func load() async -> [Item] {
        await Task.detached(priority: .userInitiated) {
            let o = PHFetchOptions()
            o.predicate = NSPredicate(format: "mediaType == %d || mediaType == %d", PHAssetMediaType.image.rawValue, PHAssetMediaType.video.rawValue)
            o.includeAssetSourceTypes = [.typeUserLibrary, .typeiTunesSynced]
            let found = PHAsset.fetchAssets(with: o)
            var out: [Item] = []; out.reserveCapacity(found.count)
            found.enumerateObjects { a, _, _ in out.append(item(a)); known.setObject(a, forKey: a.localIdentifier as NSString) }
            return out.sorted { $0.taken > $1.taken }
        }.value
    }
    static func albums() async -> [PhoneAlbum] {
        await Task.detached(priority: .utility) {
            var out: [PhoneAlbum] = []
            func add(_ kind: PHAssetCollectionType, _ sub: PHAssetCollectionSubtype) {
                PHAssetCollection.fetchAssetCollections(with: kind, subtype: sub, options: nil).enumerateObjects { c, _, _ in
                    let o = PHFetchOptions(); o.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
                    var ids: [String] = []
                    PHAsset.fetchAssets(in: c, options: o).enumerateObjects { a, _, _ in ids.append(a.localIdentifier) }
                    if !ids.isEmpty { out.append(PhoneAlbum(id: c.localIdentifier, name: c.localizedTitle ?? "Album", ids: ids)) }
                }
            }
            add(.album, .any)
            for s: PHAssetCollectionSubtype in [.smartAlbumScreenshots, .smartAlbumSelfPortraits, .smartAlbumPanoramas, .smartAlbumLivePhotos] { add(.smartAlbum, s) }
            return out
        }.value
    }

    // MARK: The file itself

    struct Original { let url: URL, name: String, mime: String }
    private static func resource(_ a: PHAsset) -> PHAssetResource? {
        let all = PHAssetResource.assetResources(for: a)
        // What the person sees: the edited version when there is one
        let order: [PHAssetResourceType] = a.mediaType == .video ? [.fullSizeVideo, .video] : [.fullSizePhoto, .photo]
        return order.lazy.compactMap { t in all.first { $0.type == t } }.first
    }
    static func name(_ a: PHAsset) -> String? { PHAssetResource.assetResources(for: a).first { $0.type == .photo || $0.type == .video }?.originalFilename }
    /// In bytes; 0 when the phone doesn't say.
    static func size(_ a: PHAsset) -> Int64 {
        // ponytail: Apple gives no public property for this; the key has worked since iOS 10, and without it the size just isn't shown
        guard let r = resource(a), r.responds(to: NSSelectorFromString("fileSize")) else { return 0 }
        return (r.value(forKey: "fileSize") as? NSNumber)?.int64Value ?? 0
    }

    /// The untouched file, copied out of the library into [dir]; fetched from iCloud first if it is only there.
    static func original(_ a: PHAsset, to dir: URL, progress: ((Double) -> Void)? = nil) async throws -> Original {
        guard let r = resource(a) else { throw Gone() }
        let type = UTType(r.uniformTypeIdentifier)
        let ext = type?.preferredFilenameExtension ?? (a.mediaType == .video ? "mov" : "heic")
        // An edited photo is called FullSizeRender; the name it was taken with says more
        let base = ((name(a) ?? r.originalFilename) as NSString).deletingPathExtension
        let to = dir.appendingPathComponent(UUID().uuidString + "." + ext)
        try await write(r, to, progress)
        return Original(url: to, name: "\(base).\(ext.uppercased())", mime: type?.preferredMIMEType ?? (a.mediaType == .video ? "video/quicktime" : "image/heic"))
    }
    private static func write(_ r: PHAssetResource, _ to: URL, _ progress: ((Double) -> Void)? = nil) async throws {
        let o = PHAssetResourceRequestOptions()
        o.isNetworkAccessAllowed = true; o.progressHandler = progress
        do { try await PHAssetResourceManager.default().writeData(for: r, toFile: to, options: o) }
        catch { try? FileManager.default.removeItem(at: to); throw error }
    }
    struct Gone: Error {}

    // MARK: Changing the library. iOS itself asks before anything is deleted.

    static func delete(_ items: [Item]) async -> Bool {
        let found = assets(items)
        return (try? await PHPhotoLibrary.shared().performChanges { PHAssetChangeRequest.deleteAssets(found as NSArray) }) != nil
    }
    static func favourite(_ items: [Item], _ on: Bool) async throws {
        let found = assets(items)
        try await PHPhotoLibrary.shared().performChanges { for a in found { PHAssetChangeRequest(for: a).isFavorite = on } }
    }
    /// Adds a file to the library, in the album Apni Gallery. [live] is the moving half of a Live Photo.
    static func add(_ file: URL, name: String, video: Bool, taken: Date, live: URL? = nil) async throws {
        let name = name.isEmpty ? file.lastPathComponent : name
        let o = PHAssetResourceCreationOptions(); o.originalFilename = name
        let album = PHAssetCollection.fetchAssetCollections(with: .album, subtype: .albumRegular, options: { let f = PHFetchOptions(); f.predicate = NSPredicate(format: "localizedTitle == %@", "Apni Gallery"); return f }()).firstObject
        try await PHPhotoLibrary.shared().performChanges {
            let r = PHAssetCreationRequest.forAsset()
            r.addResource(with: video ? .video : .photo, fileURL: file, options: o)
            if let live { r.addResource(with: .pairedVideo, fileURL: live, options: nil) }
            r.creationDate = taken
            guard status == .authorized, let new = r.placeholderForCreatedAsset else { return } // with only some photos allowed, albums can't be changed
            let into = album.flatMap { PHAssetCollectionChangeRequest(for: $0) } ?? PHAssetCollectionChangeRequest.creationRequestForAssetCollection(withTitle: "Apni Gallery")
            into.addAssets([new] as NSArray)
        }
    }
    /// Family photo -> this phone's library.
    static func save(_ i: Item) async throws {
        let f = try await Images.shared.file(i)
        let named = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).\(ext(i))")
        try FileManager.default.copyItem(at: f, to: named) // the library goes by the ending
        defer { try? FileManager.default.removeItem(at: named) }
        try await add(named, name: i.name, video: i.isVideo, taken: i.date)
    }
    static func ext(_ i: Item) -> String {
        let e = (i.name as NSString).pathExtension
        return UTType(mimeType: i.mime)?.preferredFilenameExtension ?? (e.isEmpty ? i.isVideo ? "mov" : "jpg" : e.lowercased())
    }

    /// Files other apps can read, with their proper names.
    static func shareable(_ items: [Item]) async throws -> [URL] {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("shared/\(UUID().uuidString)")
        try? FileManager.default.removeItem(at: dir.deletingLastPathComponent()) // what was shared last time
        var out: [URL] = []
        for (n, i) in items.enumerated() {
            let own = dir.appendingPathComponent("\(n)") // two photos may have the same name
            try FileManager.default.createDirectory(at: own, withIntermediateDirectories: true)
            if i.home == .phone {
                guard let a = asset(i.id) else { throw Gone() }
                let o = try await original(a, to: own)
                let to = own.appendingPathComponent(safe(o.name)); try FileManager.default.moveItem(at: o.url, to: to); out.append(to)
            } else {
                let from = i.isFamily ? try await Images.shared.file(i) : i.file!
                let to = own.appendingPathComponent(safe(i.name)); try FileManager.default.copyItem(at: from, to: to); out.append(to)
            }
        }
        return out
    }
    private static func safe(_ s: String) -> String { let t = s.replacingOccurrences(of: "/", with: "_"); return t.isEmpty ? "photo" : t }

    // MARK: Files from the picker

    static let incoming = folder("incoming")
    /// Width, height and length of a file; nil when it can't be opened.
    static func measure(_ u: URL, video: Bool) async -> (Int, Int, Int64)? {
        if video {
            let a = AVURLAsset(url: u)
            guard let t = try? await a.loadTracks(withMediaType: .video).first, let (s, m) = try? await t.load(.naturalSize, .preferredTransform), let d = try? await a.load(.duration) else { return nil }
            let r = CGRect(origin: .zero, size: s).applying(m)
            return (Int(abs(r.width)), Int(abs(r.height)), d.isNumeric ? Int64(d.seconds * 1000) : 0)
        }
        guard let s = CGImageSourceCreateWithURL(u as CFURL, nil), let p = CGImageSourceCopyPropertiesAtIndex(s, 0, nil) as? [CFString: Any],
              let w = p[kCGImagePropertyPixelWidth] as? Int, let h = p[kCGImagePropertyPixelHeight] as? Int else { return nil }
        let turned = (p[kCGImagePropertyOrientation] as? Int ?? 1) >= 5
        return (turned ? h : w, turned ? w : h, 0)
    }

    // MARK: Private folder

    /// Only this app can read it, and only while the phone is unlocked. Gone if the app is deleted.
    private static let vault: URL = {
        let u = folder("private")
        try? FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: u.path)
        return u
    }()
    // One folder for each photo: the file, details, and the moving half of a Live Photo
    private struct Card: Codable { var file: String, name: String, mime: String, width: Int, height: Int, duration: Int64, taken: Int64, live: String? }

    static func hidden() -> [Item] {
        let dirs = (try? FileManager.default.contentsOfDirectory(at: vault, includingPropertiesForKeys: nil)) ?? []
        return dirs.compactMap { d in
            guard let c = card(d) else { return nil }
            let f = d.appendingPathComponent(c.file)
            let size = (try? f.resourceValues(forKeys: [.fileSizeKey]).fileSize).flatMap { $0 } ?? 0
            return Item(id: "private:" + d.lastPathComponent, home: .file(f), name: c.name, mime: c.mime, size: Int64(size), width: c.width, height: c.height, duration: c.duration, taken: c.taken)
        }.sorted { $0.taken > $1.taken }
    }
    private static func card(_ d: URL) -> Card? { (try? Data(contentsOf: d.appendingPathComponent("card"))).flatMap { try? JSONDecoder().decode(Card.self, from: $0) } }

    /// Copies only. The caller deletes the originals after iOS confirms, or calls `forget`.
    static func hide(_ items: [Item]) async throws -> [URL] {
        var done: [URL] = []
        do {
            for i in items {
                guard let a = asset(i.id) else { throw Gone() }
                let d = vault.appendingPathComponent(UUID().uuidString)
                try FileManager.default.createDirectory(at: d, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.complete])
                done.append(d)
                let o = try await original(a, to: d)
                var live: String?
                let all = PHAssetResource.assetResources(for: a)
                if let r = all.first(where: { $0.type == .fullSizePairedVideo }) ?? all.first(where: { $0.type == .pairedVideo }) { live = "live.mov"; try await write(r, d.appendingPathComponent("live.mov")) }
                // Written last: a folder without it was never finished
                try JSONEncoder().encode(Card(file: o.url.lastPathComponent, name: o.name, mime: o.mime, width: i.width, height: i.height, duration: i.duration, taken: i.taken, live: live)).write(to: d.appendingPathComponent("card"), options: [.atomic, .completeFileProtection])
            }
        } catch { drop(done); throw error }
        return done
    }
    static func drop(_ dirs: [URL]) { for d in dirs { try? FileManager.default.removeItem(at: d) } }
    static func forget(_ items: [Item]) { drop(items.filter(\.isPrivate).compactMap { $0.file?.deletingLastPathComponent() }) }
    /// Back into the phone's library; the private copy goes only once the new one is in.
    static func unhide(_ items: [Item]) async throws {
        for i in items {
            guard let f = i.file else { continue }
            let d = f.deletingLastPathComponent()
            try await add(f, name: i.name, video: i.isVideo, taken: i.date, live: card(d)?.live.map { d.appendingPathComponent($0) })
            drop([d])
        }
    }
}
