import SwiftUI

enum Kind { case accent, marigold, quiet, danger }

/// Squeezes and tightens its corners while pressed.
private struct Squeeze: ButtonStyle {
    let fill: Color, corner: CGFloat, pressed: CGFloat, by: CGFloat
    func makeBody(configuration c: Configuration) -> some View {
        c.label.background(fill, in: RoundedRectangle(cornerRadius: c.isPressed ? pressed : corner)).contentShape(RoundedRectangle(cornerRadius: corner))
            .scaleEffect(c.isPressed ? by : 1).animation(.spring(response: 0.28, dampingFraction: 0.5), value: c.isPressed)
    }
}

/// Main button.
struct BigButton: View {
    let text: String
    var icon: String? = nil
    var kind = Kind.accent
    var enabled = true
    var busy = false
    var height: CGFloat = 58
    var wide = true
    let action: () -> Void
    @Environment(\.look) private var look

    init(_ text: String, icon: String? = nil, kind: Kind = .accent, enabled: Bool = true, busy: Bool = false, height: CGFloat = 58, wide: Bool = true, action: @escaping () -> Void) {
        self.text = text; self.icon = icon; self.kind = kind; self.enabled = enabled; self.busy = busy; self.height = height; self.wide = wide; self.action = action
    }
    private var colors: (Color, Color) {
        if !enabled { return (look.c.soft, look.c.line) }
        switch kind {
        case .accent: return (look.accent, look.onAccent)
        case .marigold: return (.marigold, .ink)
        case .quiet: return (look.c.soft, look.c.on)
        case .danger: return (look.c.bad, look.c.onBad)
        }
    }
    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                if busy { ProgressView().tint(colors.1) } else if let icon { Image(systemName: icon).font(.system(size: 18, weight: .semibold)) }
                Text(text).type(.labelLarge).lineLimit(1).minimumScaleFactor(0.75)
            }
            .foregroundStyle(colors.1).padding(.horizontal, 22).frame(maxWidth: wide ? .infinity : nil).frame(height: height)
        }
        .buttonStyle(Squeeze(fill: colors.0, corner: height / 2, pressed: 14, by: 0.965)).disabled(!enabled || busy)
    }
}

/// Icon button on its own soft tile.
struct Tile: View {
    let icon: String, label: String
    var fill: Color? = nil
    var on: Color? = nil
    var size: CGFloat = 48
    let action: () -> Void
    @Environment(\.look) private var look
    init(_ icon: String, _ label: String, fill: Color? = nil, on: Color? = nil, size: CGFloat = 48, action: @escaping () -> Void) {
        self.icon = icon; self.label = label; self.fill = fill; self.on = on; self.size = size; self.action = action
    }
    var body: some View {
        Button(action: action) { Image(systemName: icon).font(.system(size: 19, weight: .semibold)).foregroundStyle(on ?? look.c.on).frame(width: size, height: size) }
            .buttonStyle(Squeeze(fill: fill ?? look.c.soft, corner: 17, pressed: 10, by: 0.9)).accessibilityLabel(label)
    }
}

struct Header<Actions: View>: View {
    let title: String
    var subtitle: String? = nil
    var onBack: (() -> Void)? = nil
    @ViewBuilder var actions: () -> Actions
    @Environment(\.look) private var look
    var body: some View {
        HStack(spacing: 8) {
            if let onBack { Tile("arrow.left", tr("Back", "वापस"), action: onBack).padding(.trailing, 2) }
            VStack(alignment: .leading, spacing: 0) {
                Text(title).type(onBack == nil ? .displaySmall : .headlineSmall).lineLimit(1).minimumScaleFactor(0.7).accessibilityAddTraits(.isHeader)
                if let subtitle { Text(subtitle).type(.bodyMedium).foregroundStyle(look.c.onSoft) }
            }
            Spacer(minLength: 4)
            actions()
        }
        .padding(EdgeInsets(top: 12, leading: 18, bottom: 12, trailing: 14))
    }
}
extension Header where Actions == EmptyView {
    init(title: String, subtitle: String? = nil, onBack: (() -> Void)? = nil) { self.init(title: title, subtitle: subtitle, onBack: onBack) { EmptyView() } }
}

