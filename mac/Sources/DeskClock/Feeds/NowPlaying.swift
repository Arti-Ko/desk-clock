import AppKit
import Foundation
import os

/// Что играет на Маке — в любом приложении и во вкладке браузера.
/// С macOS 15.4 MediaRemote закрыт для сторонних программ, поэтому читаем через media-control
/// (`brew install media-control`): `stream --no-diff` шлёт строку JSON на каждое изменение.
@MainActor
final class NowPlaying {
    static let toolCandidates = ["/opt/homebrew/bin/media-control", "/usr/local/bin/media-control"]
    private static let restartDelay: TimeInterval = 5
    /// Строка с обложкой бывает в сотни килобайт; больше этого без перевода строки — мусор.
    private static let maxLineBytes = 8 * 1024 * 1024

    var onChange: ((Music?) -> Void)?
    private(set) var isAvailable = false

    private var tool: String? { Self.toolCandidates.first { FileManager.default.isExecutableFile(atPath: $0) } }
    private var process: Process?
    private var buffer = Data()
    private var stopping = false
    private var appNames: [String: String] = [:]
    private let log = Logger(subsystem: "org.sleepycoffee.deskclock", category: "music")

    func start() {
        guard let tool else {
            isAvailable = false
            log.notice("media-control не найден — музыки на часах не будет")
            return
        }
        isAvailable = true
        stopping = false
        buffer = Data()

        let process = Process()
        process.executableURL = URL(fileURLWithPath: tool)
        process.arguments = ["stream", "--no-diff"]
        let pipe = Pipe()
        process.standardOutput = pipe
        process.standardError = FileHandle.nullDevice
        pipe.fileHandleForReading.readabilityHandler = { [weak self] handle in
            let chunk = handle.availableData
            if chunk.isEmpty { handle.readabilityHandler = nil }
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.consume(chunk) }
            }
        }
        process.terminationHandler = { [weak self] _ in
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.restartLater() }
            }
        }
        do {
            try process.run()
            self.process = process
        } catch {
            log.error("media-control не запустился: \(error.localizedDescription, privacy: .public)")
            restartLater()
        }
    }

    func stop() {
        stopping = true
        process?.terminate()
        process = nil
    }

    func send(_ command: MediaCommand) {
        guard let tool else { return }
        let process = Process()
        process.executableURL = URL(fileURLWithPath: tool)
        process.arguments = [command.toolArgument]
        process.standardOutput = FileHandle.nullDevice
        process.standardError = FileHandle.nullDevice
        try? process.run()
    }

    private func restartLater() {
        guard !stopping else { return }
        process = nil
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.restartDelay) { [weak self] in
            MainActor.assumeIsolated {
                guard let self, !self.stopping, self.process == nil else { return }
                self.start()
            }
        }
    }

    private func consume(_ chunk: Data) {
        buffer.append(chunk)
        while let newline = buffer.firstIndex(of: 0x0A) {
            let line = buffer[buffer.startIndex..<newline]
            buffer = Data(buffer[buffer.index(after: newline)...])
            if let update = Self.parse(line: Data(line)) { publish(update) }
        }
        if buffer.count > Self.maxLineBytes { buffer = Data() }
    }

    private func publish(_ music: Music?) {
        guard let music else {
            onChange?(nil)
            return
        }
        onChange?(Music(
            title: music.title, artist: music.artist, app: music.app.map(appName),
            playing: music.playing, elapsed: music.elapsed, duration: music.duration, at: music.at
        ))
    }

    /// com.google.Chrome → «Google Chrome»; в Music.app идёт уже человеческое имя.
    private func appName(_ bundleID: String) -> String {
        if let cached = appNames[bundleID] { return cached }
        let name = NSWorkspace.shared.urlForApplication(withBundleIdentifier: bundleID)
            .map { FileManager.default.displayName(atPath: $0.path).replacingOccurrences(of: ".app", with: "") }
            ?? bundleID
        appNames[bundleID] = name
        return name
    }

    /// nil — строка не про данные; .some(nil) — ничего не играет; в app — bundle id.
    static func parse(line: Data) -> Music?? {
        guard let object = try? JSONSerialization.jsonObject(with: line) as? [String: Any],
              object["type"] as? String == "data",
              let payload = object["payload"] as? [String: Any] else { return nil }
        guard let title = payload["title"] as? String, !title.isEmpty else { return .some(nil) }
        let rate = (payload["playbackRate"] as? NSNumber)?.doubleValue ?? 0
        let at = (payload["timestamp"] as? String).flatMap(parseDate) ?? .now
        return .some(Music(
            title: title,
            artist: payload["artist"] as? String ?? "",
            app: payload["bundleIdentifier"] as? String,
            playing: payload["playing"] as? Bool ?? (rate > 0),
            elapsed: (payload["elapsedTime"] as? NSNumber)?.doubleValue ?? 0,
            duration: (payload["duration"] as? NSNumber)?.doubleValue,
            at: at
        ))
    }

    private static func parseDate(_ text: String) -> Date? {
        let plain = ISO8601DateFormatter()
        if let date = plain.date(from: text) { return date }
        let fractional = ISO8601DateFormatter()
        fractional.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return fractional.date(from: text)
    }
}
