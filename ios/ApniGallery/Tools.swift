import CryptoKit
import LocalAuthentication
import Photos
import SwiftUI

/// Face ID, Touch ID or the passcode. What went wrong, or nil when it was them.
@MainActor func unlock(_ why: String) async -> String? {
    let c = LAContext()
    do { try await c.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: why); return nil }
    catch let e as LAError where e.code == .passcodeNotSet { return tr("Set a passcode in your phone's settings first", "पहले फ़ोन की सेटिंग में पासकोड लगाएँ") }
    catch { return tr("Not unlocked", "नहीं खुला") }
}

struct LockScreen: View {
    let open: () -> Void
    @Environment(\.look) private var look
    @Environment(\.scenePhase) private var phase
    var body: some View {
        Empty(title: tr("Locked", "लॉक है"), text: tr("Use Face ID or your passcode to open.", "Face ID या पासकोड से खोलें।"), start: 3, action: tr("Unlock", "खोलें"), onAction: go)
            .frame(maxHeight: .infinity).background(look.c.back.ignoresSafeArea()).task(id: phase == .active) { if phase == .active { go() } }
    }
    private func go() { Task { if await unlock(tr("Open Apni Gallery", "Apni Gallery खोलें")) == nil { open() } } }
}

// MARK: - Search

struct SearchScreen: View {
    @Environment(Store.self) private var store
    @State private var query = ""
    @State private var family = 0
    @State private var index: [(Item, String)] = []
    @State private var found: [Item] = []
    @State private var none: Set<String> = []
    var body: some View {
        PageBox(back: { store.go(.none) }) {
            VStack(spacing: 0) {
                Header(title: tr("Search", "खोजें"), subtitle: query.isEmpty ? nil : counts(found), onBack: { store.go(.none) })
                VStack(spacing: 10) {
                    Field(label: tr("Try: December 2025", "जैसे: दिसंबर 2025"), text: $query, caps: .never)
                    Slide(options: [("iphone", tr("Phone", "फ़ोन")), ("person.2.fill", tr("Family", "परिवार"))], chosen: $family, height: 50)
                }
                .padding(.horizontal, 16)
                if !found.isEmpty { MediaGrid(items: found, selected: $none, selectable: false, open: { i, at in store.open(found, i, at, family == 1 ? .family : .phone) }) { EmptyView() } }
                else if !query.isEmpty { ScrollView { Empty(title: tr("Nothing found", "कुछ नहीं मिला"), text: tr("Try a month, an album, or a place. Places work after you open the Map once.", "महीना, एल्बम या जगह लिखें। जगह से खोजने के लिए एक बार नक़्शा खोलें।"), start: 5) } }
            }
        }
        .task(id: "\(family)\(store.local?.count ?? 0)\(store.family?.count ?? 0)") {
            let items = (family == 1 ? store.family : store.local) ?? [], info = store.info
            var extra: [String: String] = [:]
            if family == 0 { for a in store.phoneAlbums { for id in a.ids { extra[id, default: ""] += " " + a.name } }; for (id, s) in await Places.shared.known(items) { extra[id, default: ""] += " " + (s.name ?? "") } }
            index = await Task.detached { [extra] in
                let words = ["en_GB", "hi_IN"].map { l in let f = DateFormatter(); f.calendar = Calendar(identifier: .gregorian); f.locale = Locale(identifier: l); f.dateFormat = "d MMMM MMM yyyy EEEE"; return f }
                return items.map { i in
                    let more = i.isFamily ? (info?.member(i.ownerId)?.name ?? "") + " " + (info?.albums.first { $0.id == i.albumId }?.name ?? "") : extra[i.id] ?? ""
                    return (i, ([i.name, more, i.isVideo ? "video वीडियो" : "photo फ़ोटो", i.favourite ? "favorite पसंदीदा" : ""] + words.map { $0.string(from: i.date) }).joined(separator: " ").lowercased())
                }
            }.value
            await look()
        }
        .task(id: query) { try? await Task.sleep(for: .seconds(0.12)); if !Task.isCancelled { await look() } }
    }
    private func look() async {
        let q = query, all = index
        let f = await Task.detached { q.trimmingCharacters(in: .whitespaces).isEmpty ? [] : all.filter { matches($0.1, q) }.map(\.0) }.value
        if q == query { found = f }
    }
}

