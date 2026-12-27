import Photos
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

enum Page: Equatable { case none, settings, people, search, map, hidden, clean, auto, days, tree }

/// What the viewer is showing.
struct Showing: Equatable { var ids: [String]; var id: String; var from: UnitPoint; var source: Source
    enum Source { case phone, family, trash, hidden }
}

/// Everything the screens share.
@MainActor @Observable final class Store: NSObject, PHPhotoLibraryChangeObserver {
    static let shared = Store()
    private(set) var local: [Item]?
    private(set) var phoneAlbums: [PhoneAlbum] = []
    private(set) var family: [Item]?
    private(set) var familyTrash: [Item] = []
    private(set) var info: Family?
    private(set) var familyError: String?
    private(set) var vault: [Item] = []
    private(set) var access = Local.status

    var place = 0 // family, phone, more
    var page = Page.none
    var showing: Showing?
    /// Hides the dock while a selection toolbar is showing.
    var selecting = false
    /// Waiting for the "send to family" sheet, and an album already chosen for them.
    var sending: Batch?
    var choosing: Choosing?
    var sharing: Shared?
    /// A notification was tapped: a photo's id, or "" for the family tab.
    var news: String?
    private(set) var message: String?
    /// Goes up with every message, so the same words twice still show twice.
    private(set) var said = 0

    struct Batch: Identifiable { let id = UUID(); let items: [Item]; var album: String? = nil }
    /// A photo to pick one face from, for a member's picture.
    struct Choosing: Identifiable { let id = UUID(); let photo: URL; let member: Member }
    struct Shared: Identifiable { let id = UUID(); let urls: [Any] }

    @ObservationIgnored private var localJob: Task<Void, Never>?
    @ObservationIgnored private var familyJob: Task<Void, Never>?
    @ObservationIgnored private var watching = false

    // MARK: This phone

    nonisolated func photoLibraryDidChange(_ change: PHChange) { Task { @MainActor in self.loadLocal(wait: 0.6) } }
    func allow() async {
        access = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        loadLocal()
    }
    func loadLocal(wait: Double = 0) {
        access = Local.status
        guard Local.allowed else { return }
        if !watching { watching = true; PHPhotoLibrary.shared().register(self) }
        localJob?.cancel()
        localJob = Task {
            if wait > 0 { try? await Task.sleep(for: .seconds(wait)) } // the camera causes many changes in a burst
            if Task.isCancelled { return }
            let items = await Local.load()
            if Task.isCancelled { return }
            local = items
            phoneAlbums = await Local.albums()
            Uploads.shared.auto(phoneAlbums)
        }
    }
    func delete(_ items: [Item]) { Task { if await Local.delete(items) { loadLocal() } } }
    func favourite(_ items: [Item], _ on: Bool) { Task { do { try await Local.favourite(items, on); loadLocal() } catch { say(friendly(error)) } } }

    // MARK: The family

    @discardableResult func refreshFamily() -> Task<Void, Never> {
        familyJob?.cancel()
        guard Api.shared.signedIn else { family = nil; info = nil; familyTrash = []; familyError = nil; return Task {} }
        let job = Task {
            do {
                if family == nil, let (f, items) = await Task.detached(operation: { Api.shared.remembered() }).value { info = f; family = items }
                info = try await Api.shared.family()
                let had = family?.count ?? 0
                // While refreshing keep the longer old list on screen until the new one is complete
                try await Api.shared.media(trash: false) { items, last in if !Task.isCancelled, last || items.count >= had { family = items } }
                try await Api.shared.media(trash: true) { items, _ in if !Task.isCancelled { familyTrash = items } }
                familyError = nil
            } catch {
                if Task.isCancelled || error is CancellationError || (error as? URLError)?.code == .cancelled { return }
                if !Api.shared.signedIn { family = nil; info = nil; familyTrash = [] }
                familyError = friendly(error)
            }
        }
        familyJob = job
        return job
    }

    /// Shows the heart at once, then tells the server.
    func like(_ i: Item) {
        let on = !i.liked
        func put(_ v: Bool) { change(i.id) { if $0.liked != v { $0.liked = v; $0.likes = max(0, $0.likes + (v ? 1 : -1)) } } }
        put(on)
        Task { do { try await Api.shared.call("POST", "/media/\(i.id)/like", ["on": on]) } catch { put(!on); say(friendly(error)) } }
    }
    func commented(_ id: String, _ n: Int) { change(id) { $0.comments = n } }
    private func change(_ id: String, _ f: (inout Item) -> Void) { if let k = family?.firstIndex(where: { $0.id == id }) { f(&family![k]) } }

    func go(_ p: Page) { withAnimation(.spring(response: 0.36, dampingFraction: 0.9)) { page = p } }
    func say(_ s: String) { message = s; said += 1 }
    func quiet() { message = nil }

    /// Runs a family action, reports [done] or what went wrong, then reloads.
    @discardableResult func act(_ done: String? = nil, _ block: @escaping () async throws -> Void) -> Task<Void, Never> {
        Task { do { try await block(); if let done { say(done) } } catch { say(friendly(error)) }; refreshFamily() }
    }
    func trashFamily(_ items: [Item]) { act(tr("Moved to trash. You can restore it for 30 days.", "ट्रैश में डाल दिया। 30 दिन तक वापस ला सकते हैं।")) { for i in items { try await Api.shared.call("DELETE", "/media/\(i.id)") } } }
    func restoreFamily(_ items: [Item]) { act(tr("Restored", "वापस आ गया")) { for i in items { try await Api.shared.call("POST", "/media/\(i.id)/restore") } } }
    func move(_ items: [Item], to album: String?) { act(tr("Album changed", "एल्बम बदल दिया")) { for i in items { try await Api.shared.call("PATCH", "/media/\(i.id)", ["album_id": album]) } } }
    func createAlbum(_ name: String) async -> String? {
        if let a = info?.albums.first(where: { $0.name.caseInsensitiveCompare(name) == .orderedSame }) { return a.id }
        struct Answer: Decodable { let id: String }
        do {
            let a = try JSONDecoder().decode(Answer.self, from: try await Api.shared.call("POST", "/albums", ["name": name]))
            info = try? await Api.shared.family()
            return a.id
        } catch { say(friendly(error)); return nil }
    }

