import SwiftUI
import UIKit

/// Language, theme and other choices. Observed, so the whole app switches the moment they change.
@Observable final class Prefs: @unchecked Sendable {
    @ObservationIgnored private let store = UserDefaults.standard
    /// "en" or "hi"; nil until chosen on first start.
    var lang: String? { didSet { store.set(lang, forKey: "lang") } }
    /// "system", "light" or "dark"
    var theme: String { didSet { store.set(theme, forKey: "theme") } }
    /// Ask for Face ID or the passcode when the app opens.
    var lock: Bool { didSet { store.set(lock, forKey: "lock") } }
    var notify: Bool { didSet { store.set(notify, forKey: "notify") } }
    /// Albums that go to the family by themselves -> what was already in them.
    var auto: [String: [String]] { didSet { store.set(auto, forKey: "auto") } }
    var autoWifi: Bool { didSet { store.set(autoWifi, forKey: "autoWifi") } }
    var vine: Bool { didSet { store.set(vine, forKey: "vine") } }
    var treeTitle: String { didSet { store.set(treeTitle, forKey: "treeTitle") } }
    var treePaper: Int { didSet { store.set(treePaper, forKey: "treePaper") } }
    @ObservationIgnored var newsSince: Int64 { get { Int64(store.integer(forKey: "newsSince")) } set { store.set(Int(newValue), forKey: "newsSince") } }
    /// The last date birthdays were announced.
    @ObservationIgnored var daySeen: String? { get { store.string(forKey: "daySeen") } set { store.set(newValue, forKey: "daySeen") } }

    init() {
        let s = UserDefaults.standard
        lang = s.string(forKey: "lang")
        theme = s.string(forKey: "theme") ?? "system"
        lock = s.bool(forKey: "lock")
        notify = s.object(forKey: "notify") as? Bool ?? true
        auto = s.dictionary(forKey: "auto") as? [String: [String]] ?? [:]
        autoWifi = s.object(forKey: "autoWifi") as? Bool ?? true
        vine = s.bool(forKey: "vine")
        treeTitle = s.string(forKey: "treeTitle") ?? ""
        treePaper = min(max(s.integer(forKey: "treePaper"), 0), 2)
    }
    var hindi: Bool { lang == "hi" }
    var locale: Locale { Locale(identifier: hindi ? "hi_IN" : "en_GB") }
}
let prefs = Prefs()

/// Both languages side by side, so one can't be forgotten.
func tr(_ en: String, _ hi: String) -> String { prefs.hindi ? hi : en }

func format(_ d: Date, _ pattern: String) -> String {
    let f = DateFormatter()
    f.calendar = Calendar(identifier: .gregorian); f.locale = prefs.locale; f.dateFormat = pattern
    return f.string(from: d)
}
func bytes(_ n: Int64) -> String { ByteCountFormatter.string(fromByteCount: n, countStyle: .file) }

// MARK: - Colours

