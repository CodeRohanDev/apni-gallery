import SwiftUI
import UserNotifications

@main struct GalleryApp: App {
    @UIApplicationDelegateAdaptor(Bell.self) private var bell
    var body: some Scene {
        WindowGroup { Themed(place: Store.shared.place) { Root() }.environment(Store.shared) }
            .backgroundTask(.appRefresh(News.task)) { await News.check(); News.plan() }
    }
}

/// A notification was tapped.
final class Bell: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ a: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        Task.detached(priority: .background) { Images.shared.tidy() }
        return true
    }
    nonisolated func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse) async {
        let id = r.notification.request.content.userInfo["photo"] as? String ?? ""
        await MainActor.run { Store.shared.news = id }
    }
    nonisolated func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification) async -> UNNotificationPresentationOptions { [.banner, .sound] }
}

struct Root: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @Environment(\.scenePhase) private var phase
    @State private var locked = prefs.lock
    @State private var leftAt: Date?
    @State private var visited: Set<Int> = [0]
    @State private var ask: Ask?
    @State private var batch: Store.Batch?
    private enum Ask: Identifiable {
        case talk(Item), move(Item), trash(Item), erase(Item)
        var id: String { switch self { case .talk(let i): "talk" + i.id; case .move(let i): "move" + i.id; case .trash(let i): "trash" + i.id; case .erase(let i): "erase" + i.id } }
    }

    var body: some View {
        ZStack {
            look.c.back.ignoresSafeArea()
            if prefs.lang == nil { Welcome() }
            else if locked { LockScreen { withAnimation { locked = false } } }
            else { inside }
            // Nothing private in the app switcher's picture
            if phase != .active, prefs.lock || store.page == .hidden { ZStack { look.c.back; Quilt(columns: 3, rows: 2).frame(width: 210) }.ignoresSafeArea() }
        }
        .onChange(of: phase, initial: true) {
            switch phase {
            case .active:
                // A short trip to the camera or share sheet doesn't lock
                if prefs.lock, let l = leftAt, Date().timeIntervalSince(l) > 30 { locked = true; store.showing = nil; if store.page == .hidden { store.page = .none } }
                leftAt = nil
                store.loadLocal(); store.refreshFamily(); Uploads.shared.start()
                Task { await News.check(quiet: true) }
            case .background: leftAt = Date(); News.plan()
            default: break
            }
        }
        .onChange(of: Uploads.shared.done) { store.refreshFamily() }
    }

    private var inside: some View {
        @Bindable var store = store
        return ZStack {
            // Each place keeps its scroll position and tab while another is shown
            ForEach([0, 1, 2], id: \.self) { n in
                let here = n == store.place
                if visited.contains(n) || here {
                    Group { switch n { case 0: if Api.shared.signedIn { FamilyScreen() } else { JoinScreen() }; case 1: PhoneScreen(); default: MoreScreen() } }
                        .opacity(here ? 1 : 0).offset(x: here ? 0 : n < store.place ? -90 : 90).allowsHitTesting(here).accessibilityHidden(!here || store.page != .none || store.showing != nil)
                }
            }
            .animation(.spring(response: 0.34, dampingFraction: 0.85), value: store.place)
            if !store.selecting { dock.transition(.move(edge: .bottom).combined(with: .opacity)) }
            if store.page != .none { page.transition(.move(edge: .trailing)).zIndex(1) }
            // Photos grow out of the spot that was tapped, and shrink back into it
            if let s = store.showing { show(s).transition(.scale(scale: 0.25, anchor: s.from).combined(with: .opacity)).zIndex(2).id(s.source) }
            if let c = store.choosing { ChooseFace(ask: c).transition(.opacity).zIndex(3) }
            snack.zIndex(4)
        }
        .animation(.spring(response: 0.32, dampingFraction: 0.75), value: store.selecting).animation(.easeOut(duration: 0.2), value: store.choosing?.id)
        .onChange(of: store.place) { visited.insert(store.place) }
        .onChange(of: store.page) { if store.page != .hidden, store.showing?.source == .hidden { store.showing = nil } }
        .onChange(of: "\(store.news ?? "-")\(store.family?.count ?? -1)", initial: true) { follow() }
        .sheet(item: $ask) { a in
            switch a {
            case .talk(let i): TalkSheet(item: i)
            case .move(let i): AlbumSheet(items: [i], sending: false) { id, _, _ in store.move([i], to: id) }
            case .trash(let i): ConfirmTrash(count: 1) { store.trashFamily([i]) }
            case .erase(let i): ConfirmForever(count: 1) { store.forget([i]) }
            }
        }
        .sheet(item: $store.sending, onDismiss: { if let batch { store.discard(batch.items) }; batch = nil }) { b in
            AlbumSheet(items: b.items, sending: true, album: b.album) { album, wifi, viewers in
                Uploads.shared.add(b.items, album: album, wifi: wifi, viewers: viewers); batch = nil
            }
            .onAppear { batch = b }
        }
        .sheet(item: $store.sharing) { s in ShareSheet(urls: s.urls).presentationDetents([.medium, .large]).ignoresSafeArea() }
    }
    /// Opens what a tapped notification was about, once the family's photos are here.
    private func follow() {
        guard let id = store.news else { return }
        store.place = 0; store.page = .none; store.showing = nil
        if id.isEmpty { store.news = nil; return }
        if let i = store.family?.first(where: { $0.id == id }) { store.news = nil; store.open([i], i, .center, .family) }
    }

    /// Which place am I in.
    private var dock: some View {
        @Bindable var store = store
        return VStack(spacing: 0) {
            Spacer(minLength: 0)
            VStack(spacing: 0) {
                if store.place == 1, store.access == .limited { BigButton(tr("Only some photos shown. Show all", "कुछ ही फ़ोटो दिख रही हैं। सब दिखाएँ"), kind: .quiet, height: 44, wide: false) { UIApplication.shared.open(URL(string: UIApplication.openSettingsURLString)!) }.padding(.bottom, 10) }
                UploadCard()
                Slide(options: [("person.2.fill", tr("Family", "परिवार")), ("iphone", tr("Phone", "फ़ोन")), ("square.grid.2x2.fill", tr("More", "और"))], chosen: $store.place, height: 64, track: look.dark ? look.c.raised : .ink, off: .white.opacity(0.8))
                    .shadow(color: .ink.opacity(0.3), radius: 12, y: 6).frame(maxWidth: 380).padding(.horizontal, 14)
            }
            .padding(.top, 26).padding(.bottom, 6).frame(maxWidth: .infinity)
            .background { LinearGradient(stops: [.init(color: look.c.back.opacity(0), location: 0), .init(color: look.c.back, location: 0.55)], startPoint: .top, endPoint: .bottom).ignoresSafeArea().allowsHitTesting(false) }
        }
        .ignoresSafeArea(.keyboard).accessibilityHidden(store.page != .none || store.showing != nil)
    }
    @ViewBuilder private var page: some View {
        switch store.page {
        case .none: EmptyView()
        case .settings: SettingsScreen()
        case .people: PeopleScreen()
        case .search: SearchScreen()
        case .map: MapScreen()
        case .hidden: HiddenScreen()
        case .clean: CleanScreen()
        case .auto: AutoScreen()
        case .days: DaysScreen()
        case .tree: TreeScreen()
        }
    }
    @ViewBuilder private var snack: some View {
        VStack {
            Spacer()
            if let m = store.message {
                Text(m).type(.titleSmall).foregroundStyle(look.c.onInverse).padding(.horizontal, 22).padding(.vertical, 14).background(look.c.inverse, in: RoundedRectangle(cornerRadius: 24)).padding(.horizontal, 20)
                    .onTapGesture { store.quiet() }.transition(.move(edge: .bottom).combined(with: .opacity))
                    .task(id: store.said) { AccessibilityNotification.Announcement(m).post(); try? await Task.sleep(for: .seconds(4)); if !Task.isCancelled { store.quiet() } }
            }
        }
        .padding(.bottom, 92).animation(.spring(response: 0.3, dampingFraction: 0.8), value: store.message)
    }

    private func show(_ s: Showing) -> some View {
        let social = s.source == .family
        return Viewer(items: store.items(s), start: s.id, subtitle: subtitle, details: details, actions: { actions($0, s.source) }, like: social ? { store.like($0) } : nil, talk: social ? { ask = .talk($0) } : nil) { store.close() }
    }
    private func subtitle(_ i: Item) -> String? {
        guard i.isFamily, let f = store.info else { return nil }
        return (i.ownerId == f.me ? tr("Sent by you", "आपने भेजा") : tr("From \(f.name(i.ownerId))", "\(f.name(i.ownerId)) ने भेजा")) + (i.viewers != nil ? tr(", not everyone", ", सबको नहीं") : "")
    }
    private func details(_ i: Item) -> [(String, String)] {
        guard i.isFamily, let f = store.info else { return [] }
        var l: [(String, String)] = []
        if let a = f.albums.first(where: { $0.id == i.albumId }) { l.append((tr("Album", "एल्बम"), a.name)) }
        if let v = i.viewers { l.append((tr("Seen by", "कौन देखेगा"), ([i.ownerId].compactMap { $0 } + v).map { f.name($0) }.joined(separator: ", "))) }
        return l
    }
    private func actions(_ i: Item, _ from: Showing.Source) -> [Act] {
        let mine = store.info.map { $0.isAdmin || i.ownerId == $0.me } ?? false
        let share = Act(icon: "square.and.arrow.up", label: tr("Share", "शेयर")) { store.share([$0]) }
        switch from {
        case .hidden: return [Act(icon: "lock.open.fill", label: tr("Back to phone", "फ़ोन में वापस"), main: true) { store.unhide([$0]) }, Act(icon: "trash", label: tr("Delete forever", "हमेशा के लिए मिटाएँ")) { ask = .erase($0) }]
        case .trash: return mine ? [Act(icon: "arrow.uturn.backward", label: tr("Restore", "वापस लाएँ"), main: true) { store.restoreFamily([$0]) }] : []
        case .family:
            return [Act(icon: "arrow.down.to.line", label: tr("Save", "सेव"), main: true) { store.save([$0]) }, share, Act(icon: "rectangle.stack", label: tr("Album", "एल्बम")) { ask = .move($0) }] + (mine ? [Act(icon: "trash", label: tr("Delete", "हटाएँ")) { ask = .trash($0) }] : [])
        case .phone:
            return [Act(icon: "person.2.fill", label: tr("Family", "परिवार"), main: true) { store.startSending([$0]) }, share, Act(icon: i.favourite ? "heart.fill" : "heart", label: tr("Favorite", "पसंद")) { store.favourite([$0], !$0.favourite) },
                    Act(icon: "lock.fill", label: tr("Private", "निजी")) { store.hide([$0]) }, Act(icon: "trash", label: tr("Delete", "हटाएँ")) { store.delete([$0]) }]
        }
    }
}

private struct ShareSheet: UIViewControllerRepresentable {
    let urls: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: urls, applicationActivities: nil) }
    func updateUIViewController(_ c: UIActivityViewController, context: Context) {}
}
