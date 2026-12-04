import Foundation
import Network
import os

/// WebSocket-сервер для часов: порт 47800, Bonjour `_deskclock._tcp`, ключ пары в первом сообщении.
/// Телефон без ключа может попросить пару (`pair`): Мак спрашивает человека и отдаёт ключ.
/// Все обработчики Network.framework идут на главной очереди, поэтому состояние живёт на MainActor.
@MainActor
final class PhoneServer {
    struct PeerInfo: Equatable {
        let device: String
        /// «USB» (adb reverse) или IP в Wi-Fi.
        let via: String
    }

    static let serviceType = "_deskclock._tcp"
    private static let helloTimeout: TimeInterval = 10
    private static let restartDelay: TimeInterval = 5
    private static let maxMessageBytes = 32 * 1024 * 1024
    /// Сколько ждать, пока человек ответит на запрос пары.
    static let pairTimeout: TimeInterval = 60

    struct PairRequest {
        let device: String
        let code: String
        let via: String
    }

    var onPeersChange: (([PeerInfo]) -> Void)?
    var onClaudeAnswer: ((_ id: String, _ choice: String, _ done: @escaping (Bool) -> Void) -> Void)?
    var onMedia: ((MediaCommand) -> Void)?
    var onNote: ((NoteHeader, Data, _ done: @escaping (String?) -> Void) -> Void)?
    /// Спросить человека, пускать ли телефон. Ответ — ровно один раз.
    var onPairRequest: ((PairRequest, _ answer: @escaping (Bool) -> Void) -> Void)?
    var currentState: (() -> ClockState)?
    var currentGif: (() -> (info: GifInfo, data: Data)?)?

    private(set) var lastError: String?
    private(set) var peers: [PeerInfo] = []

    private let port: NWEndpoint.Port
    private var token: String
    private let serverID: String
    private let serverVersion: String
    private var listener: NWListener?
    private var connections: [ObjectIdentifier: Peer] = [:]
    private let log = Logger(subsystem: "org.sleepycoffee.deskclock", category: "server")

    private final class Peer {
        let connection: NWConnection
        /// nil, пока не пришёл hello с верным ключом.
        var device: String?
        var gifSHA: String?
        var pendingNote: NoteHeader?
        /// Ждёт решения человека по запросу пары — таймаут hello на него не действует.
        var pairing = false

        init(connection: NWConnection) {
            self.connection = connection
        }

        var via: String {
            guard case let .hostPort(host, _) = connection.endpoint else { return "Wi-Fi" }
            let address = "\(host)".split(separator: "%").first.map(String.init) ?? "\(host)"
            return address.hasPrefix("127.") || address == "::1" || address.hasSuffix("::ffff:127.0.0.1") ? "USB" : address
        }
    }

    init(port: UInt16, token: String, id: String, serverVersion: String) {
        self.port = NWEndpoint.Port(rawValue: port) ?? 47800
        self.token = token
        self.serverID = id
        self.serverVersion = serverVersion
    }

    func start() {
        let parameters = NWParameters.tcp
        if let tcp = parameters.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options {
            // Без keepalive «телефон выдернули из розетки» замечается только при следующей отправке.
            tcp.enableKeepalive = true
            tcp.keepaliveIdle = 10
            tcp.keepaliveInterval = 5
            tcp.keepaliveCount = 3
            tcp.noDelay = true
        }
        let websocket = NWProtocolWebSocket.Options()
        websocket.autoReplyPing = true
        websocket.maximumMessageSize = Self.maxMessageBytes
        parameters.defaultProtocolStack.applicationProtocols.insert(websocket, at: 0)
        parameters.allowLocalEndpointReuse = true

        do {
            let listener = try NWListener(using: parameters, on: port)
            // TXT: по `id` телефон узнаёт свой компьютер среди нескольких, по `os` рисует значок.
            let txt = NWTXTRecord(["id": serverID, "os": "mac"])
            listener.service = NWListener.Service(name: Self.macName, type: Self.serviceType, txtRecord: txt)
            listener.stateUpdateHandler = { [weak self] state in
                MainActor.assumeIsolated { self?.listenerChanged(state) }
            }
            listener.newConnectionHandler = { [weak self] connection in
                MainActor.assumeIsolated { self?.accept(connection) }
            }
            listener.start(queue: .main)
            self.listener = listener
        } catch {
            fail("Не открылся порт \(port): \(error.localizedDescription)")
        }
    }

