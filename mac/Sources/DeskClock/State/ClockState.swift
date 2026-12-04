import Foundation

/// Всё, что Мак сообщает часам. Сравнивается целиком: снимок уходит на телефон только при изменении.
struct ClockState: Equatable {
    var claude = ClaudeStatus.offline
    var music: Music?
    var event: CalendarEvent?
    var reminders: Int?
    var vpn: VPNStatus?
    var telegram: Int?
    var gif: GifInfo?
}

struct ClaudeStatus: Equatable {
    enum State: String {
        /// Nod не запущен — отвечать неоткуда.
        case offline
        case idle
        case working
        case waiting
        case done
    }

    struct Request: Equatable {
        let id: String
        let kind: String
        let tool: String
        let title: String
        let detail: String
        let canAnswer: Bool
    }

    var state: State
    var project: String?
    var since: Date?
    var message: String?
    var request: Request?

    static let offline = ClaudeStatus(state: .offline)
    static let idle = ClaudeStatus(state: .idle)
}

struct Music: Equatable {
    let title: String
    let artist: String
    let app: String?
    let playing: Bool
    /// Позиция в момент `at`; пока играет, телефон досчитывает сам.
    let elapsed: Double
    let duration: Double?
    let at: Date
}

struct CalendarEvent: Equatable {
    let title: String
    let start: Date
    let end: Date
}

struct VPNStatus: Equatable {
    let name: String
    /// nil — сервер не ответил.
    let ms: Int?
}

struct GifInfo: Equatable {
    let sha: String
    let name: String
}

/// Единственное место, где меняется состояние. Подписчик — сервер для телефона.
@MainActor
final class StateHub {
    private(set) var state = ClockState()
    var onChange: ((ClockState) -> Void)?

    func update(_ change: (inout ClockState) -> Void) {
        var next = state
        change(&next)
        guard next != state else { return }
        state = next
        onChange?(next)
    }
}
