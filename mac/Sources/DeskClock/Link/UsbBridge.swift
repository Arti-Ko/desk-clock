import Foundation
import os

/// Кабель как запасной путь: `adb reverse tcp:47800 tcp:47800` слетает при каждом
/// переподключении телефона или его перезагрузке — раз в 15 секунд ставим его заново
/// на всех телефонах, где стоят часы. Нет adb — молча ничего не делаем, остаётся Wi-Fi.
@MainActor
final class UsbBridge {
    static let package = "org.sleepycoffee.deskclock"
    private static let interval: TimeInterval = 15
    private static let adbCandidates = ["/opt/homebrew/bin/adb", "/usr/local/bin/adb"]

    private let port: UInt16
    private var timer: Timer?
    private let queue = DispatchQueue(label: "org.sleepycoffee.deskclock.usb")
    /// Телефоны без часов проверять каждый раз незачем.
    private var strangers: Set<String> = []

    init(port: UInt16) {
        self.port = port
    }

    func start() {
        guard let adb = Self.adbCandidates.first(where: { FileManager.default.isExecutableFile(atPath: $0) }) else { return }
        tick(adb)
        timer = Timer.scheduledTimer(withTimeInterval: Self.interval, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.tick(adb) }
        }
    }

    private func tick(_ adb: String) {
        let port = port
        let skip = strangers
        queue.async { [weak self] in
            var newStrangers: [String] = []
            for serial in Self.devices(Self.run(adb, ["devices"])) where !skip.contains(serial) {
                let reverse = Self.run(adb, ["-s", serial, "reverse", "--list"])
                if reverse.contains("tcp:\(port)") { continue }
                guard Self.run(adb, ["-s", serial, "shell", "pm", "path", Self.package]).contains("package:") else {
                    newStrangers.append(serial)
                    continue
                }
                _ = Self.run(adb, ["-s", serial, "reverse", "tcp:\(port)", "tcp:\(port)"])
                self?.logRestored(serial)
            }
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.strangers.formUnion(newStrangers) }
            }
        }
    }

    nonisolated private func logRestored(_ serial: String) {
        Logger(subsystem: "org.sleepycoffee.deskclock", category: "usb").info("adb reverse восстановлен для \(serial, privacy: .public)")
    }

    /// `adb devices`: «serial<TAB>device» — только подключённые и разрешённые.
    nonisolated static func devices(_ output: String) -> [String] {
        output.split(whereSeparator: \.isNewline).compactMap { line in
            let parts = line.split(separator: "\t")
            return parts.count == 2 && parts[1] == "device" ? String(parts[0]) : nil
        }
    }

    nonisolated private static func run(_ tool: String, _ arguments: [String]) -> String {
        let process = Process()
        process.executableURL = URL(fileURLWithPath: tool)
        process.arguments = arguments
        let pipe = Pipe()
        process.standardOutput = pipe
        process.standardError = FileHandle.nullDevice
        guard (try? process.run()) != nil else { return "" }
        let data = pipe.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        return String(decoding: data, as: UTF8.self)
    }
}
