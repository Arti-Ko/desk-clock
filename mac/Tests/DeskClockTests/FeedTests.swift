import Foundation
import Testing
@testable import DeskClock

@Suite("Источники данных")
@MainActor
struct FeedTests {
    private func data(_ object: [String: Any]) -> Data {
        (try? JSONSerialization.data(withJSONObject: object)) ?? Data()
    }

    // MARK: - Nod

    @Test("Nod не ответил — offline; пустой снимок — свободен")
    func nodOfflineAndIdle() {
        #expect(NodMirror.status(from: nil, now: .now) == .offline)
        #expect(NodMirror.status(from: Data(), now: .now) == .offline)
        #expect(NodMirror.status(from: data(["version": 1, "pending": [], "sessions": []]), now: .now) == .idle)
    }

    @Test("Ждущий запрос важнее любой сессии")
    func nodWaitingWins() {
        let now = Date(timeIntervalSince1970: 1000)
        let snapshot = data([
            "version": 1,
            "pending": [["id": "r1", "project": "clock", "tool": "Bash", "kind": "permission",
                         "title": "Выполнить команду?", "detail": "ls", "since": 990, "canAnswer": true]],
            "sessions": [["session": "s", "project": "clock", "state": "working", "since": 900, "updated": 999]],
        ])
        let status = NodMirror.status(from: snapshot, now: now)
        #expect(status.state == .waiting)
        #expect(status.request?.id == "r1")
        #expect(status.request?.canAnswer == true)
        #expect(status.since == Date(timeIntervalSince1970: 990))
    }

    @Test("Работает — пока свежо, готово — полчаса")
    func nodSessionFreshness() {
        func status(_ state: String, updatedAgo: TimeInterval) -> ClaudeStatus {
            let now = Date(timeIntervalSince1970: 100_000)
            return NodMirror.status(from: data([
                "version": 1, "pending": [],
                "sessions": [["session": "s", "project": "clock", "state": state, "since": 90_000,
                              "updated": now.timeIntervalSince1970 - updatedAgo, "message": "Сделал"]],
            ]), now: now)
        }
        #expect(status("working", updatedAgo: 60).state == .working)
        #expect(status("working", updatedAgo: 60).since == Date(timeIntervalSince1970: 90_000))
        #expect(status("working", updatedAgo: 20 * 60).state == .idle)
        #expect(status("done", updatedAgo: 60).state == .done)
        #expect(status("done", updatedAgo: 60).message == "Сделал")
        #expect(status("done", updatedAgo: 40 * 60).state == .idle)
    }

    @Test("Ответ Nod по HTTP: тело только у 200")
    func unixHTTPBody() {
        let ok = Data("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".utf8)
        #expect(UnixHTTP.body(of: ok) == Data("{}".utf8))
        #expect(UnixHTTP.body(of: Data("HTTP/1.1 400 Bad Request\r\n\r\n".utf8)) == nil)
        #expect(UnixHTTP.body(of: Data("обрыв".utf8)) == nil)
    }

    // MARK: - Музыка

    @Test("media-control: играет, на паузе, ничего")
    func parsesNowPlaying() throws {
        let line = data(["type": "data", "diff": false, "payload": [
            "title": "Song", "artist": "Band", "bundleIdentifier": "company.thebrowser.dia",
            "playing": true, "elapsedTime": 12.5, "duration": 200, "timestamp": "2026-10-21T13:14:58Z",
        ]])
        let music = try #require(NowPlaying.parse(line: line) ?? nil)
        #expect(music.title == "Song")
        #expect(music.playing)
        #expect(music.elapsed == 12.5)
        #expect(music.app == "company.thebrowser.dia")
        #expect(music.at == ISO8601DateFormatter().date(from: "2026-10-21T13:14:58Z"))

        let paused = data(["type": "data", "payload": ["title": "Song", "playbackRate": 0]])
        #expect((NowPlaying.parse(line: paused) ?? nil)?.playing == false)

        let nothing = NowPlaying.parse(line: data(["type": "data", "diff": false, "payload": [:]]))
        #expect(nothing != nil)
        #expect(nothing! == nil)
        #expect(NowPlaying.parse(line: Data("{}".utf8)) == nil)
    }

    // MARK: - Telegram

    @Test("Значок Telegram: число, пусто, не запущен")
    func parsesBadge() {
        #expect(BadgeReader.parse(#""StatusLabel"={ "label"="..35" }"#) == 35)
        #expect(BadgeReader.parse(#""StatusLabel"={ "label"="•" }"#) == 1)
        #expect(BadgeReader.parse(#""StatusLabel"=[ NULL ]"#) == 0)
        #expect(BadgeReader.parse("") == nil)
        #expect(BadgeReader.parse("\n") == nil)
    }

    // MARK: - Кабель

    @Test("adb devices: только подключённые и разрешённые телефоны")
    func parsesAdbDevices() {
        let output = "List of devices attached\n7d6125c50521\tdevice\nemulator-5554\toffline\nABC\tunauthorized\n\n"
        #expect(UsbBridge.devices(output) == ["7d6125c50521"])
        #expect(UsbBridge.devices("") == [])
    }

    // MARK: - Календарь

    @Test("Ближайшая встреча: без «весь день» и без закончившихся")
    func picksNextEvent() {
        let now = Date(timeIntervalSince1970: 10_000)
        let items = [
            CalendarFeed.Item(title: "Отпуск", start: now - 3600, end: now + 86_400, isAllDay: true),
            CalendarFeed.Item(title: "Было", start: now - 7200, end: now - 3600, isAllDay: false),
            CalendarFeed.Item(title: "Потом", start: now + 7200, end: now + 9000, isAllDay: false),
            CalendarFeed.Item(title: "  ", start: now + 1800, end: now + 3600, isAllDay: false),
        ]
        let next = CalendarFeed.next(of: items, now: now)
        #expect(next?.title == "Без названия")
        #expect(next?.start == now + 1800)
        #expect(CalendarFeed.next(of: [], now: now) == nil)
    }
}
