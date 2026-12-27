import SwiftUI

/// First start: pick a language before anything else.
struct Welcome: View {
    @State private var hi = false
    @Environment(\.look) private var look
    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    Quilt(columns: 4, rows: 3)
                    Text("Apni Gallery").type(.displaySmall, hindi: false).padding(.top, 28)
                    Text(hi ? "फ़ोन की फ़ोटो और परिवार की फ़ोटो, दोनों अपनी-अपनी जगह।" : "Your phone's photos and your family's photos, each in its own place.").type(.bodyLarge, hindi: hi).foregroundStyle(look.c.onSoft).padding(.top, 6)
                    HStack(spacing: 12) { card("Aa", "English", false); card("अ", "हिन्दी", true) }.padding(.top, 26).padding(.bottom, 12)
                }
                .padding(.top, 20)
            }
            .scrollBounceBehavior(.basedOnSize)
            BigButton(hi ? "हिन्दी में शुरू करें" : "Continue in English") { withAnimation { prefs.lang = hi ? "hi" : "en" } }
            Text(hi ? "भाषा बाद में सेटिंग से बदल सकते हैं।" : "You can change the language later in Settings.").type(.bodySmall, hindi: hi).foregroundStyle(look.c.onSoft).padding(.vertical, 14)
        }
        .padding(.horizontal, 22).background(look.c.back.ignoresSafeArea())
    }
    /// Fixed line boxes: the two scripts have different natural heights, the cards must not.
    private func card(_ glyph: String, _ name: String, _ hindi: Bool) -> some View {
        let on = hi == hindi, ink = on ? look.onAccent : look.c.on
        return Button { withAnimation(.easeOut(duration: 0.2)) { hi = hindi } } label: {
            ZStack(alignment: .topTrailing) {
                VStack(alignment: .leading) { Text(glyph).type(.displaySmall, hindi: hindi).frame(height: 56); Spacer(); Text(name).type(.titleMedium, hindi: hindi).frame(height: 28) }.frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: on ? "checkmark.circle.fill" : "circle").font(.system(size: 22)).foregroundStyle(on ? ink : look.c.line)
            }
            .foregroundStyle(ink).padding(18).frame(height: 136).background(on ? look.accent : look.c.card, in: RoundedRectangle(cornerRadius: 28)).overlay { RoundedRectangle(cornerRadius: 28).stroke(on ? .clear : look.c.edge, lineWidth: 1.5) }
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct JoinScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var code = ""
    @State private var name = ""
    @State private var busy = false
    @State private var error: String?
    var body: some View {
        ScrollView {
            Header(title: tr("Family", "परिवार")) { Tile("gearshape.fill", tr("Settings", "सेटिंग")) { store.go(.settings) } }
            VStack(alignment: .leading, spacing: 0) {
                Quilt(columns: 5, rows: 2, start: 3)
                Text(tr("Join your family", "अपने परिवार से जुड़ें")).type(.headlineMedium).padding(.top, 24)
                Text(tr("Ask your family admin for a 12-letter code. Nothing leaves this phone until you send it yourself.", "परिवार के एडमिन से 12 अक्षर का कोड लें। जब तक आप ख़ुद न भेजें, कोई फ़ोटो इस फ़ोन से बाहर नहीं जाती।")).type(.bodyLarge).foregroundStyle(look.c.onSoft).padding(.top, 6).padding(.bottom, 20)
                Field(label: tr("Your name", "आपका नाम"), text: $name, most: 40, caps: .words).textContentType(.givenName)
                Field(label: tr("Code", "कोड"), text: $code, most: 20, error: error, style: .titleLarge, caps: .characters).padding(.top, 10)
                BigButton(tr("Join family", "परिवार से जुड़ें"), enabled: !name.trimmingCharacters(in: .whitespaces).isEmpty && code.filter { $0.isLetter || $0.isNumber }.count == 12, busy: busy) {
                    busy = true; error = nil
                    Task { do { try await Api.shared.join(code: code, name: name); store.refreshFamily(); await News.ask() } catch { self.error = friendly(error) }; busy = false }
                }
                .padding(.top, 16)
            }
            .padding(.horizontal, 18).padding(.bottom, 120)
        }
        .scrollDismissesKeyboard(.interactively)
    }
}

