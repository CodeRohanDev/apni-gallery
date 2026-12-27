import BackgroundTasks
import Foundation
import UserNotifications

/// Tells about new family photos, comments and birthdays.
/// ponytail: iOS wakes the app when it likes, often hours apart. Instant news needs Apple's push, which needs a paid developer account ($99 a year);
/// the server already rings phones through Firebase, so then only the Firebase iOS library and its key are missing.
enum News {
    static let task = "com.apnigallery.app.news"

    static func plan() {
        guard prefs.notify else { return }
        let r = BGAppRefreshTaskRequest(identifier: task)
        r.earliestBeginDate = Date(timeIntervalSinceNow: 30 * 60)
        try? BGTaskScheduler.shared.submit(r)
    }
    static func ask() async { _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) }

    private struct Line { let id: String, text: String; var photo: String? = nil }
    @MainActor private static var looking = false // two at once must not show the same news twice

    @MainActor static func check(quiet: Bool = false) async {
        guard Api.shared.signedIn, !looking else { return }
        looking = true; defer { looking = false }
        let since = prefs.newsSince
        guard since > 0 else { prefs.newsSince = Int64(Date().timeIntervalSince1970 * 1000); return } // just joined: no flood of old news
        guard let n: NewsRow = try? await Api.shared.get("/news?since=\(since)") else { return }
        let today = Date(), key = format(today, "yyyy-MM-dd")
        let morning = prefs.daySeen != key && Calendar.current.component(.hour, from: today) >= 7
        var lines: [Line] = []
        if prefs.notify, !quiet || morning, !n.uploads.isEmpty || !n.comments.isEmpty || !n.likes.isEmpty || morning {
            guard let f = try? await Api.shared.family() else { return }
            if !quiet { // with the app open they see it themselves
                for u in n.uploads { let w = f.name(u.member_id); lines.append(Line(id: "up" + u.member_id, text: tr("\(w) sent \(u.n) new \(u.n == 1 ? "photo or video" : "photos and videos")", "\(w) ने \(u.n) नई फ़ोटो/वीडियो भेजीं"))) }
                for c in n.comments.reversed() { let w = f.name(c.member_id); lines.append(Line(id: UUID().uuidString, text: c.voice == nil ? "\(w): \(c.text)" : tr("\(w) sent a voice comment", "\(w) ने बोलकर टिप्पणी भेजी"), photo: c.media_id)) }
                for l in n.likes { let w = f.name(l.member_id); lines.append(Line(id: "like" + l.media_id, text: l.n == 1 ? tr("\(w) liked your photo", "\(w) को आपकी फ़ोटो पसंद आई") : tr("\(l.n) people liked your photo", "\(l.n) लोगों को आपकी फ़ोटो पसंद आई"), photo: l.media_id)) }
            }
            if morning {
                for d in f.days where d.left(today) == 0 { lines.append(Line(id: d.id, text: d.greeting(today))) }
                prefs.daySeen = key
            }
        }
        prefs.newsSince = n.now // server clock, so nothing is missed or repeated
        for l in lines {
            let c = UNMutableNotificationContent()
            c.title = "Apni Gallery"; c.body = l.text; c.sound = .default
            c.userInfo = ["photo": l.photo ?? ""]
            try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: l.id, content: c, trigger: nil))
        }
    }
}

extension Family { func name(_ id: String?) -> String { id == me ? tr("You", "आप") : member(id)?.name ?? "?" } }
extension Day {
    func greeting(_ today: Date) -> String {
        let n = year.map { Calendar.gregorian.component(.year, from: today) - $0 }.flatMap { $0 > 0 ? $0 : nil }
        return birthday ? tr("It's \(name)'s birthday today" + (n.map { ", turning \($0)" } ?? ""), "आज \(name) का जन्मदिन है" + (n.map { ", \($0) साल पूरे" } ?? ""))
            : tr("It's \(name)'s anniversary today" + (n.map { ", \($0) \($0 == 1 ? "year" : "years")" } ?? ""), "आज \(name) की सालगिरह है" + (n.map { ", \($0) साल" } ?? ""))
    }
}
