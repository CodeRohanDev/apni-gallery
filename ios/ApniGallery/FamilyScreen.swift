import PhotosUI
import SwiftUI

struct FamilyScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var tab = 0
    @State private var person: String?
    @State private var album: String?
    @State private var selected: Set<String> = []
    @State private var ask: Ask?
    @State private var adding = false
    @State private var picked: [PhotosPickerItem] = []
    private enum Ask: Identifiable {
        case move([Item]), delete([Item]), name(Album?), drop(Album)
        var id: String { switch self { case .move: "move"; case .delete: "delete"; case .name: "name"; case .drop: "drop" } }
    }

    private var trash: Bool { tab == 2 && album == nil }
    private var shown: [Item] {
        let all = store.family ?? []
        if let album { return all.filter { $0.albumId == album } }
        if tab == 1 { return [] }
        if trash { return store.familyTrash }
        if let person { return all.filter { $0.ownerId == person } }
        return all
    }
    var body: some View {
        let shown = shown, chosen = selected.isEmpty ? [] : shown.filter { selected.contains($0.id) }
        let mayDelete = store.info.map { f in f.isAdmin || chosen.allSatisfy { $0.ownerId == f.me } } ?? false
        ZStack {
            content(shown).refreshable { await store.refreshFamily().value }
            Selection(count: chosen.count, clear: clear) {
                if trash {
                    if mayDelete { BigButton(tr("Restore", "वापस लाएँ"), icon: "arrow.uturn.backward", height: 50) { store.restoreFamily(chosen); clear() } }
                    else { Text(tr("Only the sender or admin can restore", "सिर्फ़ भेजने वाला या एडमिन वापस ला सकता है")).type(.bodyMedium).padding(14) }
                } else {
                    BigButton(tr("Save", "सेव करें"), icon: "arrow.down.to.line", height: 50) { store.save(chosen); clear() }
                    Tile("square.and.arrow.up", tr("Share", "शेयर")) { store.share(chosen); clear() }
                    Tile("rectangle.stack", tr("Add to album", "एल्बम में डालें")) { ask = .move(chosen); clear() }
                    if mayDelete { Tile("trash", tr("Delete", "हटाएँ")) { ask = .delete(chosen); clear() } }
                }
            }
        }
        .onChange(of: chosen.isEmpty) { store.selecting = !chosen.isEmpty }
        .onChange(of: [tab, person?.hashValue ?? 0, album?.hashValue ?? 0]) { clear() }
        .onDisappear { store.selecting = false }
        .photosPicker(isPresented: $adding, selection: $picked, maxSelectionCount: 100, matching: .any(of: [.images, .videos]), preferredItemEncoding: .current, photoLibrary: .shared())
        .onChange(of: picked) { if !picked.isEmpty { store.receive(picked, album: album); picked = [] } }
        .sheet(item: $ask) { a in
            switch a {
            case .move(let i): AlbumSheet(items: i, sending: false) { id, _, _ in store.move(i, to: id) }
            case .delete(let i): ConfirmTrash(count: i.count) { store.trashFamily(i) }
            case .name(let a):
                NameSheet(title: a == nil ? tr("New album", "नया एल्बम") : tr("Rename album", "एल्बम का नाम बदलें"), start: a?.name ?? "", label: tr("Album name", "एल्बम का नाम")) { name in
                    if let a { store.act { try await Api.shared.call("PATCH", "/albums/\(a.id)", ["name": name]) } } else { Task { if let id = await store.createAlbum(name) { withAnimation { album = id } } } }
                }
            case .drop(let a):
                Confirm(title: tr("Delete the album \(a.name)?", "एल्बम \(a.name) हटाएँ?"), text: tr("Its photos stay in the family timeline.", "इसकी फ़ोटो परिवार की सूची में रहेंगी।"), yes: tr("Delete album", "एल्बम हटाएँ")) { album = nil; store.act { try await Api.shared.call("DELETE", "/albums/\(a.id)") } }
            }
        }
    }
    private func clear() { selected = [] }

    @ViewBuilder private func content(_ shown: [Item]) -> some View {
        if let info = store.info, store.family != nil {
            if tab == 1, album == nil, !info.albums.isEmpty {
                Covers { header } covers: {
                    ForEach(Array(info.albums.enumerated()), id: \.element.id) { n, a in
                        let mine = (store.family ?? []).filter { $0.albumId == a.id }
                        Cover(name: a.name, items: Array(mine.prefix(3)), count: mine.count, start: n * 3) { withAnimation { album = a.id } }
                    }
                }
            } else if shown.isEmpty { ScrollView { header; nothing(info).padding(.bottom, 120) } }
            else {
                MediaGrid(items: shown, selected: $selected, open: { i, at in store.open(shown, i, at, trash ? .trash : .family) }) { header }.id("\(tab)\(album ?? "")\(person ?? "")")
            }
        } else {
            ScrollView {
                header
                if let e = store.familyError { Empty(title: tr("Can't open family photos", "परिवार की फ़ोटो नहीं खुलीं"), text: e, start: 6, action: tr("Try again", "फिर कोशिश करें")) { store.refreshFamily() } }
                else { ProgressView().controlSize(.large).tint(look.accent).padding(.top, 160).frame(maxWidth: .infinity) }
            }
        }
    }
    @ViewBuilder private func nothing(_ info: Family) -> some View {
        if album != nil { Empty(title: tr("This album is empty", "यह एल्बम ख़ाली है"), text: tr("Add photos from your phone. Everyone in the family can add to it.", "अपने फ़ोन से फ़ोटो जोड़ें। परिवार का हर कोई इसमें जोड़ सकता है।"), start: 2, action: tr("Add photos", "फ़ोटो जोड़ें")) { adding = true } }
        else if trash { Empty(title: tr("Trash is empty", "ट्रैश ख़ाली है"), text: tr("Deleted photos stay here for 30 days, then they are gone.", "हटाई हुई फ़ोटो 30 दिन यहाँ रहती हैं, फिर मिट जाती हैं।"), start: 4) }
        else if tab == 1 { Empty(title: tr("No albums yet", "अभी कोई एल्बम नहीं"), text: tr("Make one for Diwali, a trip or a wedding. Everyone can add photos to it.", "दिवाली, सफ़र या शादी का एल्बम बनाएँ। सब लोग उसमें फ़ोटो डाल सकते हैं।"), start: 6) }
        else if person != nil { Empty(title: tr("Nothing sent yet", "अभी कुछ नहीं भेजा"), text: tr("What they send shows up here.", "वे जो भेजेंगे, यहाँ दिखेगा।"), start: 3) }
        else { Empty(title: tr("Send the first photo", "पहली फ़ोटो भेजें"), text: tr("In the Phone tab, press and hold a photo, then tap Family.", "फ़ोन टैब में किसी फ़ोटो को दबाकर रखें, फिर परिवार को दबाएँ।"), start: 3) }
    }

    @ViewBuilder private var header: some View {
        if let album {
            let a = store.info?.albums.first { $0.id == album }
            Header(title: a?.name ?? tr("Album", "एल्बम"), subtitle: counts(shown), onBack: { withAnimation { self.album = nil } }) {
                if let a, let info = store.info {
                    Tile("plus", tr("Add photos", "फ़ोटो जोड़ें"), fill: .marigold, on: .ink) { adding = true }
                    Tile("pencil", tr("Rename album", "एल्बम का नाम बदलें")) { ask = .name(a) }
                    if info.isAdmin || a.ownerId == info.me { Tile("trash", tr("Delete album", "एल्बम हटाएँ")) { ask = .drop(a) } }
                }
            }
        } else {
            VStack(alignment: .leading, spacing: 0) {
                Header(title: tr("Family", "परिवार"), subtitle: store.family.map(counts)) {
                    if store.info != nil { Tile("person.2.fill", tr("Family members", "परिवार के लोग"), fill: .marigold, on: .ink) { store.go(.people) } }
                    Tile("gearshape.fill", tr("Settings", "सेटिंग")) { store.go(.settings) }
                }
                Tabs(options: [("photo.on.rectangle", tr("All", "सब")), ("rectangle.stack", tr("Albums", "एल्बम")), ("trash", tr("Trash", "ट्रैश"))], chosen: $tab)
                if tab == 1, store.info != nil { BigButton(tr("New album", "नया एल्बम"), icon: "plus", kind: .marigold, height: 50, wide: false) { ask = .name(nil) }.padding(EdgeInsets(top: 14, leading: 16, bottom: 6, trailing: 16)) }
                if tab == 0 {
                    if person == nil { TodayCards(); Memories(items: store.family ?? []) { store.open($0, $1, $2, .family) } }
                    people
                }
            }
        }
    }
    /// Everyone in the family, and whoever left but whose photos stayed.
    @ViewBuilder private var people: some View {
        let ids = Set((store.family ?? []).compactMap(\.ownerId))
        let list = (store.info?.members ?? []).filter { $0.active || ids.contains($0.id) }
        if list.count > 1 {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) { ForEach(list) { m in Face(member: m, name: store.info?.name(m.id) ?? m.name, on: person == m.id) { withAnimation { person = person == m.id ? nil : m.id } } } }.padding(.horizontal, 12)
            }
            .padding(.top, 14)
            if let person, let info = store.info { Text(person == info.me ? tr("Sent by you", "आपने भेजी") : tr("Sent by \(info.name(person))", "\(info.name(person)) ने भेजी")).type(.bodyMedium).foregroundStyle(look.c.onSoft).padding(.horizontal, 18).padding(.top, 8) }
        }
    }
}

