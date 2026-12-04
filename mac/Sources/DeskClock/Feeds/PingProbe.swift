import Foundation
import Network

/// Пинг VPN-сервера: время TCP-рукопожатия до host:port раз в 30 секунд.
/// ICMP без прав root не отправить, а рукопожатие — это и есть один круг до сервера.
/// Мимо туннеля: TUN-клиент VPN принимает любое соединение сам за пару миллисекунд,
/// поэтому замер идёт строго через Wi-Fi, а если его нет — через Ethernet.
/// (Запрет интерфейсов типа «other» не годится: без туннеля маршрута не остаётся вовсе.)
@MainActor
final class PingProbe {
    private static let interval: TimeInterval = 30
    private static let timeout: TimeInterval = 5

    var onChange: ((VPNStatus) -> Void)?

    private let name: String
    private let host: NWEndpoint.Host
    private let port: NWEndpoint.Port
    private var timer: Timer?

    /// Первый из исходов (готово, ошибка, таймаут) побеждает, остальные молчат.
    private final class Once {
        var isDone = false
    }

    init(name: String, host: String, port: UInt16) {
        self.name = name
        self.host = NWEndpoint.Host(host)
        self.port = NWEndpoint.Port(rawValue: port) ?? 443
    }

    func start() {
        probe()
        timer = Timer.scheduledTimer(withTimeInterval: Self.interval, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.probe() }
        }
    }

    private func probe(over interfaces: [NWInterface.InterfaceType] = [.wifi, .wiredEthernet]) {
        guard let interface = interfaces.first else {
            onChange?(VPNStatus(name: name, ms: nil))
            return
        }
        let parameters = NWParameters.tcp
        parameters.requiredInterfaceType = interface
        let connection = NWConnection(host: host, port: port, using: parameters)
        let started = Date.now
        let once = Once()
        let finish: (Int?) -> Void = { [weak self] ms in
            guard !once.isDone else { return }
            once.isDone = true
            connection.cancel()
            guard let self else { return }
            if ms == nil, interfaces.count > 1 { return self.probe(over: Array(interfaces.dropFirst())) }
            self.onChange?(VPNStatus(name: self.name, ms: ms))
        }
        connection.stateUpdateHandler = { state in
            MainActor.assumeIsolated {
                switch state {
                case .ready: finish(max(1, Int(Date.now.timeIntervalSince(started) * 1000)))
                case .failed, .waiting: finish(nil)
                default: break
                }
            }
        }
        connection.start(queue: .main)
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.timeout) {
            MainActor.assumeIsolated { finish(nil) }
        }
    }
}