    func save(_ items: [Item]) {
        say(tr("Saving \(items.count) to this phone", "\(items.count) फ़ोन में सेव हो रहे हैं"))
        Task {
            do { for i in items { try await Local.save(i) }; say(tr("Saved in the Apni Gallery album", "Apni Gallery एल्बम में सेव हो गया")) }
            catch { say(friendly(error)) }
        }
    }
    func share(_ items: [Item]) {
        say(tr("Getting it ready to share", "शेयर के लिए तैयार कर रहे हैं"))
        Task { do { let u = try await Local.shareable(items); quiet(); sharing = Shared(urls: u) } catch { say(friendly(error)) } }
    }
    func startSending(_ items: [Item], album: String? = nil) {
        if Api.shared.signedIn { sending = Batch(items: items, album: album) } else { discard(items); say(tr("Join your family first, in the Family tab", "पहले परिवार टैब में कोड डालकर जुड़ें")) }
    }
    /// Drops copies made for something the person then cancelled.
    func discard(_ items: [Item]) { for i in items where !i.isPrivate { if let f = i.file { try? FileManager.default.removeItem(at: f) } } }

    /// What was chosen in Apple's own picker, sent to the family next.
    func receive(_ picked: [PhotosPickerItem], album: String?) {
        guard !picked.isEmpty else { return }
        say(tr("Getting it ready", "तैयार कर रहे हैं"))
        Task {
            var items: [Item] = []
            for p in picked {
                if Local.allowed, let id = p.itemIdentifier, let a = Local.asset(id) { items.append(Local.item(a)); continue } // no copy needed
                guard let c = try? await p.loadTransferable(type: Copied.self), let (w, h, long) = await Local.measure(c.url, video: c.video) else { continue }
                items.append(Item(id: c.url.lastPathComponent, home: .file(c.url), name: c.name, mime: c.mime, width: w, height: h, duration: long, taken: Int64(Date().timeIntervalSince1970 * 1000)))
            }
            quiet()
            if items.isEmpty { say(tr("This photo or video could not be opened", "यह फ़ोटो या वीडियो नहीं खुला")) } else { startSending(items, album: album) }
        }
    }

    // MARK: Private

    func loadVault() { Task { vault = await Task.detached { Local.hidden() }.value } }
    /// Copies into the private folder, then has iOS delete the originals; on "no" the copies are dropped again.
    func hide(_ items: [Item]) {
        say(tr("Moving to the private folder", "निजी फ़ोल्डर में डाल रहे हैं"))
        Task {
            do {
                let copies = try await Local.hide(items)
                if await Local.delete(items) { say(tr("Moved. Now empty Recently Deleted in Apple's Photos app too.", "डाल दिया। अब Apple की Photos ऐप में Recently Deleted भी ख़ाली करें।")) } else { Local.drop(copies); quiet() }
            } catch { say(tr("Could not move it. Nothing was changed.", "नहीं हो पाया। कुछ बदला नहीं है।")) }
            loadVault(); loadLocal()
        }
    }
    func unhide(_ items: [Item]) {
        Task {
            do { try await Local.unhide(items); say(tr("Back in the Apni Gallery album", "Apni Gallery एल्बम में वापस आ गया")) }
            catch { say(tr("Could not move everything back. Is the phone full?", "सब वापस नहीं आया। क्या फ़ोन भरा है?")) }
            loadVault(); loadLocal()
        }
    }
    func forget(_ items: [Item]) { Local.forget(items); loadVault() }

    // MARK: The viewer

    func open(_ items: [Item], _ i: Item, _ from: UnitPoint = .center, _ source: Showing.Source) {
        withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) { showing = Showing(ids: items.map(\.id), id: i.id, from: from, source: source) }
    }
    func close() { withAnimation(.spring(response: 0.3, dampingFraction: 1)) { showing = nil } }
    /// The photos of [s] as they are now, so deletes and hearts made meanwhile show.
    func items(_ s: Showing) -> [Item] {
        let all: [Item] = switch s.source { case .phone: local ?? []; case .family: family ?? []; case .trash: familyTrash; case .hidden: vault }
        if s.ids.count == all.count, s.ids.first == all.first?.id, s.ids.last == all.last?.id { return all }
        let by = Dictionary(all.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        return s.ids.compactMap { by[$0] }
    }
}

/// A photo or video copied out of Apple's picker as it is, not converted.
struct Copied: Transferable {
    let url: URL, name: String, mime: String, video: Bool
    private static func take(_ f: URL, video: Bool) throws -> Copied {
        let to = Local.incoming.appendingPathComponent(UUID().uuidString + "." + f.pathExtension)
        try FileManager.default.copyItem(at: f, to: to)
        return Copied(url: to, name: f.lastPathComponent, mime: UTType(filenameExtension: f.pathExtension)?.preferredMIMEType ?? (video ? "video/quicktime" : "image/jpeg"), video: video)
    }
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .movie) { try take($0.file, video: true) }
        FileRepresentation(importedContentType: .image) { try take($0.file, video: false) }
    }
}