struct Face: View {
    let member: Member, name: String, on: Bool
    var ticks = false
    let tap: () -> Void
    @Environment(\.look) private var look
    var body: some View {
        Button(action: tap) {
            VStack(spacing: 2) {
                Avatar(member: member, size: 52).padding(5).overlay { Circle().stroke(look.c.on, lineWidth: on ? 3 : 0).padding(1.5) }
                    .overlay(alignment: .bottomTrailing) { if on, ticks { Image(systemName: "checkmark.circle.fill").font(.system(size: 20)).foregroundStyle(look.c.on).background(look.c.card, in: Circle()) } }
                Text(name).type(.labelMedium, hindi: prefs.hindi || hasDevanagari(name)).lineLimit(1)
            }
            .frame(width: 74).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct ConfirmTrash: View {
    let count: Int
    let yes: () -> Void
    var body: some View {
        Confirm(title: count == 1 ? tr("Delete for the whole family?", "पूरे परिवार के लिए हटाएँ?") : tr("Delete \(count) for the whole family?", "\(count) को पूरे परिवार के लिए हटाएँ?"),
                text: tr("You can restore it from Trash for 30 days. Copies on people's phones are not touched.", "30 दिन तक ट्रैश से वापस ला सकते हैं। फ़ोन में रखी कॉपी वैसी ही रहेगी।"), yes: tr("Delete", "हटाएँ"), onYes: yes)
    }
}

/// Choose an album; also the last step before sending.
struct AlbumSheet: View {
    let items: [Item], sending: Bool
    @State private var album: String?
    @State private var name = ""
    @State private var wifi = false
    @State private var busy = false
    @State private var some = 0
    @State private var viewers: Set<String> = []
    let onOk: (String?, _ wifi: Bool, _ viewers: [String]?) -> Void
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @Environment(\.dismiss) private var dismiss

    init(items: [Item], sending: Bool, album: String? = nil, onOk: @escaping (String?, Bool, [String]?) -> Void) {
        self.items = items; self.sending = sending; self.onOk = onOk
        let all = Set(items.map(\.albumId))
        _album = State(initialValue: sending ? album : all.count == 1 ? all.first! : nil)
    }
    private var others: [Member] { store.info.map { f in f.members.filter { $0.active && $0.id != f.me } } ?? [] }
    private var typed: String { name.trimmingCharacters(in: .whitespaces) }
    private var limited: Bool { sending && some == 1 && !others.isEmpty }

    var body: some View {
        Sheet {
            Text(sending ? tr("Send \(items.count) to family", "\(items.count) परिवार को भेजें") : tr("Add to album", "एल्बम में डालें")).type(.headlineSmall)
            if sending, !others.isEmpty {
                Slide(options: [("person.2.fill", tr("Everyone", "सब लोग")), ("lock.fill", tr("Only some", "कुछ लोग"))], chosen: $some, height: 50).padding(.top, 16)
                if some == 1 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 4) { ForEach(others) { m in Face(member: m, name: m.name, on: viewers.contains(m.id), ticks: true) { if viewers.contains(m.id) { viewers.remove(m.id) } else { viewers.insert(m.id) } } } }
                    }
                    .padding(.top, 12)
                }
            }
            if sending { Text(who).type(.bodyLarge).foregroundStyle(look.c.onSoft).padding(.top, 8) }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 10) {
                    choice(nil, 0)
                    ForEach(Array((store.info?.albums ?? []).enumerated()), id: \.element.id) { n, a in choice(a, n + 1) }
                }
            }
            .padding(.top, 18).padding(.bottom, 16)
            Field(label: tr("Or name a new album", "या नए एल्बम का नाम लिखें"), text: $name)
            if sending { SwitchRow(title: tr("Wait for Wi-Fi", "Wi-Fi आने पर ही भेजें"), on: $wifi) }
            BigButton(limited ? tr("Send to \(viewers.count) \(viewers.count == 1 ? "person" : "people")", "\(viewers.count) लोगों को भेजें") : sending ? tr("Send to family", "परिवार को भेजें") : tr("Save", "सेव करें"),
                      icon: limited ? "lock.fill" : sending ? "person.2.fill" : nil, kind: .marigold, enabled: !limited || !viewers.isEmpty, busy: busy) {
                busy = true
                Task {
                    let id = typed.isEmpty ? album : await store.createAlbum(typed)
                    if typed.isEmpty || id != nil { onOk(id, wifi, limited ? Array(viewers) : nil); dismiss() }
                    busy = false
                }
            }
            .padding(.top, 16)
        }
    }
    private var who: String {
        if !limited { return tr("Everyone in the family can see and save it.", "परिवार के सब लोग इसे देख और सेव कर सकेंगे।") }
        if viewers.isEmpty { return tr("Tap who should see it.", "जिन्हें दिखाना है उन्हें चुनें।") }
        return tr("Only you and the people you chose will see it.", "सिर्फ़ आप और चुने हुए लोग देखेंगे।") + (store.info?.isAdmin == false ? tr(" Not even the admin.", " एडमिन भी नहीं।") : "")
    }
    private func choice(_ a: Album?, _ n: Int) -> some View {
        let on = album == a?.id && typed.isEmpty
        return Button { album = a?.id; name = "" } label: {
            VStack(spacing: 6) {
                ZStack {
                    look.c.soft
                    if let a { if let i = store.family?.first(where: { $0.albumId == a.id }) { Pic(item: i, points: 100) } else { Quilt(columns: 1, rows: 1, start: n) } }
                    else { Image(systemName: "nosign").font(.system(size: 22)).foregroundStyle(look.c.onSoft) }
                }
                .clipShape(RoundedRectangle(cornerRadius: 18)).padding(on ? 6 : 0).frame(width: 92, height: 92).overlay { if on { RoundedRectangle(cornerRadius: 22).stroke(look.c.primary, lineWidth: 3).padding(1.5) } }
                Text(a?.name ?? tr("No album", "कोई एल्बम नहीं")).type(.labelMedium, hindi: prefs.hindi || hasDevanagari(a?.name ?? "")).lineLimit(1)
            }
            .frame(width: 92)
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct PeopleScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var code: Code?
    @State private var removing: Member?
    @State private var pictureOf: Member?
    @State private var picking = false
    @State private var picked: PhotosPickerItem?
    private struct Code: Identifiable { let id: String; let who: String? }

    var body: some View {
        PageBox(back: { store.go(.none) }) {
            if let info = store.info {
                let active = info.members.filter(\.active)
                ScrollView {
                    Header(title: tr("Family members", "परिवार के लोग"), subtitle: tr("\(active.count) \(active.count == 1 ? "person" : "people")", "\(active.count) लोग"), onBack: { store.go(.none) })
                    VStack(spacing: 10) {
                        storage(info)
                        ForEach(active) { m in row(m, info) }
                        if info.isAdmin { BigButton(tr("Add a member", "नया सदस्य जोड़ें"), icon: "person.badge.plus") { invite(nil) }.padding(.top, 8).padding(.bottom, 24) }
                    }
                    .padding(.horizontal, 18)
                }
            }
        }
        .photosPicker(isPresented: $picking, selection: $picked, matching: .images)
        .onChange(of: picked) {
            guard let p = picked, let m = pictureOf else { return }
            picked = nil
            Task { if let c = try? await p.loadTransferable(type: Copied.self) { store.choosing = Store.Choosing(photo: c.url, member: m) } else { store.say(tr("This photo could not be opened", "यह फ़ोटो नहीं खुली")) } }
        }
        .sheet(item: $code) { c in
            Sheet {
                Text(c.who == nil ? tr("Code for a new member", "नए सदस्य का कोड") : tr("Code for \(c.who!)'s new phone", "\(c.who!) के नए फ़ोन का कोड")).type(.titleMedium)
                Text(c.id).type(.headlineMedium, hindi: false).textSelection(.enabled).minimumScaleFactor(0.6).lineLimit(1).padding(24).frame(maxWidth: .infinity).background(look.c.soft, in: RoundedRectangle(cornerRadius: 26)).padding(.vertical, 18)
                Text(tr("Works once, within 7 days. Send it only to your family.", "एक ही बार चलेगा, 7 दिन के अंदर। सिर्फ़ परिवार को भेजें।")).type(.bodyLarge).foregroundStyle(look.c.onSoft)
                ShareLink(item: tr("Open the Apni Gallery app, go to Family and enter this code: \(c.id)", "Apni Gallery ऐप खोलें, परिवार टैब में यह कोड डालें: \(c.id)")) {
                    Label(tr("Send code", "कोड भेजें"), systemImage: "square.and.arrow.up").type(.labelLarge).foregroundStyle(look.onAccent).frame(maxWidth: .infinity).frame(height: 58).background(look.accent, in: Capsule())
                }
                .padding(.top, 20)
            }
        }
        .sheet(item: $removing) { m in
            Confirm(title: tr("Remove \(m.name)?", "\(m.name) को हटाएँ?"), text: tr("Family photos will stop opening on their phone. Photos they sent will stay.", "उनके फ़ोन में परिवार की फ़ोटो बंद हो जाएँगी। उनकी भेजी फ़ोटो रहेंगी।"), yes: tr("Remove", "हटाएँ")) {
                store.act(tr("\(m.name) was removed", "\(m.name) को हटा दिया")) { try await Api.shared.call("DELETE", "/members/\(m.id)") }
            }
        }
    }
    private func invite(_ m: Member?) {
        struct Answer: Decodable { let code: String }
        store.act { let a = try JSONDecoder().decode(Answer.self, from: try await Api.shared.call("POST", "/invites", m.map { ["member_id": $0.id] } ?? [:])); code = Code(id: a.code, who: m?.name) }
    }
    private func storage(_ f: Family) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(tr("Storage", "स्टोरेज")).type(.titleSmall)
            Text(tr("\(bytes(f.used)) of \(bytes(f.limit))", "\(bytes(f.limit)) में से \(bytes(f.used))")).type(.headlineMedium).minimumScaleFactor(0.7).lineLimit(1)
            GeometryReader { g in ZStack(alignment: .leading) { Capsule().fill(Color.ink.opacity(0.16)); Capsule().fill(Color.ink).frame(width: g.size.width * min(max(Double(f.used) / Double(max(f.limit, 1)), 0.03), 1)) } }.frame(height: 12).padding(.top, 14)
        }
        .foregroundStyle(.ink).padding(20).background(.marigold, in: RoundedRectangle(cornerRadius: 28))
    }
    private func row(_ m: Member, _ f: Family) -> some View {
        let mayChange = f.isAdmin || m.id == f.me
        return HStack(spacing: 12) {
            Button { pictureOf = m; picking = true } label: {
                Avatar(member: m, size: 60).overlay(alignment: .bottomTrailing) { if mayChange { Image(systemName: "camera.fill").font(.system(size: 11)).foregroundStyle(look.c.on).padding(5).background(look.c.back, in: Circle()) } }
            }
            .buttonStyle(.plain).disabled(!mayChange).accessibilityLabel(tr("Choose a picture of \(m.name)", "\(m.name) की फ़ोटो चुनें"))
            VStack(alignment: .leading, spacing: 0) {
                Text(m.id == f.me ? tr("\(m.name) (you)", "\(m.name) (आप)") : m.name).type(.titleMedium, hindi: prefs.hindi || hasDevanagari(m.name)).lineLimit(1)
                if m.admin { Text(tr("Admin", "एडमिन")).type(.bodySmall).foregroundStyle(look.c.onSoft) }
            }
            Spacer(minLength: 0)
            if f.isAdmin, m.id != f.me {
                Tile("iphone.gen3.badge.play", tr("Code for \(m.name)'s new phone", "\(m.name) के नए फ़ोन का कोड")) { invite(m) }
                Tile("person.badge.minus", tr("Remove \(m.name)", "\(m.name) को हटाएँ")) { removing = m }
            }
        }
        .padding(.vertical, 5)
    }
}

