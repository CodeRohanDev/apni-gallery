import SwiftUI

typealias OpenItem = ([Item], Item, UnitPoint) -> Void

func counts(_ items: [Item]) -> String {
    let v = items.count { $0.isVideo }, p = items.count - v
    var out: [String] = []
    if p > 0 || v == 0 { out.append(tr("\(p.formatted()) \(p == 1 ? "photo" : "photos")", "\(p.formatted()) फ़ोटो")) }
    if v > 0 { out.append(tr("\(v.formatted()) \(v == 1 ? "video" : "videos")", "\(v.formatted()) वीडियो")) }
    return out.joined(separator: ", ")
}
private func label(_ d: Date) -> String {
    let c = Calendar.current
    if c.isDateInToday(d) { return tr("Today", "आज") }
    if c.isDateInYesterday(d) { return tr("Yesterday", "कल") }
    return format(d, c.isDate(d, equalTo: Date(), toGranularity: .year) ? "EEEE, d MMMM" : "d MMMM yyyy")
}

private struct Line: Identifiable {
    enum What { case day(String, [String]); case photos([Item], Double) }
    let id: String, at: Date, what: What
}
private let gap = 5.0, side = 12.0
private func shape(_ i: Item) -> Double { min(max(i.aspect, 0.6), 2) }
private func lay(_ items: [Item], _ width: Double) -> [Line] {
    var out: [Line] = []
    let c = Calendar.current
    var i = 0
    while i < items.count {
        let start = c.startOfDay(for: items[i].date)
        var j = i
        while j < items.count, items[j].date >= start { j += 1 }
        if j == i { j = i + 1 } // out of order; never happens with sorted lists
        let group = Array(items[i..<j])
        out.append(Line(id: "d" + group[0].id, at: group[0].date, what: .day(label(start), group.map(\.id))))
        for f in justify(group.map(shape), width: width, target: 128, gap: gap) { out.append(Line(id: group[f.from].id, at: group[f.from].date, what: .photos(Array(group[f.from..<f.until]), f.height))) }
        i = j
    }
    return out
}

/// Every photo at its own shape, in rows, day by day.
struct MediaGrid<Head: View>: View {
    let items: [Item]
    @Binding var selected: Set<String>
    var selectable = true
    var sent: Set<String> = []
    let open: (Item, UnitPoint) -> Void
    @ViewBuilder var header: () -> Head

