import SwiftUI

/// The third place in the dock. What has something of the family's to show, shows it; plain tools are a plain list.
/// Still only on Android: people and pets, collages and videos, month videos, the photo book and the home screen photo.
struct MoreScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Header(title: tr("More", "और")) { Tile("gearshape.fill", tr("Settings", "सेटिंग")) { store.go(.settings) } }
                Button { store.go(.search) } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "magnifyingglass").font(.system(size: 18, weight: .semibold))
                        Text(tr("Search a name, place or month", "नाम, जगह या महीना खोजें")).type(.bodyLarge).foregroundStyle(look.c.onSoft).lineLimit(1)
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 20).frame(height: 58).background(look.c.soft, in: Capsule()).padding(.horizontal, 18)
                }
                NextDay().padding(.top, 14)
                HStack(spacing: 12) { TreeStrip(); MapStrip() }.padding(.horizontal, 18).padding(.top, 14)
                VStack(spacing: 0) {
                    line("lock.fill", tr("Private photos", "निजी फ़ोटो"), tr("Open with Face ID or the passcode", "Face ID या पासकोड से खुलती हैं")) { Task { if let e = await unlock(tr("Open private photos", "निजी फ़ोटो खोलें")) { store.say(e) } else { store.go(.hidden) } } }
                    line("sparkles", tr("Clean up", "सफ़ाई"), tr("Remove duplicates and big files", "डुप्लीकेट और बड़ी फ़ाइलें हटाएँ")) { store.go(.clean) }
                    line("arrow.triangle.2.circlepath", tr("Auto-send", "अपने आप भेजें"), prefs.auto.isEmpty ? tr("Off", "बंद") : tr("\(prefs.auto.count) \(prefs.auto.count == 1 ? "album" : "albums") on", "\(prefs.auto.count) एल्बम चालू")) { store.go(.auto) }
                }
                .padding(.top, 18)
            }
            .buttonStyle(.plain).padding(.bottom, 130)
        }
    }
    private func line(_ icon: String, _ title: String, _ text: String, _ run: @escaping () -> Void) -> some View {
        Button(action: run) {
            HStack(spacing: 20) {
                Image(systemName: icon).font(.system(size: 21, weight: .medium)).frame(width: 28)
                VStack(alignment: .leading, spacing: 0) { Text(title).type(.titleMedium); Text(text).type(.bodyMedium).foregroundStyle(look.c.onSoft) }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 24).padding(.vertical, 13).contentShape(Rectangle())
        }
    }
}

/// The nearest birthday or anniversary, as a leaf torn from a calendar.
private struct NextDay: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    var body: some View {
        let day = store.info?.days.min { $0.next() < $1.next() }
        Button { store.go(.days) } label: {
            HStack(spacing: 16) {
                VStack(spacing: 0) {
                    Text(day.map { format($0.next(), "MMM") } ?? " ").type(.labelMedium).foregroundStyle(.white).padding(.vertical, 3).frame(maxWidth: .infinity).background(.vermilion)
                    Group { if let day { Text("\(Calendar.gregorian.component(.day, from: day.next()))").type(.headlineMedium) } else { Image(systemName: "birthday.cake.fill").font(.system(size: 26)) } }.foregroundStyle(.ink).frame(maxHeight: .infinity)
                }
                .frame(width: 70, height: 78).background(.white).clipShape(RoundedRectangle(cornerRadius: 16)).shadow(color: .ink.opacity(0.18), radius: 6, y: 3)
                VStack(alignment: .leading, spacing: 2) {
                    if let day {
                        Text(day.birthday ? tr("\(day.name)'s birthday", "\(day.name) का जन्मदिन") : tr("\(day.name)'s anniversary", "\(day.name) की सालगिरह")).type(.titleLarge).lineLimit(2)
                        Text(away(day.left())).type(.bodyLarge).foregroundStyle(look.c.onSoft)
                    } else {
                        Text(tr("Never miss a birthday", "कोई जन्मदिन न छूटे")).type(.titleLarge)
                        Text(tr("Add one and the whole family is told that morning", "जोड़ें, उस सुबह पूरे परिवार को ख़बर मिलेगी")).type(.bodyLarge).foregroundStyle(look.c.onSoft)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(look.c.onSoft)
            }
            .multilineTextAlignment(.leading).padding(.horizontal, 18).padding(.vertical, 10).contentShape(Rectangle())
        }
    }
}
func away(_ days: Int) -> String { days == 0 ? tr("Today", "आज") : days == 1 ? tr("Tomorrow", "कल") : tr("In \(days) days", "\(days) दिन बाद") }

private struct Tag: View {
    let text: String
    var body: some View { Text(text).type(.titleSmall).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 14).padding(.vertical, 7).background(.ink, in: Capsule()).padding(10) }
}

