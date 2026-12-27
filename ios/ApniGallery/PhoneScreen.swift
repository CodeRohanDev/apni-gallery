import SwiftUI

struct PhoneScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var tab = 0
    @State private var album: PhoneAlbum?
    @State private var selected: Set<String> = []

    private var shown: [Item] {
        let all = store.local ?? []
        if let album {
            let ids = Set(store.phoneAlbums.first { $0.id == album.id }?.ids ?? [])
            return all.filter { ids.contains($0.id) }
        }
        return switch tab { case 1: []; case 2: all.filter(\.isVideo); case 3: all.filter(\.favourite); default: all }
    }
    var body: some View {
        if !(store.access == .authorized || store.access == .limited) { asking } else { gallery }
    }
    private var asking: some View {
        let refused = store.access == .denied || store.access == .restricted
        return Empty(title: tr("See your photos here", "अपनी फ़ोटो यहाँ देखें"), text: tr("Allow access to photos and videos. They stay on this phone; your family sees only what you send.", "फ़ोटो और वीडियो की इजाज़त दें। ये इसी फ़ोन में रहेंगी; परिवार सिर्फ़ वही देखेगा जो आप भेजेंगे।"),
                     action: refused ? tr("Open settings", "सेटिंग खोलें") : tr("Allow photos", "इजाज़त दें")) {
            // Refused once: iOS won't show its question again, so go to settings
            if refused { UIApplication.shared.open(URL(string: UIApplication.openSettingsURLString)!) } else { Task { await store.allow() } }
        }
        .frame(maxHeight: .infinity).padding(.bottom, 90)
    }

    @ViewBuilder private var gallery: some View {
        let shown = shown, chosen = selected.isEmpty ? [] : shown.filter { selected.contains($0.id) }
        ZStack {
            if store.local == nil { ScrollView { header; ProgressView().controlSize(.large).tint(look.accent).padding(.top, 160).frame(maxWidth: .infinity) } }
            else if tab == 1, album == nil, !store.phoneAlbums.isEmpty {
                Covers { header } covers: {
                    ForEach(Array(store.phoneAlbums.enumerated()), id: \.element.id) { n, a in
                        Cover(name: a.name, items: a.ids.prefix(3).compactMap { Local.asset($0) }.map(Local.item), count: a.ids.count, start: n) { withAnimation { album = a } }
                    }
                }
            } else if shown.isEmpty {
                ScrollView {
                    header
                    if tab == 1 { Empty(title: tr("No albums yet", "अभी कोई एल्बम नहीं"), text: tr("Albums you make in Apple's Photos app show up here.", "Apple की Photos ऐप में बनाए एल्बम यहाँ दिखेंगे।"), start: 2) }
                    else if tab == 3 { Empty(title: tr("No favorites yet", "अभी कुछ पसंदीदा नहीं"), text: tr("Open a photo and tap Favorite.", "फ़ोटो खोलें और पसंद दबाएँ।"), start: 1) }
                    else { Empty(title: tr("Nothing here yet", "यहाँ अभी कुछ नहीं"), text: tr("Take a photo and it will show up here.", "फ़ोटो खींचें, यहाँ अपने आप आ जाएगी।")) }
                }
            } else {
                MediaGrid(items: shown, selected: $selected, sent: Uploads.shared.sent, open: { i, at in store.open(shown, i, at, .phone) }) { header }.id("\(tab)\(album?.id ?? "")")
            }
            Selection(count: chosen.count, clear: { selected = [] }) {
                Tile("square.and.arrow.up", tr("Share", "शेयर")) { store.share(chosen); selected = [] }
                Tile("heart", tr("Favorite", "पसंद")) { store.favourite(chosen, true); selected = [] }
                Tile("lock.fill", tr("Make private", "निजी बनाएँ")) { store.hide(chosen); selected = [] }
                Tile("trash", tr("Delete", "हटाएँ")) { store.delete(chosen); selected = [] }
                BigButton(tr("Family", "परिवार"), kind: .marigold, height: 50) { store.startSending(chosen); selected = [] }
            }
        }
        .onChange(of: chosen.isEmpty) { store.selecting = !chosen.isEmpty }
        .onChange(of: tab) { selected = [] }.onChange(of: album) { selected = [] }
        .onDisappear { store.selecting = false }
    }
    @ViewBuilder private var header: some View {
        if let album { Header(title: album.name, subtitle: counts(shown), onBack: { withAnimation { self.album = nil } }) }
        else {
            VStack(alignment: .leading, spacing: 0) {
                Header(title: tr("Phone", "फ़ोन"), subtitle: store.local.map(counts)) { Tile("gearshape.fill", tr("Settings", "सेटिंग")) { store.go(.settings) } }
                // No Trash here: Apple keeps deleted photos in its own app only
                Tabs(options: [("photo.on.rectangle", tr("All", "सब")), ("folder.fill", tr("Albums", "एल्बम")), ("film", tr("Videos", "वीडियो")), ("heart.fill", tr("Favorites", "पसंदीदा"))], chosen: $tab)
                if tab == 0 { Memories(items: store.local ?? []) { store.open($0, $1, $2, .phone) } }
            }
        }
    }
}
