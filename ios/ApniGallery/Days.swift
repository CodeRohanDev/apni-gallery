import SwiftUI

/// On the day itself: the greeting, over old photos that member sent.
struct TodayCards: View {
    @Environment(Store.self) private var store
    var body: some View {
        let today = Date()
        ForEach((store.info?.days ?? []).filter { $0.left(today) == 0 }) { d in
            let ids = Set((store.info?.members ?? []).filter { $0.name.caseInsensitiveCompare(d.name) == .orderedSame }.map(\.id))
            let photos = Array((store.family ?? []).filter { !$0.isVideo && ids.contains($0.ownerId ?? "") }.reversed())
            // Spread over the years rather than the first four
            let few = photos.count <= 4 ? photos : (0..<4).map { photos[$0 * (photos.count - 1) / 3] }
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) { Image(systemName: d.birthday ? "birthday.cake.fill" : "heart.fill").font(.system(size: 26)); Text(d.greeting(today)).type(.titleLarge) }
                if !few.isEmpty { HStack(spacing: 6) { ForEach(few) { Pic(item: $0, points: 120).clipShape(RoundedRectangle(cornerRadius: 18)) } }.frame(height: 96) }
            }
            .foregroundStyle(.ink).padding(18).frame(maxWidth: .infinity, alignment: .leading).background(.blush, in: RoundedRectangle(cornerRadius: 30)).padding(EdgeInsets(top: 16, leading: 14, bottom: 0, trailing: 14))
            .onTapGesture(coordinateSpace: .global) { if let f = photos.first { store.open(photos, f, unit($0), .family) } }
        }
    }
}

struct DaysScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @State private var adding = false
    @State private var dropping: Day?
    var body: some View {
        let days = (store.info?.days ?? []).sorted { $0.next() < $1.next() }
        PageBox(back: { store.go(.none) }) {
            ScrollView {
                Header(title: tr("Special days", "ख़ास दिन"), onBack: { store.go(.none) })
                if !Api.shared.signedIn { Empty(title: tr("Join your family first", "पहले परिवार से जुड़ें"), text: tr("Special days are shared with everyone in the Family tab.", "ख़ास दिन परिवार में सबको दिखते हैं।"), start: 2) }
                else if days.isEmpty { Empty(title: tr("Never miss a birthday", "कोई जन्मदिन न छूटे"), text: tr("Add one and the whole family is told that morning, with old photos.", "जोड़ें, उस सुबह पूरे परिवार को ख़बर मिलेगी, पुरानी फ़ोटो के साथ।"), start: 2, action: tr("Add a day", "दिन जोड़ें")) { adding = true } }
                else {
                    VStack(spacing: 10) {
                        ForEach(days) { row($0) }
                        BigButton(tr("Add a day", "दिन जोड़ें"), icon: "plus", kind: .marigold) { adding = true }.padding(.top, 8).padding(.bottom, 24)
                    }
                    .padding(.horizontal, 16)
                }
            }
        }
        .sheet(isPresented: $adding) { AddDay() }
        .sheet(item: $dropping) { d in Confirm(title: tr("Delete \(d.name)?", "\(d.name) को हटाएँ?"), text: tr("Nobody will be reminded of this day.", "इस दिन की याद किसी को नहीं दिलाई जाएगी।"), yes: tr("Delete", "हटाएँ")) { store.act { try await Api.shared.call("DELETE", "/days/\(d.id)") } } }
    }
    private func row(_ d: Day) -> some View {
        let next = d.next(), left = d.left(), here = left == 0, ink = here ? .ink : look.c.on
        let n = d.year.map { Calendar.gregorian.component(.year, from: next) - $0 }.flatMap { $0 > 0 ? $0 : nil }
        return HStack(spacing: 14) {
            VStack(spacing: 0) { Text("\(Calendar.gregorian.component(.day, from: next))").type(.titleLarge); Text(format(next, "MMM")).type(.labelMedium) }.foregroundStyle(.ink).frame(width: 62, height: 62).background(d.birthday ? .marigold : .sprig, in: RoundedRectangle(cornerRadius: 20))
            VStack(alignment: .leading, spacing: 0) {
                Text(d.name).type(.titleMedium, hindi: prefs.hindi || hasDevanagari(d.name))
                Text((d.birthday ? tr("Birthday", "जन्मदिन") : tr("Anniversary", "सालगिरह")) + (n.map { ", \($0)" } ?? "")).type(.bodyMedium).opacity(0.75)
                Text(away(left)).type(.titleSmall)
            }
            Spacer(minLength: 0)
            if let f = store.info, d.ownerId == f.me || f.isAdmin { Tile("trash", tr("Delete \(d.name)", "\(d.name) हटाएँ")) { dropping = d } }
        }
        .foregroundStyle(ink).padding(14).background(here ? .blush : look.c.card, in: RoundedRectangle(cornerRadius: 26))
    }
}

private struct AddDay: View {
    @Environment(Store.self) private var store
    @Environment(\.look) private var look
    @Environment(\.dismiss) private var dismiss
    @State private var kind = 0
    @State private var name = ""
    @State private var date = Date()
    @State private var chosen = false
    @State private var year = true
    var body: some View {
        let clean = name.trimmingCharacters(in: .whitespaces)
        Sheet {
            Text(tr("Add a special day", "ख़ास दिन जोड़ें")).type(.headlineSmall).padding(.bottom, 14)
            Slide(options: [("birthday.cake.fill", tr("Birthday", "जन्मदिन")), ("heart.fill", tr("Anniversary", "सालगिरह"))], chosen: $kind, height: 50)
            Field(label: kind == 0 ? tr("Whose birthday?", "किसका जन्मदिन?") : tr("Whose anniversary?", "किसकी सालगिरह?"), text: $name, caps: .words).padding(.top, 12)
            DatePicker(tr("Date", "तारीख़"), selection: $date, in: Calendar.gregorian.date(from: DateComponents(year: 1900))!...Date(), displayedComponents: .date).environment(\.calendar, .gregorian).type(.titleMedium).padding(.top, 14)
                .onChange(of: date) { chosen = true }
            SwitchRow(title: tr("I know the year", "साल पता है"), text: tr("Shows how many years", "कितने साल हुए दिखेगा"), on: $year)
            BigButton(tr("Save", "सेव करें"), kind: .marigold, enabled: !clean.isEmpty && chosen) {
                let c = Calendar.gregorian.dateComponents([.year, .month, .day], from: date), k = kind == 0 ? "birthday" : "anniversary", y = year ? c.year : nil
                dismiss()
                store.act(tr("Saved", "सेव हो गया")) { try await Api.shared.call("POST", "/days", ["kind": k, "name": clean, "date": String(format: "%02d-%02d", c.month!, c.day!), "year": y]) }
            }
            .padding(.top, 10)
        }
    }
}