struct SettingsScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    var body: some View {
        @Bindable var p = prefs
        PageBox(back: { store.go(.none) }) {
            ScrollView {
                Header(title: tr("Settings", "सेटिंग"), onBack: { store.go(.none) })
                VStack(alignment: .leading, spacing: 0) {
                    Text(tr("Language", "भाषा")).type(.titleMedium).padding(.top, 12).padding(.bottom, 10)
                    Slide(options: [(nil, "English"), (nil, "हिन्दी")], chosen: Binding(get: { prefs.hindi ? 1 : 0 }, set: { prefs.lang = $0 == 1 ? "hi" : "en" }))
                    Text(tr("Theme", "थीम")).type(.titleMedium).padding(.top, 30).padding(.bottom, 10)
                    HStack(spacing: 10) {
                        theme(tr("Light", "लाइट"), "sun.max.fill", "light", Color(0xF6F7FC), Color(0xF6F7FC))
                        theme(tr("Dark", "डार्क"), "moon.fill", "dark", Color(0x0D1030), Color(0x0D1030))
                        theme(tr("Phone's", "फ़ोन जैसी"), "circle.lefthalf.filled", "system", Color(0xF6F7FC), Color(0x0D1030))
                    }
                    VStack(spacing: 0) {
                        SwitchRow(title: tr("App lock", "ऐप लॉक"), text: tr("Ask for Face ID or the passcode", "Face ID या पासकोड माँगे"), on: Binding(get: { prefs.lock }, set: { on in
                            Task { if let e = await unlock(on ? tr("Turn on app lock", "ऐप लॉक चालू करें") : tr("Turn off app lock", "ऐप लॉक बंद करें")) { store.say(e) } else { prefs.lock = on } }
                        }))
                        SwitchRow(title: tr("Family news", "परिवार की ख़बर"), text: tr("New photos, comments and birthdays. An iPhone may show them late.", "नई फ़ोटो, टिप्पणियाँ और जन्मदिन। iPhone में ये देर से आ सकती हैं।"), on: $p.notify)
                    }
                    .padding(.top, 24)
                    Quilt(columns: 6, rows: 1, start: 2).padding(.top, 40)
                    Text("Apni Gallery \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")").type(.bodySmall).foregroundStyle(look.c.onSoft).padding(.top, 12).padding(.bottom, 24)
                }
                .padding(.horizontal, 18)
            }
        }
        .onChange(of: prefs.notify) { if prefs.notify { Task { await News.ask() } } }
    }
    /// A tiny picture of the app in that theme.
    private func theme(_ name: String, _ icon: String, _ value: String, _ left: Color, _ right: Color) -> some View {
        let on = prefs.theme == value
        return Button { withAnimation { prefs.theme = value } } label: {
            VStack(spacing: 9) {
                ZStack {
                    HStack(spacing: 0) { left; right }
                    GeometryReader { g in
                        let w = g.size.width - 4
                        VStack(spacing: 4) {
                            HStack(spacing: 4) { RoundedRectangle(cornerRadius: 7).fill(.cobalt).frame(width: w * 0.62); RoundedRectangle(cornerRadius: 7).fill(.blush) }
                            HStack(spacing: 4) { RoundedRectangle(cornerRadius: 7).fill(.sprig).frame(width: w * 0.42); RoundedRectangle(cornerRadius: 7).fill(.marigold) }.frame(height: g.size.height * 0.34)
                            Capsule().fill(Color(0x8388AA)).frame(width: 44, height: 11).padding(.top, 4)
                        }
                    }
                    .padding(13)
                }
                .aspectRatio(0.86, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 22)).overlay { RoundedRectangle(cornerRadius: 22).stroke(on ? look.accent : look.c.edge, lineWidth: on ? 3 : 1) }
                HStack(spacing: 5) { Image(systemName: icon).font(.system(size: 13)); Text(name).type(.titleSmall).lineLimit(1).minimumScaleFactor(0.7) }.foregroundStyle(on ? look.c.on : look.c.onSoft)
            }
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}