    @State private var lines: [Line] = []
    @State private var width = 0.0
    @State private var place = ScrollPosition(idType: String.self)
    @State private var at = 0.0 // 0...1, how far down
    @State private var moving = false
    @State private var dragging = false
    @Environment(\.look) private var look

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                header()
                ForEach(lines) { l in row(l) }
            }
            .padding(.bottom, 130).scrollTargetLayout()
        }
        .scrollPosition($place)
        .onScrollGeometryChange(for: Double.self) { g in let room = g.contentSize.height - g.containerSize.height; return room > 0 ? min(max(g.contentOffset.y / room, 0), 1) : 0 } action: { _, v in if !dragging { at = v } }
        .onScrollPhaseChange { _, p in withAnimation(p.isScrolling ? .easeOut(duration: 0.15) : .easeOut(duration: 0.4).delay(0.9)) { moving = p.isScrolling } }
        .onGeometryChange(for: Double.self) { $0.size.width } action: { width = $0; relay() }
        .onChange(of: items) { relay() }
        .onChange(of: prefs.lang) { relay() }
        .overlay(alignment: .topTrailing) { if lines.count > 60 { scroller } }
    }
    private func relay() { if width > 2 * side { lines = lay(items, width - 2 * side) } }

    @ViewBuilder private func row(_ l: Line) -> some View {
        switch l.what {
        case .day(let name, let ids):
            HStack {
                Text(name).type(.titleMedium)
                Spacer()
                if !selected.isEmpty {
                    let all = selected.isSuperset(of: ids)
                    Button { if all { selected.subtract(ids) } else { selected.formUnion(ids) } } label: {
                        Image(systemName: all ? "checkmark.circle.fill" : "circle").font(.system(size: 22)).foregroundStyle(all ? look.c.primary : look.c.line).padding(6)
                    }
                    .accessibilityLabel(tr("Select all of \(name)", "\(name) के सब चुनें"))
                }
            }
            .frame(minHeight: 30).padding(EdgeInsets(top: 20, leading: 18, bottom: 8, trailing: 14))
        case .photos(let row, let height):
            HStack(spacing: gap) {
                ForEach(row) { i in
                    PhotoTile(item: i, on: selected.contains(i.id), selecting: !selected.isEmpty, sent: sent.contains(i.id)).frame(width: shape(i) * height, height: height)
                        .onTapGesture(coordinateSpace: .global) { p in
                            if selected.isEmpty { open(i, unit(p)) } else if selected.contains(i.id) { selected.remove(i.id) } else { selected.insert(i.id) }
                        }
                        .onLongPressGesture(minimumDuration: 0.35) { if selectable { selected.insert(i.id) } }
                        .accessibilityElement().accessibilityLabel((i.isVideo ? tr("Video", "वीडियो") : tr("Photo", "फ़ोटो")) + ", " + format(i.date, "d MMMM yyyy")).accessibilityAddTraits(selected.contains(i.id) ? [.isButton, .isSelected] : .isButton)
                }
            }
            .padding(.horizontal, side).padding(.bottom, gap)
        }
    }

    /// Grab it to fly through the years.
    private var scroller: some View {
        GeometryReader { g in
            let track = max(1, g.size.height - 56 - 170)
            HStack(spacing: 8) {
                Spacer()
                if dragging, let l = lines[safe: Int(at * Double(lines.count))] ?? lines.last {
                    Text(format(l.at, "MMMM yyyy")).type(.labelLarge).foregroundStyle(look.onAccent).padding(.horizontal, 18).padding(.vertical, 10).background(look.accent, in: Capsule())
                }
                Capsule().fill(look.accent).frame(width: 7, height: 48).padding(.trailing, 5).frame(width: 36, height: 56, alignment: .trailing).contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .named("track")).onChanged { d in
                        dragging = true
                        at = min(max((d.location.y - 30 - 28) / track, 0), 1)
                        if let l = lines[safe: min(Int(at * Double(lines.count)), lines.count - 1)] { place.scrollTo(id: l.id, anchor: .top) }
                    }.onEnded { _ in dragging = false })
            }
            .offset(y: 30 + at * track)
        }
        .coordinateSpace(.named("track")).opacity(moving || dragging ? 1 : 0).allowsHitTesting(moving || dragging).sensoryFeedback(.selection, trigger: dragging).accessibilityHidden(true)
    }
}
extension Array { subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil } }
/// Where on the screen a tap was, so a photo can grow out of it.
@MainActor func unit(_ p: CGPoint) -> UnitPoint {
    let s = (UIApplication.shared.connectedScenes.first as? UIWindowScene)?.screen.bounds.size ?? CGSize(width: 1, height: 1)
    return UnitPoint(x: p.x / s.width, y: p.y / s.height)
}

