import Foundation
import Security

/// The server said no. Network trouble stays a URLError.
struct ApiError: Error { let code: Int; let message: String }

/// The login, kept in the keychain of this phone only.
private enum Key {
    private static let query: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "family", kSecAttrAccount: "token"]
    static func read() -> String? {
        var out: AnyObject?
        guard SecItemCopyMatching(query.merging([kSecReturnData: true]) { a, _ in a } as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }
    static func write(_ s: String?) {
        SecItemDelete(query as CFDictionary)
        // Readable while the phone is locked too, so checking for news in the background works
        if let s { SecItemAdd(query.merging([kSecValueData: Data(s.utf8), kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]) { a, _ in a } as CFDictionary, nil) }
    }
}

@Observable final class Api: @unchecked Sendable {
    static let base = URL(string: familyServer)! // in Server.swift; copy ios/Server.example.swift there
    static let shared = Api()

    @MainActor private(set) var signedIn: Bool
    @ObservationIgnored private let lock = NSLock()
    @ObservationIgnored private var secret: String?
    @ObservationIgnored let session: URLSession
    /// The last list of family photos, so the app opens at once and also without internet.
    @ObservationIgnored private let saved = folder("family")

    private init() {
        // The keychain outlives the app; a fresh install starts signed out
        if !UserDefaults.standard.bool(forKey: "installed") { Key.write(nil); UserDefaults.standard.set(true, forKey: "installed") }
        secret = Key.read()
        signedIn = secret != nil
        let c = URLSessionConfiguration.default
        c.urlCache = nil; c.timeoutIntervalForRequest = 60; c.httpCookieStorage = nil; c.httpMaximumConnectionsPerHost = 6
        session = URLSession(configuration: c)
    }

    var token: String? { lock.withLock { secret } }
    @MainActor private func sign(_ t: String?) {
        lock.withLock { secret = t }
        Key.write(t)
        signedIn = t != nil
        if t == nil { for n in ["family", "media"] { try? FileManager.default.removeItem(at: saved.appendingPathComponent(n)) }; Images.shared.forget() }
    }

    func request(_ method: String, _ path: String) -> URLRequest {
        var r = URLRequest(url: URL(string: Self.base.absoluteString + path)!)
        r.httpMethod = method
        if let token { r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        return r
    }
    /// Throws what the server said when it was not a yes.
    func check(_ response: URLResponse, _ data: Data?, _ path: String) async throws {
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard !(200..<300).contains(code) else { return }
        if code == 401, path != "/join" { await sign(nil) }
        let said = data.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }?["error"] as? String
        throw ApiError(code: code, message: said ?? "Server error \(code)")
    }

    @discardableResult
    func call(_ method: String, _ path: String, _ json: [String: Any?]? = nil, raw: Data? = nil) async throws -> Data {
        var r = request(method, path)
        if let json {
            r.httpBody = try JSONSerialization.data(withJSONObject: json.mapValues { $0 ?? NSNull() })
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        } else if let raw { r.httpBody = raw; r.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type") }
        let (data, response) = try await session.data(for: r)
        try await check(response, data, path)
        return data
    }
    func get<T: Decodable>(_ path: String) async throws -> T { try JSONDecoder().decode(T.self, from: try await call("GET", path)) }

    func join(code: String, name: String) async throws {
        struct Answer: Decodable { let token: String }
        let d = try await call("POST", "/join", ["code": code, "name": name])
        prefs.newsSince = Int64(Date().timeIntervalSince1970 * 1000) // news starts now, not with everything ever sent
        await sign(try JSONDecoder().decode(Answer.self, from: d).token)
    }

    private func keep(_ name: String, _ d: Data) { if token != nil { try? d.write(to: saved.appendingPathComponent(name), options: .atomic) } }
    func remembered() -> (Family, [Item])? {
        guard let f = try? Data(contentsOf: saved.appendingPathComponent("family")), let m = try? Data(contentsOf: saved.appendingPathComponent("media")),
              let family = try? JSONDecoder().decode(FamilyRow.self, from: f), let rows = try? JSONDecoder().decode([MediaRow].self, from: m) else { return nil }
        return (family.family, rows.map(\.item))
    }
    func family() async throws -> Family {
        let d = try await call("GET", "/family")
        let f = try JSONDecoder().decode(FamilyRow.self, from: d).family
        keep("family", d)
        return f
    }
    /// Calls [onPage] with everything loaded so far, so the newest photos show at once.
    func media(trash: Bool, onPage: ([Item], _ last: Bool) async -> Void) async throws {
        var rows: [MediaRow] = [], items: [Item] = []
        var next: String?
        repeat {
            let q = [trash ? "trash=1" : nil, next.map { "before=\($0)" }].compactMap { $0 }.joined(separator: "&")
            let page: MediaPage = try await get("/media?" + q)
            rows += page.items; items += page.items.map(\.item)
            next = page.next
            await onPage(items, next == nil)
        } while next != nil
        if !trash, let d = try? JSONEncoder().encode(rows) { keep("media", d) }
    }
}

/// A folder of our own that is not backed up to iCloud: everything in it can be fetched again, or is private.
func folder(_ name: String) -> URL {
    var u = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent(name, isDirectory: true)
    try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
    var v = URLResourceValues(); v.isExcludedFromBackup = true
    try? u.setResourceValues(v)
    return u
}

func friendly(_ e: Error) -> String {
    if let e = e as? ApiError {
        switch e.code {
        case 401: return tr("This phone was signed out. Ask the admin for a new code.", "इस फ़ोन का लॉगिन बंद हो गया है। एडमिन से नया कोड लें।")
        case 403: return e.message.contains("Code") ? tr("That code is wrong or has expired.", "कोड ग़लत है या पुराना हो गया है।") : tr("Only the sender or the admin can do this.", "यह सिर्फ़ भेजने वाला या एडमिन कर सकता है।")
        case 507: return tr("Family storage is full.", "परिवार का स्टोरेज भर गया है।")
        default: return e.message
        }
    }
    if e is URLError { return tr("No internet connection. Try again.", "इंटरनेट नहीं चल रहा। फिर कोशिश करें।") }
    return tr("Something went wrong. Try again.", "कुछ गड़बड़ हुई। फिर कोशिश करें।")
}
