import Foundation
import os
import Speech

/// Голосовые заметки с часов: звук (.m4a) кладётся в папку сразу, расшифровка (.txt) — следом.
/// Телефон удаляет заметку у себя, только когда Мак подтвердил сохранение звука.
@MainActor
final class VoiceNotes {
    private static let rememberedIDs = 500
    private static let transcriptionTimeout: TimeInterval = 120

    let folder: URL
    private(set) var lastSaved: URL?

    private let receivedURL: URL
    /// Заметки, которые уже лежат в папке: после обрыва связи телефон шлёт их ещё раз.
    private var received: [String]
    private var tasks: [SFSpeechRecognitionTask] = []
    private let log = Logger(subsystem: "org.sleepycoffee.deskclock", category: "notes")

    private final class Once {
        var isDone = false
    }

    /// Без бандла с описанием доступа (тесты) macOS убивает процесс при запросе распознавания.
    private let transcribes: Bool

    init(folder: URL, supportDirectory: URL, transcribes: Bool = true) {
        self.folder = folder
        self.transcribes = transcribes
        receivedURL = supportDirectory.appending(path: "notes-received.json")
        received = (try? Data(contentsOf: receivedURL))
            .flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String] } ?? []
    }

    /// done(nil) — звук сохранён (или уже был); расшифровка придёт в папку отдельно.
    func save(_ header: NoteHeader, audio: Data, done: @escaping (String?) -> Void) {
        guard !received.contains(header.id) else { return done(nil) }
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            // Имя — по часам Мака: часы телефона без сети могут врать на год.
            let recorded = Date.now.addingTimeInterval(-header.seconds)
            let audioURL = uniqueURL(base: Self.fileName(for: recorded), ext: "m4a")
            try audio.write(to: audioURL, options: .atomic)
            remember(header.id)
            lastSaved = audioURL
            done(nil)
            if transcribes { transcribe(audioURL) }
        } catch {
            log.error("заметка не сохранилась: \(error.localizedDescription, privacy: .public)")
        }
    }

    /// «2026-10-21 21-47-03» — сортируется по времени и читается глазами.
    static func fileName(for date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd HH-mm-ss"
        return formatter.string(from: date)
    }

    private func uniqueURL(base: String, ext: String) -> URL {
        var url = folder.appending(path: "\(base).\(ext)")
        var index = 2
        while FileManager.default.fileExists(atPath: url.path) {
            url = folder.appending(path: "\(base) (\(index)).\(ext)")
            index += 1
        }
        return url
    }

    private func remember(_ id: String) {
        received = Array((received + [id]).suffix(Self.rememberedIDs))
        if let data = try? JSONSerialization.data(withJSONObject: received) {
            try? data.write(to: receivedURL, options: .atomic)
        }
    }

    // MARK: - Расшифровка

    private func transcribe(_ audioURL: URL) {
        SFSpeechRecognizer.requestAuthorization { [weak self] status in
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard status == .authorized else {
                        self?.log.notice("нет разрешения на распознавание речи — только звук")
                        return
                    }
                    self?.recognize(audioURL)
                }
            }
        }
    }

    private func recognize(_ audioURL: URL) {
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "ru-RU")), recognizer.isAvailable else {
            log.notice("распознавание русского сейчас недоступно")
            return
        }
        let request = SFSpeechURLRecognitionRequest(url: audioURL)
        request.shouldReportPartialResults = false
        request.addsPunctuation = true
        if recognizer.supportsOnDeviceRecognition { request.requiresOnDeviceRecognition = true }

        let once = Once()
        let textURL = audioURL.deletingPathExtension().appendingPathExtension("txt")
        let task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            let text = result?.isFinal == true ? result?.bestTranscription.formattedString : nil
            let failed = error != nil
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard !once.isDone, text != nil || failed else { return }
                    once.isDone = true
                    self?.tasks.removeAll { $0.state == .completed || $0.state == .canceling }
                    guard let text, !text.isEmpty else { return }
                    try? Data((text + "\n").utf8).write(to: textURL, options: .atomic)
                }
            }
        }
        tasks.append(task)
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.transcriptionTimeout) {
            guard !once.isDone else { return }
            once.isDone = true
            task.cancel()
        }
    }
}