private struct PhotoTile: View {
    let item: Item, on: Bool, selecting: Bool, sent: Bool
    var body: some View {
        Pic(item: item, points: item.width > item.height ? 240 : 180)
            .overlay(alignment: .bottomTrailing) { if item.isVideo { Badge(icon: "play.fill", text: clock(max(item.duration, 1000))) } }
            .overlay(alignment: .topTrailing) { if item.likes > 0 { Badge(icon: "heart.fill", text: "\(item.likes)") } else if sent { Badge(icon: "person.3.fill") } }
            .overlay(alignment: .bottomLeading) { if item.viewers != nil { Badge(icon: "lock.fill") } else if item.favourite { Badge(icon: "heart.fill") } }
            .overlay(alignment: .topLeading) {
                if selecting {
                    ZStack { Circle().fill(on ? Color.marigold : .black.opacity(0.35)); if on { Image(systemName: "checkmark").font(.system(size: 12, weight: .bold)).foregroundStyle(.ink) } }
                        .frame(width: 24, height: 24).padding(7).transition(.scale.combined(with: .opacity))
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: on ? 22 : 14)).scaleEffect(on ? 0.86 : 1)
            .animation(.spring(response: 0.28, dampingFraction: 0.55), value: on).animation(.spring(response: 0.28, dampingFraction: 0.6), value: selecting)
    }
}
private struct Badge: View {
    let icon: String
    var text: String? = nil
    var body: some View {
        HStack(spacing: 3) { Image(systemName: icon).font(.system(size: 9, weight: .bold)); if let text { Text(text).type(.labelSmall).lineLimit(1) } }
            .foregroundStyle(.white).padding(.horizontal, 7).padding(.vertical, 4).background(Color.ink.opacity(0.66), in: Capsule()).padding(6)
    }
}

/// Folder or album: its newest three photos as a small collage.
struct Cover: View {
    let name: String, items: [Item], count: Int, start: Int
    let open: () -> Void
    @Environment(\.look) private var look
    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 0) {
                GeometryReader { g in
                    HStack(spacing: 3) {
                        if items.isEmpty { Quilt(columns: 2, rows: 2, start: start).frame(maxWidth: .infinity, maxHeight: .infinity) }
                        else {
                            Pic(item: items[0])
                            if items.count > 2 { VStack(spacing: 3) { Pic(item: items[1], points: 90); Pic(item: items[2], points: 90) }.frame(width: (g.size.width - 3) / 3) }
                        }
                    }
                }
                .aspectRatio(1.05, contentMode: .fit).background(look.c.soft).clipShape(RoundedRectangle(cornerRadius: 24))
                Text(name).type(.titleMedium, hindi: hasDevanagari(name)).lineLimit(1).padding(EdgeInsets(top: 9, leading: 6, bottom: 0, trailing: 0))
                Text(count.formatted()).type(.bodySmall).foregroundStyle(look.c.onSoft).padding(EdgeInsets(top: 0, leading: 6, bottom: 4, trailing: 0))
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain).padding(4)
    }
}
/// Album grids, scrolling together with their header.
struct Covers<Head: View, Inside: View>: View {
    @ViewBuilder var header: () -> Head
    @ViewBuilder var covers: () -> Inside
    var body: some View {
        ScrollView {
            header()
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 8)], spacing: 8, content: covers).padding(.horizontal, 10).padding(.top, 6).padding(.bottom, 130)
        }
    }
}

/// "2 years ago" cards; nothing at all on days without memories.
struct Memories: View {
    let items: [Item]
    let open: OpenItem
    @State private var found: [(years: Int, items: [Item])] = []
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if !found.isEmpty {
                Text(tr("On this day", "आज ही के दिन")).type(.titleMedium).padding(EdgeInsets(top: 18, leading: 18, bottom: 10, trailing: 18))
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(found, id: \.years) { f in
                            Pic(item: f.items[0], points: 280).overlay { LinearGradient(stops: [.init(color: .clear, location: 0.45), .init(color: .ink.opacity(0.88), location: 1)], startPoint: .top, endPoint: .bottom) }
                                .overlay(alignment: .bottomLeading) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(f.years == 1 ? tr("1 year ago", "1 साल पहले") : tr("\(f.years) years ago", "\(f.years) साल पहले")).type(.titleLarge)
                                        Text(counts(f.items)).type(.bodySmall).opacity(0.85)
                                    }
                                    .foregroundStyle(.white).padding(16)
                                }
                                .frame(width: 168, height: 208).clipShape(RoundedRectangle(cornerRadius: 28)).onTapGesture(coordinateSpace: .global) { open(f.items, f.items[0], unit($0)) }.accessibilityAddTraits(.isButton)
                        }
                    }
                    .padding(.horizontal, 14)
                }
            }
        }
        .task(id: items.count) { let all = items; found = await Task.detached { memories(all) }.value }
    }
}