/// Filter row: the chosen one is filled and rounder.
struct Tabs: View {
    let options: [(icon: String, label: String)]
    @Binding var chosen: Int
    @Environment(\.look) private var look
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(options.indices, id: \.self) { i in
                    let on = i == chosen
                    Button { withAnimation(.spring(response: 0.35, dampingFraction: 0.6)) { chosen = i } } label: {
                        HStack(spacing: 7) { Image(systemName: options[i].icon).font(.system(size: 14, weight: .semibold)); Text(options[i].label).type(.titleSmall) }
                            .foregroundStyle(on ? look.c.onInverse : look.c.onSoft).padding(.horizontal, 15).frame(height: 44)
                            .background(on ? look.c.inverse : look.c.soft, in: RoundedRectangle(cornerRadius: on ? 22 : 14))
                    }
                    .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 4)
        }
    }
}

/// Two or three choices with a thumb that slides between them.
struct Slide: View {
    let options: [(icon: String?, label: String)]
    @Binding var chosen: Int
    var height: CGFloat = 56
    var track: Color? = nil
    var off: Color? = nil
    @Environment(\.look) private var look
    var body: some View {
        GeometryReader { g in
            let w = (g.size.width - 10) / CGFloat(options.count)
            ZStack(alignment: .leading) {
                Capsule().fill(look.accent).frame(width: w).offset(x: w * CGFloat(chosen))
                HStack(spacing: 0) {
                    ForEach(options.indices, id: \.self) { i in
                        Button { withAnimation(.spring(response: 0.32, dampingFraction: 0.7)) { chosen = i } } label: {
                            HStack(spacing: 8) {
                                if let icon = options[i].icon { Image(systemName: icon).font(.system(size: 16, weight: .semibold)) }
                                Text(options[i].label).type(.titleSmall).lineLimit(1).minimumScaleFactor(0.7)
                            }
                            .foregroundStyle(i == chosen ? look.onAccent : off ?? look.c.onSoft).frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain).accessibilityAddTraits(i == chosen ? .isSelected : [])
                    }
                }
            }
            .padding(5)
        }
        .frame(height: height).background(track ?? look.c.soft, in: Capsule())
    }
}

struct Empty: View {
    let title: String, text: String
    var start = 0
    var action: String? = nil
    var onAction: () -> Void = {}
    @Environment(\.look) private var look
    var body: some View {
        VStack(spacing: 0) {
            Quilt(columns: 3, rows: 2, start: start).frame(width: 210)
            Text(title).type(.headlineSmall).padding(.top, 26)
            Text(text).type(.bodyLarge).foregroundStyle(look.c.onSoft).padding(.top, 8)
            if let action { BigButton(action, wide: false, action: onAction).padding(.top, 26) }
        }
        .multilineTextAlignment(.center).padding(.horizontal, 32).padding(.vertical, 36).frame(maxWidth: .infinity)
    }
}

struct Field: View {
    let label: String
    @Binding var text: String
    var most = 60
    var error: String? = nil
    var style = Style.bodyLarge
    var caps: TextInputAutocapitalization = .sentences
    var keyboard: UIKeyboardType = .default
    @FocusState private var focus: Bool
    @Environment(\.look) private var look
    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            VStack(alignment: .leading, spacing: 1) {
                if focus || !text.isEmpty { Text(label).type(.labelMedium).foregroundStyle(focus ? look.c.primary : look.c.onSoft).accessibilityHidden(true) }
                TextField("", text: $text, prompt: Text(focus ? "" : label).foregroundStyle(look.c.onSoft)).type(style).focused($focus)
                    .textInputAutocapitalization(caps).keyboardType(keyboard).autocorrectionDisabled(caps != .sentences).submitLabel(.done).accessibilityLabel(label)
            }
            .padding(.horizontal, 16).frame(minHeight: 58).background(look.c.card, in: RoundedRectangle(cornerRadius: 20))
            .overlay { RoundedRectangle(cornerRadius: 20).stroke(error != nil ? look.c.bad : focus ? look.c.primary : look.c.edge, lineWidth: focus || error != nil ? 2 : 1) }
            .contentShape(Rectangle()).onTapGesture { focus = true }
            if let error { Text(error).type(.bodySmall).foregroundStyle(look.c.bad).padding(.leading, 16) }
        }
        .animation(.easeOut(duration: 0.15), value: focus)
        .onChange(of: text) { if text.count > most { text = String(text.prefix(most)) } }
    }
}

