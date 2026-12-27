import Foundation

// Takes out where a photo or video was taken before it is sent. The same as server/public/photo.js, byte for byte:
// the length does not change, and a file already sent from the web page is recognised as the same one.

struct Cleaned { var changed = false; var taken: Date? }

/// Cleans the file in place. A file we don't understand is left alone.
func clean(_ url: URL, video: Bool, zone: TimeZone = .current) throws -> Cleaned {
    video ? try cleanVideo(url, zone) : try cleanPhoto(url, zone)
}

private struct Short: Error {}

private struct Bytes {
    var b: [UInt8]; let from: Int; let little: Bool
    func u8(_ i: Int) throws -> Int { let k = from + i; guard i >= 0, k < b.count else { throw Short() }; return Int(b[k]) }
    func u16(_ i: Int) throws -> Int { let x = try u8(i), y = try u8(i + 1); return little ? y << 8 | x : x << 8 | y }
    func u32(_ i: Int) throws -> Int { let x = try u16(i), y = try u16(i + 2); return little ? y << 16 | x : x << 16 | y }
    mutating func zero(_ at: Int, _ n: Int) { let a = from + at, z = min(b.count, a + n); if a >= 0, a < z { for i in a..<z { b[i] = 0 } } }
    func text(_ at: Int, _ n: Int) -> String {
        let a = from + at, z = min(b.count, a + n); guard a >= 0, a < z else { return "" }
        return String(decoding: b[a..<z].prefix { $0 != 0 }, as: UTF8.self)
    }
}
private struct Entry { let e: Int, tag: Int, size: Int, at: Int }

private func cleanPhoto(_ url: URL, _ zone: TimeZone) throws -> Cleaned {
    var b = [UInt8](try Data(contentsOf: url))
    var out = Cleaned()
    // JPEG and HEIC both keep the details behind this mark, HEIC anywhere in the file
    let mark: [UInt8] = [0x45, 0x78, 0x69, 0x66, 0, 0]
    var i = 0
    while i + 14 < b.count {
        guard b[i] == 0x45, b[i + 1] == 0x78, b[i + 2] == 0x69, b[i + 3] == 0x66, b[i + 4] == 0, b[i + 5] == 0 else { i += 1; continue }
        let at = i + mark.count
        i += 1
        let little = b[at] == 0x49 && b[at + 1] == 0x49
        guard little || (b[at] == 0x4D && b[at + 1] == 0x4D) else { continue }
        var t = Bytes(b: b, from: at, little: little)
        do {
            let (taken, changed) = try details(&t, zone)
            if out.taken == nil { out.taken = taken }
            if changed { b = t.b; out.changed = true }
        } catch is Short {} // cut short or damaged
    }
    if out.changed { try Data(b).write(to: url, options: .atomic) }
    return out
}

private func details(_ t: inout Bytes, _ zone: TimeZone) throws -> (Date?, Bool) {
    let sizes = [0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8]
    func list(_ t: Bytes, _ at: Int) throws -> [Entry] {
        try (0..<(try t.u16(at))).map { i in
            let e = at + 2 + 12 * i, kind = try t.u16(e + 2)
            let size = (kind < sizes.count ? sizes[kind] : 1) * (try t.u32(e + 4))
            return Entry(e: e, tag: try t.u16(e), size: size, at: size > 4 ? try t.u32(e + 8) : e + 8)
        }
    }
    let first = try list(t, try t.u32(4))
    func words(_ l: [Entry], _ tag: Int) -> String? { l.first { $0.tag == tag }.map { t.text($0.at, $0.size) } }
    let exif = try first.first { $0.tag == 0x8769 }.map { try list(t, try t.u32($0.e + 8)) } ?? []
    let taken = when(words(exif, 0x9003) ?? words(first, 0x0132) ?? "", words(exif, 0x9011), zone)
    guard let place = first.first(where: { $0.tag == 0x8825 }) else { return (taken, false) }
    let at = try t.u32(place.e + 8)
    for x in try list(t, at) { t.zero(x.at, x.size); t.zero(x.e, 12) }
    t.zero(at, 2)
    return (taken, true)
}

