import AppKit
import Darwin

/// Окна пары: «Подключить телефон?» с кодом, подсказка, как начать с телефона, и сброс всех пар.
@MainActor
enum PairPrompt {
    /// Код на Маке крупно, как на телефоне: сверить глазами проще, чем читать мелкий текст.
    static func ask(_ request: PhoneServer.PairRequest, answer: @escaping (Bool) -> Void) {
        DispatchQueue.main.async {
            let alert = NSAlert()
            alert.messageText = "Подключить «\(request.device)»?"
            alert.informativeText = "На экране телефона должен быть этот же код. "
                + "Если кода там нет или он другой — нажмите «Отклонить».\nПодключение: \(request.via)."
            alert.accessoryView = codeView(request.code)
            alert.addButton(withTitle: "Подключить")
            alert.addButton(withTitle: "Отклонить")
            // Никто не ответил за минуту — отказ: телефон покажет «не подтвердили».
            let timer = Timer(timeInterval: PhoneServer.pairTimeout, repeats: false) { _ in
                MainActor.assumeIsolated { NSApp.abortModal() }
            }
            RunLoop.main.add(timer, forMode: .modalPanel)
            NSApp.activate()
            let response = alert.runModal()
            timer.invalidate()
            answer(response == .alertFirstButtonReturn)
        }
    }

    static func showHelp() {
        let alert = NSAlert()
        alert.messageText = "Подключить телефон"
        let addresses = localAddresses()
        let manual = addresses.isEmpty ? "" : "\n\nЕсли Мака нет в списке — введите адрес вручную: \(addresses.joined(separator: " или "))."
        alert.informativeText = """
            1. Поставьте на телефон приложение «Часы» и откройте его.
            2. Долгое нажатие на время → «Подключить компьютер».
            3. Выберите «\(PhoneServer.macName)» — здесь появится окно с кодом, подтвердите его.

            Телефон и Мак должны быть в одной Wi-Fi или соединены кабелем (scripts/phone-setup.sh).
            """ + manual
        alert.addButton(withTitle: "Понятно")
        NSApp.activate()
        alert.runModal()
    }

    /// true — человек согласился отвязать все телефоны.
    static func confirmForget() -> Bool {
        let alert = NSAlert()
        alert.messageText = "Отвязать все телефоны?"
        alert.informativeText = "Ключ пары сменится, часы отключатся. Подключить их снова — через «Подключить компьютер» на телефоне."
        alert.addButton(withTitle: "Отвязать")
        alert.addButton(withTitle: "Отмена")
        alert.buttons.first?.hasDestructiveAction = true
        NSApp.activate()
        return alert.runModal() == .alertFirstButtonReturn
    }

    private static func codeView(_ code: String) -> NSView {
        let label = NSTextField(labelWithString: code.map(String.init).joined(separator: " "))
        label.font = .monospacedDigitSystemFont(ofSize: 34, weight: .semibold)
        label.alignment = .center
        label.sizeToFit()
        label.frame.size.width = max(label.frame.width, 220)
        return label
    }

    /// IPv4 в локальных сетях (Wi-Fi, Ethernet) — их телефон может ввести вручную.
    static func localAddresses() -> [String] {
        var head: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&head) == 0, let first = head else { return [] }
        defer { freeifaddrs(head) }
        var result: [String] = []
        for pointer in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let entry = pointer.pointee
            let flags = Int32(entry.ifa_flags)
            guard let address = entry.ifa_addr, address.pointee.sa_family == UInt8(AF_INET),
                  flags & IFF_UP != 0, flags & IFF_LOOPBACK == 0,
                  String(cString: entry.ifa_name).hasPrefix("en") else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            guard getnameinfo(address, socklen_t(address.pointee.sa_len), &host, socklen_t(host.count),
                              nil, 0, NI_NUMERICHOST) == 0 else { continue }
            result.append(String(cString: host))
        }
        return result
    }
}