extension UIColor {
    convenience init(_ hex: UInt32) { self.init(red: CGFloat(hex >> 16 & 255) / 255, green: CGFloat(hex >> 8 & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: 1) }
}
extension Color {
    init(_ hex: UInt32) { self.init(uiColor: UIColor(hex)) }
    static let ink = Color(0x11153B)
    static let cobalt = Color(0x2D46F5)
    static let marigold = Color(0xFFB31F)
    static let blush = Color(0xFFC2DA)
    static let sprig = Color(0xAEEBD2)
    static let vermilion = Color(0xF2562F)
}
/// So they can be written as .ink wherever a style is expected, like SwiftUI's own colours.
extension ShapeStyle where Self == Color {
    static var ink: Color { Color.ink }
    static var cobalt: Color { Color.cobalt }
    static var marigold: Color { Color.marigold }
    static var blush: Color { Color.blush }
    static var sprig: Color { Color.sprig }
    static var vermilion: Color { Color.vermilion }
}

struct Palette {
    let back, on, soft, onSoft, line, edge, card, raised, primary, inverse, onInverse, bad, onBad, badSoft, onBadSoft: Color
    static let light = Palette(
        back: Color(0xF6F7FC), on: .ink, soft: Color(0xE6E9F6), onSoft: Color(0x585D80), line: Color(0x8388AA), edge: Color(0xDDE0F0), card: .white, raised: .white,
        primary: .cobalt, inverse: .ink, onInverse: .white, bad: Color(0xC4213C), onBad: .white, badSoft: Color(0xFFDADF), onBadSoft: Color(0x5C0015))
    static let dark = Palette(
        back: Color(0x0D1030), on: Color(0xEEF0FF), soft: Color(0x262B5C), onSoft: Color(0xABB1DB), line: Color(0x7A80AE), edge: Color(0x2D3266), card: Color(0x181C45), raised: Color(0x1F2453),
        primary: Color(0x93A2FF), inverse: Color(0xEEF0FF), onInverse: .ink, bad: Color(0xFF8C9C), onBad: Color(0x3B0010), badSoft: Color(0x6B1226), onBadSoft: Color(0xFFDADF))
}

/// The colours in use, and the accent of the place: marigold with the family (0), cobalt for this phone (1), mint for the tools (2).
struct Look {
    var c = Palette.light
    var dark = false
    var place = 0
    var accent: Color { place == 0 ? .marigold : place == 2 ? .sprig : dark ? Color(0x4F67FF) : .cobalt }
    var onAccent: Color { place == 1 ? .white : .ink }
}
private struct LookKey: EnvironmentKey { static let defaultValue = Look() }
extension EnvironmentValues { var look: Look { get { self[LookKey.self] } set { self[LookKey.self] = newValue } } }

/// Gives everything inside the app's colours and type.
struct Themed<Content: View>: View {
    let place: Int
    @ViewBuilder var content: () -> Content
    @Environment(\.colorScheme) private var scheme
    private var dark: Bool { prefs.theme == "dark" || (prefs.theme == "system" && scheme == .dark) }
    var body: some View {
        let look = Look(c: dark ? .dark : .light, dark: dark, place: place)
        content().environment(\.look, look).environment(\.locale, prefs.locale).foregroundStyle(look.c.on).tint(look.c.primary)
            .preferredColorScheme(prefs.theme == "system" ? nil : dark ? .dark : .light)
    }
}

// MARK: - Type

/// Both are variable fonts, so one file has every weight. Space Grotesk has no Devanagari; Anek has.
func typeface(_ size: CGFloat, _ weight: CGFloat, hindi: Bool) -> UIFont {
    let variation = UIFontDescriptor.AttributeName(rawValue: kCTFontVariationAttribute as String)
    let wght = 0x77676874 // "wght"
    return UIFont(descriptor: UIFontDescriptor(fontAttributes: [.name: hindi ? "AnekDevanagari-Medium" : "SpaceGrotesk-Light", variation: [wght: weight]]), size: size)
}
func hasDevanagari(_ s: String) -> Bool { s.unicodeScalars.contains { (0x0900...0x097F).contains($0.value) } }

enum Style {
    case displaySmall, headlineMedium, headlineSmall, titleLarge, titleMedium, titleSmall, bodyLarge, bodyMedium, bodySmall, labelLarge, labelMedium, labelSmall
    /// size, line height, weight, tracking
    var numbers: (CGFloat, CGFloat, CGFloat, CGFloat) {
        switch self {
        case .displaySmall: (42, 44, 700, -1.4)
        case .headlineMedium: (28, 32, 700, -0.7)
        case .headlineSmall: (24, 28, 700, -0.5)
        case .titleLarge: (21, 26, 600, -0.3)
        case .titleMedium: (17, 22, 600, -0.1)
        case .titleSmall: (15, 20, 600, 0)
        case .bodyLarge: (16, 24, 400, 0)
        case .bodyMedium: (15, 21, 400, 0)
        case .bodySmall: (13, 18, 400, 0)
        case .labelLarge: (16, 20, 600, 0)
        case .labelMedium: (13, 16, 500, 0)
        case .labelSmall: (11, 14, 600, 0)
        }
    }
}
private struct Typed: ViewModifier {
    let style: Style
    let hindi: Bool?
    @Environment(\.dynamicTypeSize) private var size // so a change in the phone's text size redraws this
    func body(content: Content) -> some View {
        let hi = hindi ?? prefs.hindi, (points, line, weight, track) = style.numbers
        let font = UIFontMetrics.default.scaledFont(for: typeface(points, weight, hindi: hi), maximumPointSize: points * 1.4)
        // Devanagari needs room for its matras and must not be tightened
        return content.font(Font(font)).tracking(hi ? 0 : track).lineSpacing(max(0, line - points * 1.28))
    }
}
extension View {
    func type(_ s: Style, hindi: Bool? = nil) -> some View { modifier(Typed(style: s, hindi: hindi)) }
}