    static var macName: String { Host.current().localizedName ?? "Мак" }

    /// Новый ключ: все телефоны отключаются и подключатся снова только через пару.
    func resetToken(_ newToken: String) {
        token = newToken
        for (key, peer) in connections where peer.device != nil {
            send(MacMessage.denied, to: peer)
            drop(key)
        }
    }

    /// Новый снимок — всем, кто прошёл проверку ключа; заодно догоняем сменившуюся гифку.
    func broadcast(_ state: ClockState) {
        let data = MacMessage.state(state, now: .now)
        for peer in connections.values where peer.device != nil {
            send(data, to: peer)
            if peer.gifSHA != state.gif?.sha { sendGif(to: peer) }
        }
    }

    // MARK: - Слушатель

    private func listenerChanged(_ state: NWListener.State) {
        switch state {
        case .ready:
            lastError = nil
            log.info("слушаю порт \(self.port.rawValue)")
        case .failed(let error):
            fail("Сервер упал: \(error.localizedDescription)")
        default:
            break
        }
    }

    private func fail(_ message: String) {
        lastError = message
        log.error("\(message, privacy: .public)")
        listener?.cancel()
        listener = nil
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.restartDelay) { [weak self] in
            MainActor.assumeIsolated {
                guard let self, self.listener == nil else { return }
                self.start()
            }
        }
    }

    // MARK: - Соединения

    private func accept(_ connection: NWConnection) {
        let peer = Peer(connection: connection)
        let key = ObjectIdentifier(peer)
        connections[key] = peer
        connection.stateUpdateHandler = { [weak self] state in
            MainActor.assumeIsolated {
                switch state {
                case .failed, .cancelled: self?.drop(key)
                default: break
                }
            }
        }
        connection.start(queue: .main)
        receive(key)
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.helloTimeout) { [weak self] in
            MainActor.assumeIsolated {
                guard let self, let peer = self.connections[key], peer.device == nil, !peer.pairing else { return }
                self.drop(key)
            }
        }
    }

    private func receive(_ key: ObjectIdentifier) {
        guard let peer = connections[key] else { return }
        peer.connection.receiveMessage { [weak self] content, context, _, error in
            MainActor.assumeIsolated {
                guard let self else { return }
                if let error {
                    self.log.info("соединение закрыто: \(error.localizedDescription, privacy: .public)")
                    return self.drop(key)
                }
                let metadata = context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata
                switch metadata?.opcode {
                case .text?:
                    if let content { self.handleText(content, from: key) }
                case .binary?:
                    if let content { self.handleBinary(content, from: key) }
                case .close?:
                    return self.drop(key)
                default:
                    break
                }
                self.receive(key)
            }
        }
    }

    private func handleText(_ data: Data, from key: ObjectIdentifier) {
        guard let peer = connections[key], let message = PhoneMessage.parse(data) else { return }

        guard peer.device != nil else {
            switch message {
            case let .hello(given, device, _, gifSHA) where PhoneMessage.tokensMatch(given, token):
                admit(peer, device: device, gifSHA: gifSHA)
            case let .pair(device, code, _) where !peer.pairing:
                askToPair(key, device: device, code: code)
            default:
                log.notice("чужой ключ от \(peer.via, privacy: .public)")
                deny(key)
            }
            return
        }

        switch message {
        case .hello, .pair:
            break
        case let .claude(id, choice):
            onClaudeAnswer?(id, choice) { [weak self, weak peer] ok in
                guard let self, let peer else { return }
                self.send(MacMessage.result(id: id, ok: ok), to: peer)
            }
        case let .media(command):
            onMedia?(command)
        case let .note(header):
            peer.pendingNote = header
        }
    }

    private func admit(_ peer: Peer, device: String, gifSHA: String?) {
        peer.pairing = false
        peer.device = device
        peer.gifSHA = gifSHA
        send(MacMessage.welcome(mac: Self.macName, server: serverVersion, id: serverID), to: peer)
        let state = currentState?() ?? ClockState()
        send(MacMessage.state(state, now: .now), to: peer)
        if peer.gifSHA != state.gif?.sha { sendGif(to: peer) }
        publishPeers()
    }

    private func deny(_ key: ObjectIdentifier) {
        guard let peer = connections[key] else { return }
        send(MacMessage.denied, to: peer)
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            MainActor.assumeIsolated { self?.drop(key) }
        }
    }

    /// Одна просьба о паре за раз: пока человек решает, остальные получают отказ.
    private func askToPair(_ key: ObjectIdentifier, device: String, code: String) {
        guard let peer = connections[key], let onPairRequest,
              !connections.values.contains(where: \.pairing) else { return deny(key) }
        peer.pairing = true
        log.notice("просьба о паре: \(device, privacy: .public) · \(peer.via, privacy: .public)")
        var answered = false
        onPairRequest(PairRequest(device: device, code: code, via: peer.via)) { [weak self] allowed in
            guard let self, !answered else { return }
            answered = true
            guard let peer = self.connections[key], peer.pairing else { return }
            guard allowed else {
                peer.pairing = false
                return self.deny(key)
            }
            self.send(MacMessage.paired(token: self.token, id: self.serverID, mac: Self.macName), to: peer)
            self.admit(peer, device: device, gifSHA: nil)
        }
    }

    private func handleBinary(_ data: Data, from key: ObjectIdentifier) {
        guard let peer = connections[key], peer.device != nil, let header = peer.pendingNote else { return }
        peer.pendingNote = nil
        guard data.count == header.size else {
            log.error("заметка \(header.id, privacy: .public): ждали \(header.size) байт, пришло \(data.count)")
            return
        }
        onNote?(header, data) { [weak self, weak peer] text in
            guard let self, let peer else { return }
            self.send(MacMessage.noteSaved(id: header.id, text: text), to: peer)
        }
    }

    private func sendGif(to peer: Peer) {
        guard let gif = currentGif?() else {
            peer.gifSHA = nil
            return send(MacMessage.gif(nil, size: 0), to: peer)
        }
        peer.gifSHA = gif.info.sha
        send(MacMessage.gif(gif.info, size: gif.data.count), to: peer)
        send(gif.data, to: peer, binary: true)
    }

    private func send(_ data: Data, to peer: Peer, binary: Bool = false) {
        let metadata = NWProtocolWebSocket.Metadata(opcode: binary ? .binary : .text)
        let context = NWConnection.ContentContext(identifier: binary ? "binary" : "text", metadata: [metadata])
        let key = ObjectIdentifier(peer)
        peer.connection.send(content: data, contentContext: context, isComplete: true, completion: .contentProcessed { [weak self] error in
            guard error != nil else { return }
            MainActor.assumeIsolated { self?.drop(key) }
        })
    }

    private func drop(_ key: ObjectIdentifier) {
        guard let peer = connections.removeValue(forKey: key) else { return }
        peer.connection.cancel()
        if peer.device != nil { publishPeers() }
    }

    private func publishPeers() {
        peers = connections.values.compactMap { peer in
            peer.device.map { PeerInfo(device: $0, via: peer.via) }
        }
        onPeersChange?(peers)
    }
}