struct SwitchRow: View {
    let title: String
    var text: String? = nil
    @Binding var on: Bool
    @Environment(\.look) private var look
    var body: some View {
        Toggle(isOn: $on) {
            Text(title).type(.titleMedium)
            if let text { Text(text).type(.bodyMedium).foregroundStyle(look.c.onSoft) }
        }
        .tint(look.c.primary).padding(.vertical, 10)
    }
}

/// The inside of a bottom sheet: as tall as what is in it.
struct Sheet<Content: View>: View {
    @ViewBuilder var content: () -> Content
    @State private var height: CGFloat = 340
    @Environment(\.look) private var look
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0, content: content).padding(EdgeInsets(top: 30, leading: 22, bottom: 22, trailing: 22)).frame(maxWidth: .infinity, alignment: .leading)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
        }
        .scrollBounceBehavior(.basedOnSize).scrollDismissesKeyboard(.interactively).foregroundStyle(look.c.on)
        .presentationDetents([.height(height)]).presentationDragIndicator(.visible).presentationCornerRadius(32).presentationBackground(look.c.card)
    }
}

/// Asks before anything that affects other people.
struct Confirm: View {
    let title: String, text: String, yes: String
    let onYes: () -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.look) private var look
    var body: some View {
        Sheet {
            Text(title).type(.headlineSmall)
            Text(text).type(.bodyLarge).foregroundStyle(look.c.onSoft).padding(.top, 8).padding(.bottom, 24)
            BigButton(yes, kind: .danger) { dismiss(); onYes() }
            BigButton(tr("Keep it", "रहने दें"), kind: .quiet) { dismiss() }.padding(.top, 10)
        }
    }
}

/// One line of text and a button.
struct NameSheet: View {
    let title: String, label: String
    @State var name: String
    let onOk: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    init(title: String, start: String, label: String, onOk: @escaping (String) -> Void) { self.title = title; self.label = label; _name = State(initialValue: start); self.onOk = onOk }
    private var clean: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
    var body: some View {
        Sheet {
            Text(title).type(.headlineSmall).padding(.bottom, 14)
            Field(label: label, text: $name, caps: .words)
            BigButton(tr("Save", "सेव करें"), kind: .marigold, enabled: !clean.isEmpty) { dismiss(); onOk(clean) }.padding(.top, 16)
        }
    }
}

/// Choices that wrap onto more lines.
struct Chips: View {
    let names: [String]
    let chosen: Int
    let choose: (Int) -> Void
    @Environment(\.look) private var look
    var body: some View {
        Flow(gap: 8) {
            ForEach(names.indices, id: \.self) { i in
                let on = i == chosen
                Button { withAnimation(.spring(response: 0.3, dampingFraction: 0.7)) { choose(i) } } label: {
                    Text(names[i]).type(.titleSmall).foregroundStyle(on ? .ink : look.c.onSoft).padding(.horizontal, 16).padding(.vertical, 12)
                        .background(on ? .sprig : look.c.soft, in: RoundedRectangle(cornerRadius: on ? 22 : 14))
                }
                .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
            }
        }
    }
}
private struct Flow: Layout {
    let gap: CGFloat
    private func place(_ width: CGFloat, _ subviews: Subviews) -> (CGSize, [CGPoint]) {
        var x: CGFloat = 0, y: CGFloat = 0, row: CGFloat = 0, most: CGFloat = 0
        var at: [CGPoint] = []
        for v in subviews {
            let s = v.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0, x + s.width > width { x = 0; y += row + gap; row = 0 }
            at.append(CGPoint(x: x, y: y)); x += s.width + gap; row = max(row, s.height); most = max(most, x - gap)
        }
        return (CGSize(width: most, height: y + row), at)
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize { place(proposal.width ?? .infinity, subviews).0 }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (v, p) in zip(subviews, place(bounds.width, subviews).1) { v.place(at: CGPoint(x: bounds.minX + p.x, y: bounds.minY + p.y), proposal: ProposedViewSize(width: bounds.width, height: nil)) }
    }
}