// MARK: - Cleaning up

/// Groups of byte-for-byte identical files, oldest first in each group.
private func duplicates(_ sizes: [(PHAsset, Int64)], _ progress: @escaping (Double) -> Void) async -> [[(String, Int64)]] {
    let maybe = Dictionary(grouping: sizes.filter { $0.1 > 0 }) { "\($0.1)-\($0.0.pixelWidth)x\($0.0.pixelHeight)" }.values.filter { $0.count > 1 } // equal files have equal sizes
    let total = max(1, maybe.reduce(0) { $0 + $1.count })
    var n = 0
    var out: [[(String, Int64)]] = []
    for group in maybe {
        var same: [String: [(PHAsset, Int64)]] = [:]
        for (a, size) in group {
            if Task.isCancelled { return [] }
            n += 1; progress(Double(n) / Double(total))
            guard let r = PHAssetResource.assetResources(for: a).first(where: { $0.type == .photo || $0.type == .video }) else { continue }
            let box = Hash(), o = PHAssetResourceRequestOptions() // not from iCloud: comparing must not download everything
            let ok = await withCheckedContinuation { c in PHAssetResourceManager.default().requestData(for: r, options: o, dataReceivedHandler: { box.sha.update(data: $0) }, completionHandler: { c.resume(returning: $0 == nil) }) }
            if ok { same[box.sha.finalize().description, default: []].append((a, size)) }
        }
        for g in same.values where g.count > 1 { out.append(g.sorted { ($0.0.creationDate ?? .distantPast) < ($1.0.creationDate ?? .distantPast) }.map { ($0.0.localIdentifier, $0.1) }) }
    }
    return out.sorted { $0[0].1 * Int64($0.count - 1) > $1[0].1 * Int64($1.count - 1) }
}
private final class Hash: @unchecked Sendable { var sha = SHA256() }

