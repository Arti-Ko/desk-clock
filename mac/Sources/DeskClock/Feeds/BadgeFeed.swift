import Foundation

/// Непрочитанные в Telegram — число на его значке в Доке. API для этого нет,
/// зато `lsappinfo` отдаёт подпись значка любого запущенного приложения.
@MainActor
final class BadgeFeed {
    private static let interval: TimeInterval = 10

    var onChange: ((Int?) -> Void)?

    private let bundleIDs: [String]
    private var timer: Timer?
    private let queue = DispatchQueue(label: "org.sleepycoffee.deskclock.badge")

    init(bundleIDs: [String]) {
        self.bundleIDs = bundleIDs
    }

    func start() {
        poll()
        timer = Timer.scheduledTimer(withTimeInterval: Self.interval, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.poll() }
        }
    }

    private func poll() {
        let ids = bundleIDs
        queue.async { [weak self] in
            let count = BadgeReader.unread(bundleIDs: ids)
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.onChange?(count) }
            }
        }
    }
}

enum BadgeReader {
    /// Самое большое число среди перечисленных клиентов; nil — ни один не запущен.
    static func unread(bundleIDs: [String]) -> Int? {
        bundleIDs.compactMap(count(for:)).max()
    }

    static func count(for bundleID: String) -> Int? {
        let process = Process()
        process.executableURL = URL(fileURLWithPath: "/usr/bin/lsappinfo")
        process.arguments = ["info", "-only", "StatusLabel", bundleID]
        let pipe = Pipe()
        process.standardOutput = pipe
        process.standardError = FileHandle.nullDevice
        do {
            try process.run()
        } catch {
            return nil
        }
        let data = pipe.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        return parse(String(decoding: data, as: UTF8.self))
    }

    /// `"StatusLabel"={ "label"="..35" }` → 35 (lsappinfo печатает невидимые символы точками);
    /// значка нет → 0; пустой вывод — приложение не запущено → nil.
    static func parse(_ output: String) -> Int? {
        let text = output.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        guard let start = text.range(of: "\"label\"=\"") else { return 0 }
        let label = text[start.upperBound...].prefix { $0 != "\"" }
        let digits = label.filter { $0.isASCII && $0.isNumber }
        if let count = Int(digits) { return count }
        // Точка вместо числа — непрочитанные есть, но без счёта (например, только в заглушенных чатах).
        return label.isEmpty ? 0 : 1
    }
}
