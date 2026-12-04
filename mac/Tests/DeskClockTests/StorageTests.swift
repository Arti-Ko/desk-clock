import Foundation
import Testing
@testable import DeskClock

@Suite("Гифка, заметки и настройки")
@MainActor
struct StorageTests {
    private let directory = FileManager.default.temporaryDirectory.appending(path: "deskclock-tests-\(UUID().uuidString)")

    private func file(_ name: String, _ bytes: [UInt8]) throws -> URL {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appending(path: name)
        try Data(bytes).write(to: url)
        return url
    }

    @Test("Узнаёт GIF, WebP, PNG, JPEG и отказывает остальному")
    func recognisesImages() {
        let pad = [UInt8](repeating: 0, count: 8)
        #expect(GifStore.isSupportedImage(Data(Array("GIF89a".utf8) + pad)))
        #expect(GifStore.isSupportedImage(Data(Array("RIFF".utf8) + [1, 2, 3, 4] + Array("WEBP".utf8))))
        #expect(GifStore.isSupportedImage(Data([0x89, 0x50, 0x4E, 0x47] + pad)))
        #expect(GifStore.isSupportedImage(Data([0xFF, 0xD8, 0xFF, 0xE0] + pad)))
        #expect(!GifStore.isSupportedImage(Data(Array("%PDF-1.7".utf8) + pad)))
        #expect(!GifStore.isSupportedImage(Data("GIF".utf8)))
    }

    @Test("Гифка сохраняется и подхватывается после перезапуска")
    func storesGif() throws {
        let source = try file("rain.gif", Array("GIF89a".utf8) + [UInt8](repeating: 7, count: 32))
        let storeDirectory = directory.appending(path: "store")
        let store = GifStore(directory: storeDirectory)
        let info = try store.set(from: source)
        #expect(info.name == "rain.gif")
        #expect(info.sha.count == 64)

        let reopened = GifStore(directory: storeDirectory)
        #expect(reopened.current?.info == info)
        reopened.clear()
        #expect(GifStore(directory: storeDirectory).current == nil)

        let pdf = try file("doc.pdf", Array("%PDF-1.7".utf8) + [UInt8](repeating: 0, count: 8))
        #expect(throws: GifStore.GifError.self) { try store.set(from: pdf) }
    }

    @Test("Повтор заметки после обрыва не создаёт второй файл")
    func dedupesNotes() throws {
        let folder = directory.appending(path: "notes")
        let notes = VoiceNotes(folder: folder, supportDirectory: directory, transcribes: false)
        let header = NoteHeader(id: UUID().uuidString, created: Date(timeIntervalSince1970: 1_792_000_000), seconds: 3, size: 4)
        var acks = 0
        notes.save(header, audio: Data([1, 2, 3, 4])) { _ in acks += 1 }
        notes.save(header, audio: Data([1, 2, 3, 4])) { _ in acks += 1 }

        let files = try FileManager.default.contentsOfDirectory(atPath: folder.path).filter { $0.hasSuffix(".m4a") }
        #expect(acks == 2)
        #expect(files.count == 1)
        #expect(files.first?.hasPrefix(String(VoiceNotes.fileName(for: .now).prefix(10))) == true)

        let again = VoiceNotes(folder: folder, supportDirectory: directory, transcribes: false)
        again.save(header, audio: Data([1, 2, 3, 4])) { _ in acks += 1 }
        #expect(try FileManager.default.contentsOfDirectory(atPath: folder.path).filter { $0.hasSuffix(".m4a") }.count == 1)
    }

    @Test("Настройки: недостающее — по умолчанию, короткий ключ заменяется")
    func readsConfig() {
        let config = Config.make(from: ["vpnHost": "1.2.3.4", "token": "short"]) { "generated-token-32-characters-ok" }
        #expect(config.vpnHost == "1.2.3.4")
        #expect(config.port == 47800)
        #expect(config.token == "generated-token-32-characters-ok")
        #expect(config.telegramBundles.contains("com.tdesktop.Telegram"))
        #expect(Config.make(from: config.jsonObject) { "unused" } == config)

        let token = Config.generateToken()
        #expect(token.count == 32)
        #expect(!token.contains("+") && !token.contains("/") && !token.contains("="))
    }
}
