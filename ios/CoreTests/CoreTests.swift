import XCTest
@testable import Core

final class CoreTests: XCTestCase {
    private var india: Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 19800)!; return c }
    private func on(_ y: Int, _ m: Int, _ d: Int) -> Date { india.date(from: DateComponents(year: y, month: m, day: d, hour: 10))! }

    func testRowsFillTheWidth() {
        let a = [1.5, 0.75, 1, 1.78, 0.6, 1.33, 1, 1, 2, 0.75]
        let rows = justify(a, width: 366, target: 128, gap: 5)
        XCTAssertEqual(rows.first?.from, 0); XCTAssertEqual(rows.last?.until, a.count)
        for (r, next) in zip(rows, rows.dropFirst()) { XCTAssertEqual(r.until, next.from) }
        for r in rows.dropLast() { XCTAssertEqual(a[r.from..<r.until].reduce(0, +) * r.height + 5 * Double(r.until - r.from - 1), 366, accuracy: 0.01) }
    }

    func testDays() {
        let leap = Day(id: "a", birthday: true, name: "A", date: "02-29", year: 2000, ownerId: "x")
        XCTAssertEqual(india.component(.day, from: leap.next(on(2027, 1, 1), india)), 28)
        XCTAssertEqual(india.component(.day, from: leap.next(on(2028, 1, 1), india)), 29)
        XCTAssertEqual(leap.left(on(2027, 2, 28), india), 0)
        let gone = Day(id: "b", birthday: true, name: "B", date: "01-02", year: nil, ownerId: "x")
        XCTAssertEqual(gone.left(on(2026, 12, 27), india), 6)
    }

    func testWords() {
        XCTAssertTrue(matches("img_1.jpg goa beach 5 december dec 2025 friday", "dec 2025 goa"))
        XCTAssertFalse(matches("img_1.jpg goa 5 december dec 2025", "delhi"))
        XCTAssertEqual(clock(65_000), "1:05"); XCTAssertEqual(clock(3_725_000), "1:02:05")
        XCTAssertTrue(badYear("19", now: 2026)); XCTAssertFalse(badYear("", now: 2026)); XCTAssertFalse(badYear("1956", now: 2026))
    }

    func testServerAnswers() throws {
        let f = try JSONDecoder().decode(FamilyRow.self, from: Data(#"{"me":"m1","members":[{"id":"m1","name":"A","is_admin":1,"active":1,"photo":null}],"albums":[{"id":"a","name":"Goa","owner_id":null}],"used":12,"limit":9500000000,"days":[{"id":"d","kind":"birthday","name":"A","date":"02-29","year":null,"owner_id":"m1"}],"tree":[]}"#.utf8)).family
        XCTAssertTrue(f.isAdmin); XCTAssertEqual(f.limit, 9_500_000_000)
        let p = try JSONDecoder().decode(MediaPage.self, from: Data(#"{"items":[{"id":"x","owner_id":"m1","album_id":null,"sha256":"0","name":"a.heic","mime":"image/heic","size":5,"width":3,"height":4,"duration":0,"taken_at":-5,"viewers":"[\"m2\"]","likes":2,"comments":0,"liked":1}],"next":null}"#.utf8))
        XCTAssertEqual(p.items[0].item.viewers, ["m2"]); XCTAssertTrue(p.items[0].item.liked)
    }

    // MARK: Family tree

    private func r(_ id: String, _ p1: String? = nil, _ p2: String? = nil, with: String? = nil, born: Int? = nil) -> Relative { Relative(id: id, name: id, born: born, parent1: p1, parent2: p2, partner: with) }
    func testTree() {
        let all = [r("gf", with: "gm", born: 1940), r("gm", with: "gf"), r("dad", "gf", "gm", with: "mum", born: 1965), r("mum", "nf", "nm", with: "dad"), r("nf", with: "nm"), r("nm", with: "nf"),
                   r("aunt", "gf", "gm", born: 1968), r("me", "dad", "mum", born: 1995), r("sis", "dad", "mum", born: 1998)]
        let g = grove(all)
        XCTAssertEqual(g.spots.count, all.count)
        XCTAssertEqual(g.spots["gf"]!.row, 0); XCTAssertEqual(g.spots["mum"]!.row, 1); XCTAssertEqual(g.spots["me"]!.row, 2)
        XCTAssertEqual(abs(g.spots["dad"]!.x - g.spots["mum"]!.x), 1.12, accuracy: 0.001)
        let places = Array(g.spots.values)
        for i in places.indices { for j in 0..<i where places[i].row == places[j].row { XCTAssertGreaterThan(abs(places[i].x - places[j].x), 1) } }
        XCTAssertEqual(g.stems.count, 2)
        XCTAssertEqual(grove([r("one")]).spots["one"]?.row, 0)
        XCTAssertTrue(grove([]).spots.isEmpty)
    }
    func testBigTreeIsQuick() {
        var all = [r("p0")]
        for i in 1..<150 { all.append(r("p\(i)", "p\((i - 1) / 3)")) }
        let began = Date(); XCTAssertEqual(grove(all).spots.count, 150)
        XCTAssertLessThan(Date().timeIntervalSince(began), 20)
    }

    // MARK: Where it was taken

    private func temp(_ d: Data) throws -> URL { let u = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString); try d.write(to: u); return u }
    func testPhotoLosesItsPlace() throws {
        for little in [true, false] {
            func n(_ v: Int, _ size: Int) -> [UInt8] { let b = (0..<size).map { UInt8(v >> (8 * $0) & 255) }; return little ? b : b.reversed() }
            func e(_ tag: Int, _ kind: Int, _ count: Int, _ v: Int) -> [UInt8] { n(tag, 2) + n(kind, 2) + n(count, 4) + n(v, 4) }
            // Offsets from the start of the TIFF part
            var t: [UInt8] = Array((little ? "II" : "MM").utf8) + n(42, 2) + n(8, 4)
            t += n(2, 2) + e(0x8769, 4, 1, 38) + e(0x8825, 4, 1, 90) + n(0, 4)      // 8..38
            t += n(2, 2) + e(0x9003, 2, 20, 68) + e(0x9011, 2, 7, 120) + n(0, 4)    // 38..68
            t += Array("2024:05:12 18:03:22\0".utf8) + [0, 0]                       // 68..90
            t += n(1, 2) + e(2, 5, 3, 130) + n(0, 4) + [UInt8](repeating: 0, count: 12) // 90..120
            t += Array("+05:30\0".utf8) + [0, 0, 0]                                 // 120..130
            t += [UInt8](repeating: 200, count: 24)                                  // the place itself
            let file = Array("junk Exif".utf8) + [0, 0] + t + Array("picture".utf8)
            let u = try temp(Data(file)); defer { try? FileManager.default.removeItem(at: u) }
            let c = try clean(u, video: false, zone: TimeZone(secondsFromGMT: 0)!)
            let after = [UInt8](try Data(contentsOf: u))
            XCTAssertTrue(c.changed); XCTAssertEqual(after.count, file.count); XCTAssertFalse(after.contains(200))
            XCTAssertTrue(after.suffix(7).elementsEqual("picture".utf8))
            XCTAssertEqual(c.taken?.timeIntervalSince1970, 1_715_517_202)
        }
    }
    func testVideoLosesItsPlace() throws {
        let words = "\0\0mvhd\0\0\0\0\0\0\0\0\0\0\0\0\0\0 +28.6139+077.2090+216.000/ 2024-05-12T18:03:22+0530 end of the header"
        func atom(_ name: String, _ body: [UInt8]) -> [UInt8] { let n = body.count + 8; return [UInt8(n >> 24 & 255), UInt8(n >> 16 & 255), UInt8(n >> 8 & 255), UInt8(n & 255)] + Array(name.utf8) + body }
        let file = atom("ftyp", Array("qt  ".utf8)) + atom("mdat", Array("+11.1111+022.2222 is picture here".utf8)) + atom("moov", Array(words.utf8))
        let u = try temp(Data(file)); defer { try? FileManager.default.removeItem(at: u) }
        let c = try clean(u, video: true)
        let after = String(decoding: try Data(contentsOf: u), as: UTF8.self)
        XCTAssertEqual(after.utf8.count, file.count); XCTAssertTrue(c.changed)
        XCTAssertTrue(after.contains("+00.0000+000.0000")); XCTAssertTrue(after.contains("+11.1111+022.2222"), "only the header is touched")
        XCTAssertEqual(c.taken?.timeIntervalSince1970, 1_715_517_202)
    }
    func testOddFilesAreLeftAlone() throws {
        for (d, v) in [(Data(), false), (Data("Exif\0\0II*\0".utf8), false), (Data("Exif\0\0II*\0\u{8}\0\0\0\u{7f}\u{7f}zzzz".utf8), false), (Data("not a video at all".utf8), true), (Data(), true)] {
            let u = try temp(d); defer { try? FileManager.default.removeItem(at: u) }
            XCTAssertFalse(try clean(u, video: v).changed); XCTAssertEqual(try Data(contentsOf: u), d)
        }
    }
}