/// The family's own tree, cropped to its crown.
private struct TreeStrip: View {
    @Environment(Store.self) private var store
    @State private var faces: [String: UIImage] = [:]
    /// Until there is a tree.
    private static let sample = [("a", nil), ("b", "a"), ("c", "a"), ("d", "a")].map { Relative(id: $0.0, name: " ", parent1: $0.1) }
    var body: some View {
        let own = store.info?.tree ?? [], tree = own.isEmpty ? Self.sample : own
        Button { store.go(.tree) } label: {
            Still(key: "\(tree.hashValue)\(faces.count)") { Poster(tree, faces, "", papers[1]) } draw: { p, g, size in
                let s = size.width / 520, me = store.info.flatMap { f in tree.first { $0.memberId == f.me }?.id } ?? tree[tree.count / 2].id
                guard let at = p.at[me] else { return }
                g.translateBy(x: size.width / 2 - at.x * s, y: size.height * 0.24 - at.y * s); g.scaleBy(x: s, y: s); p.draw(g, frame: false)
            }
            .frame(height: 150).background(.blush).overlay(alignment: .bottomLeading) { Tag(text: tr("Family tree", "परिवार का पेड़")) }.clipShape(RoundedRectangle(cornerRadius: 30))
        }
        .accessibilityLabel(tr("Family tree", "परिवार का पेड़")).task(id: store.info?.tree) { faces = await loadFaces(store.info) }
    }
}

/// A drawn town, not a real place.
private struct MapStrip: View {
    @Environment(Store.self) private var store
    var body: some View {
        Button { store.go(.map) } label: {
            Canvas { g, size in
                let w = size.width, h = size.height
                func at(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x * w, y: y * h) }
                func road(_ a: CGPoint, _ b: CGPoint, _ c: CGPoint, _ d: CGPoint, _ color: Color, _ width: CGFloat) { g.stroke(Path { $0.move(to: a); $0.addCurve(to: d, control1: b, control2: c) }, with: .color(color), lineWidth: width) }
                road(at(0.3, -0.1), at(0.5, 0.5), at(0.75, 0.1), at(1.05, 0.75), Color(0x8FA0FF), 26)
                let white = Color.white.opacity(0.85)
                road(at(-0.05, 0.35), at(0.3, 0.2), at(0.6, 0.95), at(1.05, 0.3), white, 7)
                road(at(0.45, 1.1), at(0.5, 0.6), at(0.75, 0.6), at(0.8, -0.1), white, 7)
                road(at(0.12, -0.1), at(0.2, 0.3), at(0.1, 0.5), at(0.22, 1.1), white, 4)
                func pin(_ tip: CGPoint, _ c: Color, _ k: CGFloat) {
                    let r = 13 * k, y = tip.y - r * 1.9
                    func dot(_ r: CGFloat, _ c: Color) { g.fill(Path(ellipseIn: CGRect(x: tip.x - r, y: y - r, width: 2 * r, height: 2 * r)), with: .color(c)) }
                    g.fill(Path { $0.addLines([CGPoint(x: tip.x - r * 0.86, y: y + r * 0.5), tip, CGPoint(x: tip.x + r * 0.86, y: y + r * 0.5)]) }, with: .color(c)); dot(r, c); dot(r * 0.42, .white)
                }
                pin(at(0.55, 0.5), .vermilion, 1); pin(at(0.83, 0.62), .marigold, 1.25); pin(at(0.24, 0.42), .cobalt, 0.85)
            }
            .frame(height: 150).background(.sprig).overlay(alignment: .bottomLeading) { Tag(text: tr("Photo map", "नक़्शे पर फ़ोटो")) }.clipShape(RoundedRectangle(cornerRadius: 30))
        }
        .accessibilityLabel(tr("Photo map", "नक़्शे पर फ़ोटो"))
    }
}
