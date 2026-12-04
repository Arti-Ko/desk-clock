import CryptoKit
import Foundation

/// Гифка для часов: одна, лежит в Application Support, переживает перезапуск.
/// Подходят GIF и анимированный WebP; PNG и JPEG тоже покажутся — просто без движения.
@MainActor
final class GifStore {
    enum GifError: LocalizedError {
        case unsupported
        case tooLarge

        var errorDescription: String? {
            switch self {
            case .unsupported: "Это не GIF, WebP, PNG или JPEG."
            case .tooLarge: "Файл больше 25 МБ — телефону будет тяжело."
            }
        }
    }

    static let maxBytes = 25 * 1024 * 1024

    private(set) var current: (info: GifInfo, data: Data)?

    private let directory: URL
    private var fileURL: URL { directory.appending(path: "current") }
    private var metaURL: URL { directory.appending(path: "current.json") }

    init(directory: URL) {
        self.directory = directory
        load()
    }

    @discardableResult
    func set(from url: URL) throws -> GifInfo {
        let data = try Data(contentsOf: url)
        guard data.count <= Self.maxBytes else { throw GifError.tooLarge }
        guard Self.isSupportedImage(data) else { throw GifError.unsupported }

        let info = GifInfo(sha: Self.sha256(data), name: url.lastPathComponent)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try data.write(to: fileURL, options: .atomic)
        let meta = try JSONSerialization.data(withJSONObject: ["sha": info.sha, "name": info.name])
        try meta.write(to: metaURL, options: .atomic)
        current = (info, data)
        return info
    }

    func clear() {
        try? FileManager.default.removeItem(at: fileURL)
        try? FileManager.default.removeItem(at: metaURL)
        current = nil
    }

    private func load() {
        guard let data = try? Data(contentsOf: fileURL),
              let meta = try? Data(contentsOf: metaURL),
              let object = try? JSONSerialization.jsonObject(with: meta) as? [String: String],
              let name = object["name"] else { return }
        current = (GifInfo(sha: Self.sha256(data), name: name), data)
    }

    static func isSupportedImage(_ data: Data) -> Bool {
        let bytes = [UInt8](data.prefix(12))
        guard bytes.count >= 12 else { return false }
        let gif = bytes.starts(with: Array("GIF8".utf8))
        let webp = bytes.starts(with: Array("RIFF".utf8)) && Array(bytes[8..<12]) == Array("WEBP".utf8)
        let png = bytes.starts(with: [0x89, 0x50, 0x4E, 0x47])
        let jpeg = bytes.starts(with: [0xFF, 0xD8, 0xFF])
        return gif || webp || png || jpeg
    }

    static func sha256(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
}
