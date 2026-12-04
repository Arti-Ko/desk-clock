import Foundation
import Security

/// Настройки в `~/Library/Application Support/DeskClock/config.json`. Файл можно править руками:
/// недостающие ключи берутся по умолчанию, при запуске файл переписывается целиком.
/// Ключ пары лежит здесь, а не в связке ключей: у программы ad-hoc подпись, и после каждой
/// пересборки связка спрашивала бы разрешение заново. Файл и папка доступны только владельцу.
struct Config: Equatable {
    var token: String
    /// Постоянный адрес этого Мака для телефона: по нему среди нескольких компьютеров в Bonjour
    /// телефон узнаёт свой.
    var id: String
    var port: UInt16
    var vpnName: String
    var vpnHost: String
    var vpnPort: UInt16
    var telegramBundles: [String]
    var notesFolder: String

    static var supportDirectory: URL {
        FileManager.default.homeDirectoryForCurrentUser.appending(path: "Library/Application Support/DeskClock")
    }

    static var fileURL: URL { supportDirectory.appending(path: "config.json") }

    var notesFolderURL: URL {
        URL(fileURLWithPath: (notesFolder as NSString).expandingTildeInPath, isDirectory: true)
    }

    static func make(from object: [String: Any], token fallback: () -> String) -> Config {
        Config(
            token: (object["token"] as? String).flatMap { $0.count >= 16 ? $0 : nil } ?? fallback(),
            id: (object["id"] as? String).flatMap { $0.count >= 8 ? $0 : nil } ?? String(generateToken().prefix(12)),
            port: (object["port"] as? NSNumber).map { UInt16(truncatingIfNeeded: $0.intValue) } ?? 47800,
            vpnName: object["vpnName"] as? String ?? "NL",
            vpnHost: object["vpnHost"] as? String ?? "5.253.59.224",
            vpnPort: (object["vpnPort"] as? NSNumber).map { UInt16(truncatingIfNeeded: $0.intValue) } ?? 443,
            telegramBundles: object["telegramBundles"] as? [String] ?? ["com.tdesktop.Telegram", "ru.keepcoder.Telegram"],
            notesFolder: object["notesFolder"] as? String ?? "~/Documents/Голосовые заметки"
        )
    }

    var jsonObject: [String: Any] {
        [
            "token": token, "id": id, "port": Int(port),
            "vpnName": vpnName, "vpnHost": vpnHost, "vpnPort": Int(vpnPort),
            "telegramBundles": telegramBundles, "notesFolder": notesFolder,
        ]
    }

    static func loadOrCreate() -> Config {
        let object = (try? Data(contentsOf: fileURL))
            .flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:]
        let config = make(from: object, token: generateToken)
        config.save()
        return config
    }

    func save() {
        let manager = FileManager.default
        try? manager.createDirectory(at: Self.supportDirectory, withIntermediateDirectories: true,
                                     attributes: [.posixPermissions: 0o700])
        guard let data = try? JSONSerialization.data(withJSONObject: jsonObject, options: [.prettyPrinted, .sortedKeys]) else { return }
        try? data.write(to: Self.fileURL, options: .atomic)
        try? manager.setAttributes([.posixPermissions: 0o600], ofItemAtPath: Self.fileURL.path)
    }

    /// 24 случайных байта в base64url — 32 символа, удобно вставлять в adb.
    static func generateToken() -> String {
        var bytes = [UInt8](repeating: 0, count: 24)
        let status = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        precondition(status == errSecSuccess, "нет источника случайности")
        return Data(bytes).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}