struct Avatar: View {
    let member: Member
    var size: CGFloat = 48
    private static let fills: [(Color, Color)] = [(.marigold, .ink), (.blush, .ink), (.sprig, .ink), (.cobalt, .white), (.vermilion, .white)]
    var body: some View {
        let (fill, on) = Self.fills[steady(member.id, Self.fills.count)]
        ZStack {
            fill
            if member.photo > 0 { FacePic(member: member) }
            else { Text(member.name.prefix(1).uppercased()).type(size > 50 ? .titleLarge : .titleMedium, hindi: hasDevanagari(member.name)).foregroundStyle(on) }
        }
        .frame(width: size, height: size).clipShape(Circle())
    }
}
/// Swift's own hash changes with every start; colours and leaves must not. The same numbers as on Android.
func hash32(_ s: String) -> Int32 { s.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) } }
func steady(_ s: String, _ n: Int) -> Int { let r = Int(hash32(s)) % n; return r < 0 ? r + n : r }

/// "3 selected" on top and the tools at the bottom, both sliding in over the grid.
struct Selection<Extra: View, Tools: View>: View {
    let count: Int
    let clear: () -> Void
    @ViewBuilder var extra: () -> Extra
    @ViewBuilder var tools: () -> Tools
    @Environment(\.look) private var look
    var body: some View {
        VStack {
            if count > 0 {
                HStack(spacing: 12) {
                    Tile("xmark", tr("Clear selection", "चुनाव हटाएँ"), action: clear)
                    Text(tr("\(count) selected", "\(count) चुने")).type(.headlineSmall).contentTransition(.numericText())
                    Spacer(minLength: 0)
                    extra()
                }
                .padding(.horizontal, 14).padding(.vertical, 10).background(look.c.back.ignoresSafeArea(edges: .top)).transition(.move(edge: .top).combined(with: .opacity))
            }
            Spacer(minLength: 0)
            if count > 0 {
                HStack(spacing: 8, content: tools).padding(9).background(look.c.raised, in: RoundedRectangle(cornerRadius: 34))
                    .overlay { RoundedRectangle(cornerRadius: 34).stroke(look.c.edge) }.shadow(color: .ink.opacity(0.22), radius: 18, y: 8)
                    .padding(14).transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.spring(response: 0.32, dampingFraction: 0.74), value: count > 0)
        .sensoryFeedback(.selection, trigger: count)
    }
}
extension Selection where Extra == EmptyView {
    init(count: Int, clear: @escaping () -> Void, @ViewBuilder tools: @escaping () -> Tools) { self.init(count: count, clear: clear, extra: { EmptyView() }, tools: tools) }
}

/// A full page that slides over everything and leaves by the back button or a swipe from the left edge.
struct PageBox<Content: View>: View {
    let back: () -> Void
    @ViewBuilder var content: () -> Content
    @Environment(\.look) private var look
    var body: some View {
        content().frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top).background(look.c.back.ignoresSafeArea())
            .overlay(alignment: .leading) {
                Color.clear.frame(width: 18).contentShape(Rectangle()).ignoresSafeArea()
                    .gesture(DragGesture(minimumDistance: 12).onEnded { if $0.translation.width > 60 || $0.predictedEndTranslation.width > 160 { back() } }).accessibilityHidden(true)
            }
            .accessibilityAction(.escape, back)
    }
}