/// "2024:05:12 18:03:22", with "+05:30" when the camera wrote it.
private func when(_ s: String, _ offset: String?, _ zone: TimeZone) -> Date? {
    let n = s.split(whereSeparator: { !$0.isNumber }).compactMap { Int($0) }
    guard n.count >= 6, n[0] > 1800, (1...12).contains(n[1]), (1...31).contains(n[2]) else { return nil }
    var c = Calendar(identifier: .gregorian)
    c.timeZone = offset.flatMap(zoneOf) ?? zone
    return c.date(from: DateComponents(year: n[0], month: n[1], day: n[2], hour: n[3], minute: n[4], second: n[5]))
}
private func zoneOf(_ s: String) -> TimeZone? {
    let d = s.filter(\.isNumber)
    guard d.count == 4, let n = Int(d), let sign = s.first, sign == "+" || sign == "-" else { return nil }
    return TimeZone(secondsFromGMT: (sign == "-" ? -1 : 1) * (n / 100 * 3600 + n % 100 * 60))
}

private func cleanVideo(_ url: URL, _ zone: TimeZone) throws -> Cleaned {
    let f = try FileHandle(forUpdating: url)
    defer { try? f.close() }
    let end = try f.seekToEnd()
    var at: UInt64 = 0
    while at + 8 <= end {
        try f.seek(toOffset: at)
        let h = [UInt8](try f.read(upToCount: 16) ?? Data())
        guard h.count >= 8 else { break }
        func big(_ a: Int, _ n: Int) -> UInt64 { h[a..<(a + n)].reduce(0) { $0 << 8 | UInt64($1) } }
        var size = big(0, 4)
        if size == 1, h.count == 16 { size = big(8, 8) } else if size == 0 { size = end - at }
        guard size >= 8, size <= end - at else { break } // not a video file we know
        if h[4...7].elementsEqual("moov".utf8), size < 100_000_000 {
            try f.seek(toOffset: at)
            var b = [UInt8](try f.read(upToCount: Int(size)) ?? Data())
            let out = blank(&b, zone)
            if out.changed { try f.seek(toOffset: at); try f.write(contentsOf: Data(b)) }
            return out
        }
        at += size
    }
    return Cleaned()
}

/// Turns the digits of every "+28.6139+077.2090" into zeros, and reads when it was filmed.
private func blank(_ b: inout [UInt8], _ zone: TimeZone) -> Cleaned {
    var out = Cleaned()
    func digit(_ i: Int) -> Bool { i < b.count && b[i] >= 48 && b[i] <= 57 }
    func sign(_ i: Int) -> Bool { i < b.count && (b[i] == 43 || b[i] == 45) }
    /// One signed number with [whole] digits and at least two after the point; where it ends, or nil.
    func number(_ i: Int, _ whole: Int) -> Int? {
        guard sign(i), (1...whole).allSatisfy({ digit(i + $0) }), i + whole + 1 < b.count, b[i + whole + 1] == 46 else { return nil }
        var k = i + whole + 2; let start = k
        while digit(k) { k += 1 }
        return k - start >= 2 ? k : nil
    }
    var i = 0
    while i < b.count {
        guard sign(i), let mid = number(i, 2), let to = number(mid, 3) else { i += 1; continue }
        for k in i..<to where digit(k) { b[k] = 48 }
        out.changed = true
        i = to
    }
    // "2024-05-12T18:03:22+0530", which iPhones write; otherwise the header's own clock
    let shape = Array("dddd-dd-ddTdd:dd:ddsdd".utf8)
    var k = 0
    while k + shape.count + 2 < b.count {
        let ok = shape.indices.allSatisfy { j in shape[j] == 100 ? digit(k + j) : shape[j] == 115 ? sign(k + j) : b[k + j] == shape[j] }
        if ok {
            let colon = b[k + 22] == 58 ? 1 : 0
            if digit(k + 22 + colon), digit(k + 23 + colon) {
                let day = String(decoding: b[k..<(k + 19)], as: UTF8.self)
                out.taken = when(day, String(decoding: b[(k + 19)..<(k + 22)] + b[(k + 22 + colon)...(k + 23 + colon)], as: UTF8.self), zone)
                return out
            }
        }
        k += 1
    }
    let name = Array("mvhd".utf8)
    if b.count > 24, let at = (0..<(b.count - 20)).first(where: { b[$0] == name[0] && b[$0 + 1] == name[1] && b[$0 + 2] == name[2] && b[$0 + 3] == name[3] }) {
        let long = b[at + 4] == 1
        let since1904 = b[(at + 8)..<(at + (long ? 16 : 12))].reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        if since1904 > 2_082_844_800 { out.taken = Date(timeIntervalSince1970: Double(since1904 - 2_082_844_800)) }
    }
    return out
}
