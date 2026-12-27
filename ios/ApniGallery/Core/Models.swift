import Foundation

/// One photo or video, on the phone or in the family space.
struct Item: Identifiable, Hashable {
    enum Home: Hashable { case phone, family, file(URL) }
    var id: String
    var home: Home
    var name: String
    var mime: String
    var size: Int64 = 0
    var width = 0
    var height = 0
    /// Milliseconds.
    var duration: Int64 = 0
    /// Milliseconds since 1970, as on the server.
    var taken: Int64
    var albumId: String?
    var albumName: String?
    var ownerId: String?
    var favourite = false
    var likes = 0
    var comments = 0
    var liked = false
    /// Chosen people besides the sender; nil means the whole family.
    var viewers: [String]?

    var isVideo: Bool { mime.hasPrefix("video/") }
    var isFamily: Bool { home == .family }
    /// Kept as a file by this app: in the private folder, or waiting to be sent.
    var file: URL? { if case .file(let u) = home { return u } else { return nil } }
    var isPrivate: Bool { id.hasPrefix("private:") }
    var date: Date { Date(timeIntervalSince1970: Double(taken) / 1000) }
    var aspect: Double { width > 0 && height > 0 ? Double(width) / Double(height) : 1 }
}

struct Member: Identifiable, Hashable {
    var id: String
    var name: String
    var admin = false
    var active = true
    /// Version of their picture; 0 = none.
    var photo: Int64 = 0
    /// People in the family tree have ids starting with "t:".
    var path: String { id.hasPrefix("t:") ? "/tree/\(id.dropFirst(2))/photo" : "/members/\(id)/photo" }
}

struct Album: Identifiable, Hashable { var id: String; var name: String; var ownerId: String? }

/// Birthday or anniversary. [date] is MM-DD; the year is often not known.
struct Day: Identifiable, Hashable { var id: String; var birthday: Bool; var name: String; var date: String; var year: Int?; var ownerId: String }

/// Someone in the family tree, with or without a phone of their own.
struct Relative: Identifiable, Hashable {
    var id: String
    var name: String
    var born: Int?
    var died: Int?
    var memberId: String?
    var parent1: String?
    var parent2: String?
    var partner: String?
    var photo: Int64 = 0
    var ownerId = ""
    var parents: [String] { [parent1, parent2].compactMap { $0 } }
    func asMember(_ f: Family?) -> Member { f?.members.first { $0.id == memberId } ?? Member(id: "t:" + id, name: name, active: true, photo: photo) }
}

struct Family {
    var me: String
    var members: [Member]
    var albums: [Album]
    var used: Int64
    var limit: Int64
    var days: [Day] = []
    var tree: [Relative] = []
    var isAdmin: Bool { members.contains { $0.id == me && $0.admin } }
    func member(_ id: String?) -> Member? { members.first { $0.id == id } }
}

// MARK: - What the server sends

/// A page of GET /media. Kept as it came, so the last list can be read back without internet.
struct MediaRow: Codable {
    var id: String, owner_id: String, album_id: String?, name: String, mime: String
    var size: Int64, width: Int, height: Int, duration: Int64, taken_at: Int64
    var viewers: String?, likes: Int?, comments: Int?, liked: Int?

    var item: Item {
        Item(id: id, home: .family, name: name, mime: mime, size: size, width: width, height: height, duration: duration, taken: taken_at, albumId: album_id, ownerId: owner_id,
             likes: likes ?? 0, comments: comments ?? 0, liked: liked == 1, viewers: viewers.flatMap { try? JSONDecoder().decode([String].self, from: Data($0.utf8)) })
    }
}
struct MediaPage: Codable { var items: [MediaRow]; var next: String? }

struct FamilyRow: Codable {
    struct M: Codable { var id: String, name: String, is_admin: Int, active: Int, photo: Int64? }
    struct A: Codable { var id: String, name: String, owner_id: String? }
    struct D: Codable { var id: String, kind: String, name: String, date: String, year: Int?, owner_id: String }
    struct R: Codable { var id: String, name: String, born: Int?, died: Int?, member_id: String?, parent1: String?, parent2: String?, partner: String?, photo: Int64?, owner_id: String }
    var me: String, members: [M], albums: [A], used: Int64, limit: Double, days: [D], tree: [R]?

    var family: Family {
        Family(me: me, members: members.map { Member(id: $0.id, name: $0.name, admin: $0.is_admin == 1, active: $0.active == 1, photo: $0.photo ?? 0) },
               albums: albums.map { Album(id: $0.id, name: $0.name, ownerId: $0.owner_id) }, used: used, limit: Int64(limit),
               days: days.map { Day(id: $0.id, birthday: $0.kind == "birthday", name: $0.name, date: $0.date, year: $0.year, ownerId: $0.owner_id) },
               tree: (tree ?? []).map { Relative(id: $0.id, name: $0.name, born: $0.born, died: $0.died, memberId: $0.member_id, parent1: $0.parent1, parent2: $0.parent2, partner: $0.partner, photo: $0.photo ?? 0, ownerId: $0.owner_id) })
    }
}
struct Talk: Codable {
    struct Line: Codable, Identifiable { var id: String, member_id: String, text: String, voice: Int64?, created_at: Int64 }
    var likes: [String]
    var comments: [Line]
}
struct NewsRow: Codable {
    struct U: Codable { var member_id: String, n: Int }
    struct C: Codable { var media_id: String, member_id: String, text: String, voice: Int64? }
    struct L: Codable { var media_id: String, member_id: String, n: Int }
    var now: Int64, uploads: [U], comments: [C], likes: [L]
}
struct UploadStart: Codable { var id: String, complete: Bool, part_size: Int, done: [Int] }
