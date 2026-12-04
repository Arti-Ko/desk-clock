import Foundation

/// Команды музыке — так их называет телефон и так их понимает media-control.
enum MediaCommand: String {
    case toggle
    case next
    case prev

    var toolArgument: String {
        switch self {
        case .toggle: "toggle-play-pause"
        case .next: "next-track"
        case .prev: "previous-track"
        }
    }
}

/// Голосовая заметка: заголовок приходит текстом, звук — следующим двоичным кадром.
struct NoteHeader: Equatable {
    let id: String
    let created: Date
    let seconds: Double
    let size: Int
}

/// Сообщения с телефона (docs/protocol.md). Всё, что не разобралось, игнорируется.
enum PhoneMessage: Equatable {
    case hello(token: String, device: String, app: String, gifSHA: String?)
    /// Телефон без ключа просит пару; `code` — четыре цифры, которые он показывает у себя на экране.
    case pair(device: String, code: String, app: String)
    case claude(id: String, choice: String)
    case media(MediaCommand)
    case note(NoteHeader)

    static let maxNoteBytes = 25 * 1024 * 1024

    static func parse(_ data: Data) -> PhoneMessage? {
        guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = object["t"] as? String else { return nil }
        switch type {
        case "hello":
            guard let token = object["token"] as? String else { return nil }
            return .hello(
                token: token,
                device: object["device"] as? String ?? "Телефон",
                app: object["app"] as? String ?? "",
                gifSHA: object["gif"] as? String
            )
        case "pair":
            guard let code = object["code"] as? String, code.count == 4, code.allSatisfy({ ("0"..."9").contains($0) }) else { return nil }
            let device = (object["device"] as? String).map { String($0.prefix(64)) } ?? "Телефон"
            return .pair(device: device.isEmpty ? "Телефон" : device, code: code, app: object["app"] as? String ?? "")
        case "claude":
            guard let id = object["id"] as? String, let choice = object["choice"] as? String,
                  choice == "allow" || choice == "deny" else { return nil }
            return .claude(id: id, choice: choice)
        case "media":
            guard let raw = object["cmd"] as? String, let command = MediaCommand(rawValue: raw) else { return nil }
            return .media(command)
        case "note":
            guard let id = object["id"] as? String, UUID(uuidString: id) != nil,
                  let size = (object["size"] as? NSNumber)?.intValue, (1...maxNoteBytes).contains(size) else { return nil }
            let created = (object["created"] as? NSNumber).map { Date(timeIntervalSince1970: $0.doubleValue / 1000) } ?? .now
            let seconds = (object["seconds"] as? NSNumber)?.doubleValue ?? 0
            return .note(NoteHeader(id: id, created: created, seconds: seconds, size: size))
        default:
            return nil
        }
    }

    /// Сравнение ключа без раннего выхода: время ответа не подсказывает, сколько символов совпало.
    static func tokensMatch(_ given: String, _ expected: String) -> Bool {
        let lhs = Array(given.utf8)
        let rhs = Array(expected.utf8)
        guard lhs.count == rhs.count, !rhs.isEmpty else { return false }
        return zip(lhs, rhs).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0
    }
}

/// Сообщения на телефон.
enum MacMessage {
    static let denied = encode(["t": "denied"])

    static func welcome(mac: String, server: String, id: String) -> Data {
        encode(["t": "welcome", "mac": mac, "server": server, "id": id, "os": "mac"])
    }

    /// Пара подтверждена на Маке: телефон запоминает ключ и с этого же соединения работает как обычно.
    static func paired(token: String, id: String, mac: String) -> Data {
        encode(["t": "paired", "token": token, "id": id, "mac": mac, "os": "mac"])
    }

    static func result(id: String, ok: Bool) -> Data {
        encode(["t": "result", "id": id, "ok": ok])
    }

    static func noteSaved(id: String, text: String?) -> Data {
        encode(["t": "noteSaved", "id": id, "text": text ?? NSNull()])
    }

    static func gif(_ info: GifInfo?, size: Int) -> Data {
        guard let info else { return encode(["t": "gif", "sha": NSNull()]) }
        return encode(["t": "gif", "sha": info.sha, "name": info.name, "size": size])
    }

    static func state(_ state: ClockState, now: Date) -> Data {
        encode([
            "t": "state",
            "at": ms(now),
            "claude": claude(state.claude),
            "music": state.music.map(music) ?? NSNull(),
            "event": state.event.map { ["title": $0.title, "start": ms($0.start), "end": ms($0.end)] } ?? NSNull(),
            "reminders": state.reminders ?? NSNull(),
            "vpn": state.vpn.map { ["name": $0.name, "ms": $0.ms ?? NSNull()] as [String: Any] } ?? NSNull(),
            "telegram": state.telegram ?? NSNull(),
            "gif": state.gif.map { ["sha": $0.sha, "name": $0.name] } ?? NSNull(),
        ])
    }

    static func ms(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000).rounded())
    }

    private static func claude(_ status: ClaudeStatus) -> [String: Any] {
        var object: [String: Any] = ["state": status.state.rawValue]
        if let project = status.project { object["project"] = project }
        if let since = status.since { object["since"] = ms(since) }
        if let message = status.message { object["message"] = message }
        if let request = status.request {
            object["request"] = [
                "id": request.id, "kind": request.kind, "tool": request.tool,
                "title": request.title, "detail": request.detail, "canAnswer": request.canAnswer,
            ] as [String: Any]
        }
        return object
    }

    private static func music(_ music: Music) -> [String: Any] {
        [
            "title": music.title, "artist": music.artist, "app": music.app ?? NSNull(),
            "playing": music.playing, "elapsed": music.elapsed,
            "duration": music.duration ?? NSNull(), "at": ms(music.at),
        ]
    }

    private static func encode(_ object: [String: Any]) -> Data {
        (try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])) ?? Data()
    }
}
