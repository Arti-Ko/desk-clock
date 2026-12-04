import Darwin
import Foundation

/// Claude Code глазами Nod: раз в секунду забирает `GET /mirror` с его unix-сокета
/// и передаёт ответ с часов в `POST /resolve`. Без Nod — состояние «offline».
@MainActor
final class NodMirror {
    /// «Работает» без новых событий дольше этого — скорее всего, окно бросили посреди хода.
    static let workingFreshness: TimeInterval = 15 * 60
    /// «Готово» показываем полчаса, потом часы считают Claude свободным.
    static let doneFreshness: TimeInterval = 30 * 60

    static var socketPath: String {
        FileManager.default.homeDirectoryForCurrentUser
            .appending(path: "Library/Application Support/Nod/nod.sock").path
    }

    var onStatus: ((ClaudeStatus) -> Void)?
    private(set) var isReachable = false

    private var timer: Timer?
    private var inFlight = false
    /// Один поток на все запросы к Nod: ответ с часов не обгонит опрос и наоборот.
    private let queue = DispatchQueue(label: "org.sleepycoffee.deskclock.nod")

    func start() {
        poll()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.poll() }
        }
    }

    func answer(id: String, choice: String, completion: @escaping (Bool) -> Void) {
        let body = (try? JSONSerialization.data(withJSONObject: ["id": id, "choice": choice])) ?? Data()
        let path = Self.socketPath
        queue.async { [weak self] in
            let response = UnixHTTP.request(socket: path, method: "POST", target: "/resolve", payload: body)
            let object = response.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }
            let ok = object?["ok"] as? Bool ?? false
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    completion(ok)
                    self?.poll()
                }
            }
        }
    }

    private func poll() {
        guard !inFlight else { return }
        inFlight = true
        let path = Self.socketPath
        queue.async { [weak self] in
            let data = UnixHTTP.request(socket: path, method: "GET", target: "/mirror")
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard let self else { return }
                    self.inFlight = false
                    let status = Self.status(from: data, now: .now)
                    self.isReachable = status.state != .offline
                    self.onStatus?(status)
                }
            }
        }
    }

    /// Снимок Nod → одно состояние для часов: сначала ждущий запрос, потом свежая сессия.
    static func status(from data: Data?, now: Date) -> ClaudeStatus {
        guard let data, let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              object["version"] != nil else { return .offline }

        if let first = (object["pending"] as? [[String: Any]])?.first, let id = first["id"] as? String {
            let request = ClaudeStatus.Request(
                id: id,
                kind: first["kind"] as? String ?? "permission",
                tool: first["tool"] as? String ?? "",
                title: first["title"] as? String ?? "Claude ждёт ответа",
                detail: first["detail"] as? String ?? "",
                canAnswer: first["canAnswer"] as? Bool ?? false
            )
            return ClaudeStatus(state: .waiting, project: first["project"] as? String,
                                since: date(first["since"]), request: request)
        }

        guard let latest = (object["sessions"] as? [[String: Any]])?.first,
              let updated = date(latest["updated"]) else { return .idle }
        let age = now.timeIntervalSince(updated)
        let project = latest["project"] as? String
        switch latest["state"] as? String {
        case "working" where age < workingFreshness:
            return ClaudeStatus(state: .working, project: project, since: date(latest["since"]))
        case "done" where age < doneFreshness:
            return ClaudeStatus(state: .done, project: project, since: updated, message: latest["message"] as? String)
        default:
            return ClaudeStatus(state: .idle, project: project)
        }
    }

    private static func date(_ value: Any?) -> Date? {
        (value as? NSNumber).map { Date(timeIntervalSince1970: $0.doubleValue) }
    }
}

/// HTTP поверх unix-сокета в одну сторону: запрос — ответ — сервер закрывает соединение (так работает Nod).
enum UnixHTTP {
    private static let maxResponseBytes = 4 * 1024 * 1024

    static func request(socket path: String, method: String, target: String,
                        payload: Data = Data(), timeoutSeconds: Int = 2) -> Data? {
        var address = sockaddr_un()
        address.sun_family = sa_family_t(AF_UNIX)
        address.sun_len = UInt8(MemoryLayout<sockaddr_un>.size)
        let bytes = Array(path.utf8)
        guard bytes.count < MemoryLayout.size(ofValue: address.sun_path) else { return nil }
        withUnsafeMutableBytes(of: &address.sun_path) { raw in
            raw.copyBytes(from: bytes)
            raw[bytes.count] = 0
        }

        let fd = socket(AF_UNIX, SOCK_STREAM, 0)
        guard fd >= 0 else { return nil }
        defer { close(fd) }
        var timeout = timeval(tv_sec: timeoutSeconds, tv_usec: 0)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))
        var noSigPipe: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &noSigPipe, socklen_t(MemoryLayout<Int32>.size))

        let connected = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                connect(fd, $0, socklen_t(MemoryLayout<sockaddr_un>.size))
            }
        }
        guard connected == 0 else { return nil }

        let head = "\(method) \(target) HTTP/1.1\r\nHost: nod\r\nContent-Type: application/json\r\n"
            + "Content-Length: \(payload.count)\r\nConnection: close\r\n\r\n"
        guard writeAll(fd, Data(head.utf8) + payload) else { return nil }

        var response = Data()
        var chunk = [UInt8](repeating: 0, count: 16 * 1024)
        while true {
            let count = recv(fd, &chunk, chunk.count, 0)
            if count < 0, errno == EINTR { continue }
            guard count > 0 else { break }
            response.append(chunk, count: count)
            guard response.count <= maxResponseBytes else { return nil }
        }
        return body(of: response)
    }

    /// Тело ответа 200; всё остальное — nil.
    static func body(of response: Data) -> Data? {
        guard let end = response.range(of: Data("\r\n\r\n".utf8)),
              let head = String(data: response[response.startIndex..<end.lowerBound], encoding: .utf8),
              head.hasPrefix("HTTP/1.1 200") else { return nil }
        return Data(response[end.upperBound...])
    }

    private static func writeAll(_ fd: Int32, _ data: Data) -> Bool {
        data.withUnsafeBytes { raw in
            guard let base = raw.baseAddress else { return true }
            var offset = 0
            while offset < raw.count {
                let sent = send(fd, base + offset, raw.count - offset, 0)
                if sent < 0, errno == EINTR { continue }
                guard sent > 0 else { return false }
                offset += sent
            }
            return true
        }
    }
}