struct CleanScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var big = 0
    @State private var groups: [[Item]]?
    @State private var large: [Item] = []
    @State private var progress = 0.0
    @State private var chosen: Set<String> = []
    var body: some View {
        let picked = (big == 1 ? large : (groups ?? []).flatMap { $0 }).filter { chosen.contains($0.id) }
        PageBox(back: { store.go(.none) }) {
            VStack(spacing: 0) {
                Header(title: tr("Clean up", "सफ़ाई"), onBack: { store.go(.none) })
                Slide(options: [("doc.on.doc.fill", tr("Duplicates", "डुप्लीकेट")), ("internaldrive.fill", tr("Big files", "बड़ी फ़ाइलें"))], chosen: $big).padding(.horizontal, 16)
                ScrollView {
                    LazyVStack(spacing: 10) {
                        if !Local.allowed { Empty(title: tr("See your photos here", "अपनी फ़ोटो यहाँ देखें"), text: tr("Allow photos in the Phone tab first.", "पहले फ़ोन टैब में फ़ोटो की इजाज़त दें।"), start: 4) }
                        else if let groups {
                            if big == 1 {
                                if large.isEmpty { Empty(title: tr("No big files", "कोई बड़ी फ़ाइल नहीं"), text: tr("Nothing here is over 20 MB.", "यहाँ 20 MB से बड़ा कुछ नहीं है।"), start: 4) }
                                ForEach(large) { i in row(i, nil) { toggle(i) } }
                            } else {
                                if groups.isEmpty { Empty(title: tr("No duplicates", "कोई डुप्लीकेट नहीं"), text: tr("Every photo and video is different. Those only in iCloud were not compared.", "हर फ़ोटो और वीडियो अलग है। जो सिर्फ़ iCloud में हैं, उन्हें नहीं मिलाया।"), start: 4) }
                                ForEach(groups, id: \.[0].id) { g in
                                    VStack(spacing: 0) {
                                        ForEach(g) { i in
                                            // Never let the last copy be ticked away
                                            row(i, chosen.contains(i.id) ? nil : tr("Stays", "रहेगी")) { if chosen.contains(i.id) || g.count(where: { !chosen.contains($0.id) }) > 1 { toggle(i) } else { store.say(tr("One copy has to stay", "एक कॉपी रखनी ज़रूरी है")) } }
                                        }
                                    }
                                    .padding(8).background(look.c.card, in: RoundedRectangle(cornerRadius: 24))
                                }
                            }
                        } else {
                            VStack(spacing: 18) { ProgressView(value: progress).tint(look.c.primary).frame(width: 160); Text(tr("Comparing your files", "फ़ाइलें मिला रहे हैं")).type(.titleMedium) }.padding(60)
                        }
                    }
                    .padding(16)
                }
                if !picked.isEmpty {
                    VStack(spacing: 6) {
                        BigButton(tr("Delete \(picked.count) (\(bytes(picked.reduce(0) { $0 + $1.size })))", "\(picked.count) हटाएँ (\(bytes(picked.reduce(0) { $0 + $1.size })))"), icon: "trash", kind: .danger) { store.delete(picked) }
                        Text(tr("The space is freed when Recently Deleted empties, after 30 days.", "जगह Recently Deleted ख़ाली होने पर मिलेगी, 30 दिन बाद।")).type(.bodySmall).foregroundStyle(look.c.onSoft)
                    }
                    .padding(.horizontal, 16).padding(.vertical, 8)
                }
            }
        }
        .onChange(of: big) { chosen = big == 1 ? [] : extras(groups ?? []) }
        .task(id: store.local?.count ?? -1) {
            guard let local = store.local else { return }
            let (g, l) = await Task.detached { () -> ([[Item]], [Item]) in
                let all = Local.assets(local).map { ($0, Local.size($0)) }
                func item(_ id: String, _ size: Int64) -> Item? { Local.asset(id).map { var i = Local.item($0); i.name = Local.name($0) ?? ""; i.size = size; return i } }
                let l = all.filter { $0.1 > 20_000_000 }.sorted { $0.1 > $1.1 }.prefix(200).compactMap { item($0.0.localIdentifier, $0.1) }
                let g = await duplicates(all) { p in Task { @MainActor in progress = p } }
                return (g.map { $0.compactMap { item($0.0, $0.1) } }.filter { $0.count > 1 }, l)
            }.value
            if Task.isCancelled { return }
            groups = g; large = l
            chosen = big == 1 ? chosen.intersection(l.map(\.id)) : extras(g)
        }
    }
    private func extras(_ g: [[Item]]) -> Set<String> { Set(g.flatMap { $0.dropFirst() }.map(\.id)) } // the oldest copy always stays
    private func toggle(_ i: Item) { if chosen.contains(i.id) { chosen.remove(i.id) } else { chosen.insert(i.id) } }
    private func row(_ i: Item, _ note: String?, _ tap: @escaping () -> Void) -> some View {
        let on = chosen.contains(i.id)
        return Button(action: tap) {
            HStack(spacing: 12) {
                Pic(item: i, points: 90).frame(width: 64, height: 64).clipShape(RoundedRectangle(cornerRadius: 16))
                VStack(alignment: .leading) { Text(i.name).type(.titleSmall).lineLimit(1).truncationMode(.middle); Text([bytes(i.size), format(i.date, "d MMM yyyy"), note].compactMap { $0 }.joined(separator: ", ")).type(.bodySmall).foregroundStyle(look.c.onSoft).lineLimit(1) }
                Spacer(minLength: 0)
                Image(systemName: on ? "checkmark.circle.fill" : "circle").font(.system(size: 22)).foregroundStyle(on ? look.c.bad : look.c.line)
            }
            .padding(6).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

// MARK: - Automatic sending

struct AutoScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var asking: PhoneAlbum?
    var body: some View {
        @Bindable var p = prefs
        PageBox(back: { store.go(.none) }) {
            ScrollView {
                Header(title: tr("Auto-send", "अपने आप भेजें"), onBack: { store.go(.none) })
                LazyVStack(alignment: .leading, spacing: 0) {
                    Text(Api.shared.signedIn ? tr("What you add to these albums goes to your family by itself, the next time this app is open. What is already in them stays on this phone.", "इन एल्बम में जो जोड़ेंगे वह अपने आप परिवार को जाएगा, जब यह ऐप अगली बार खुलेगी। जो पहले से है वह इसी फ़ोन में रहेगा।") : tr("Join your family first, in the Family tab.", "पहले परिवार टैब में कोड डालकर जुड़ें।")).type(.bodyLarge).foregroundStyle(look.c.onSoft)
                    if Api.shared.signedIn {
                        SwitchRow(title: tr("Only on Wi-Fi", "सिर्फ़ Wi-Fi पर"), text: tr("Saves mobile data", "मोबाइल डेटा बचता है"), on: $p.autoWifi).padding(.vertical, 8)
                        if store.phoneAlbums.isEmpty { Text(tr("Make an album in Apple's Photos app first, for example Family.", "पहले Apple की Photos ऐप में एक एल्बम बनाएँ, जैसे परिवार।")).type(.titleSmall).padding(.vertical, 12) }
                        ForEach(store.phoneAlbums) { a in
                            SwitchRow(title: a.name, text: tr("\(a.ids.count) now", "अभी \(a.ids.count)"), on: Binding(get: { prefs.auto[a.id] != nil }, set: { if $0 { asking = a } else { prefs.auto[a.id] = nil } }))
                        }
                    }
                }
                .padding(.horizontal, 18).padding(.bottom, 24)
            }
        }
        .sheet(item: $asking) { a in AskAuto(album: a) }
    }
}
private struct AskAuto: View {
    let album: PhoneAlbum
    @Environment(\.look) private var look
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        Sheet {
            Text(tr("Send everything new in \(album.name)?", "\(album.name) की हर नई चीज़ भेजें?")).type(.headlineSmall)
            Text(tr("Every new photo and video here will be seen by the whole family, without asking you each time.", "यहाँ की हर नई फ़ोटो और वीडियो पूरा परिवार देखेगा, हर बार आपसे पूछे बिना।")).type(.bodyLarge).foregroundStyle(look.c.onSoft).padding(.top, 8).padding(.bottom, 22)
            BigButton(tr("Turn on", "चालू करें"), kind: .marigold) { prefs.auto[album.id] = album.ids; dismiss() }
            BigButton(tr("Not now", "अभी नहीं"), kind: .quiet) { dismiss() }.padding(.top, 10)
        }
    }
}