/// Floats above the dock while something is being sent, or needs attention.
struct UploadCard: View {
    private let u = Uploads.shared
    @Environment(\.look) private var look
    var body: some View {
        VStack {
            if u.waiting > 0 {
                HStack(spacing: 14) {
                    if u.sending { ZStack { Circle().stroke(Color.ink.opacity(0.14), lineWidth: 5); Circle().trim(from: 0, to: u.fraction).stroke(.cobalt, style: StrokeStyle(lineWidth: 5, lineCap: .round)).rotationEffect(.degrees(-90)).animation(.easeOut, value: u.fraction) }.frame(width: 30, height: 30) }
                    else { Image(systemName: "wifi.slash").font(.system(size: 20, weight: .semibold)) }
                    VStack(alignment: .leading, spacing: 0) {
                        Text(u.sending ? tr("Sending to family, \(u.waiting) left", "परिवार को भेज रहे हैं, \(u.waiting) बाक़ी") : tr("\(u.waiting) waiting for internet", "\(u.waiting) इंटरनेट के इंतज़ार में")).type(.titleSmall)
                        if u.sending { Text(tr("Keep the app open until it's done", "पूरा होने तक ऐप खुली रखें")).type(.bodySmall) }
                    }
                    Spacer(minLength: 0)
                }
                .foregroundStyle(.ink).padding(.horizontal, 16).padding(.vertical, 12).background(.sprig, in: RoundedRectangle(cornerRadius: 26))
            } else if let first = u.failed.first {
                HStack(spacing: 10) {
                    Text(tr("\(u.failed.count) not sent. ", "\(u.failed.count) नहीं गए। ") + (first.error ?? "")).type(.bodyMedium).frame(maxWidth: .infinity, alignment: .leading)
                    Tile("arrow.clockwise", tr("Try again", "फिर कोशिश करें"), fill: look.c.onBadSoft.opacity(0.12), on: look.c.onBadSoft) { u.retry() }
                    Tile("xmark", tr("Dismiss", "हटाएँ"), fill: look.c.onBadSoft.opacity(0.12), on: look.c.onBadSoft) { u.dropFailed() }
                }
                .foregroundStyle(look.c.onBadSoft).padding(12).background(look.c.badSoft, in: RoundedRectangle(cornerRadius: 26))
            }
        }
        .padding(.horizontal, 14).padding(.bottom, u.queue.isEmpty ? 0 : 10).animation(.spring(response: 0.35, dampingFraction: 0.8), value: u.waiting)
    }
}