// MARK: - Private

struct HiddenScreen: View {
    @Environment(Store.self) private var store
    @State private var selected: Set<String> = []
    @State private var deleting: Few?
    struct Few: Identifiable { let id = UUID(); let items: [Item] }
    var body: some View {
        let chosen = store.vault.filter { selected.contains($0.id) }
        PageBox(back: { store.go(.none) }) {
            ZStack {
                if store.vault.isEmpty { ScrollView { header; Empty(title: tr("Nothing private yet", "अभी कुछ निजी नहीं"), text: tr("In the Phone tab, select photos and tap the lock.", "फ़ोन टैब में फ़ोटो चुनें और ताला दबाएँ।"), start: 1) } }
                else { MediaGrid(items: store.vault, selected: $selected, open: { i, at in store.open(store.vault, i, at, .hidden) }) { header } }
                Selection(count: chosen.count, clear: { selected = [] }) {
                    BigButton(tr("Back to phone", "फ़ोन में वापस"), icon: "lock.open.fill", height: 50) { store.unhide(chosen); selected = [] }
                    Tile("trash", tr("Delete forever", "हमेशा के लिए मिटाएँ")) { deleting = Few(items: chosen); selected = [] }
                }
            }
        }
        .task { store.loadVault() }
        .sheet(item: $deleting) { d in ConfirmForever(count: d.items.count) { store.forget(d.items) } }
    }
    private var header: some View {
        VStack(alignment: .leading, spacing: 0) {
            Header(title: tr("Private", "निजी"), subtitle: counts(store.vault), onBack: { store.go(.none) })
            Text(tr("Kept only inside this app. If you delete the app or lose the phone, these are gone.", "ये सिर्फ़ इसी ऐप में हैं। ऐप हटाने या फ़ोन खोने पर ये भी चली जाएँगी।")).type(.titleSmall).foregroundStyle(.ink).padding(16).frame(maxWidth: .infinity, alignment: .leading).background(.blush, in: RoundedRectangle(cornerRadius: 22)).padding(.horizontal, 16)
        }
    }
}
struct ConfirmForever: View {
    let count: Int
    let yes: () -> Void
    var body: some View { Confirm(title: tr("Delete \(count) forever?", "\(count) हमेशा के लिए मिटाएँ?"), text: tr("There is no other copy and no trash. This can't be undone.", "इसकी कोई और कॉपी नहीं है और यह ट्रैश में नहीं जाएगी। वापस नहीं आ सकती।"), yes: tr("Delete forever", "हमेशा के लिए मिटाएँ"), onYes: yes) }
}
