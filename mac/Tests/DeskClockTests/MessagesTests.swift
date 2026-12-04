import Foundation
import Testing
@testable import DeskClock

@Suite("Сообщения телефона и Мака")
struct MessagesTests {
    private func data(_ object: [String: Any]) -> Data {
        (try? JSONSerialization.data(withJSONObject: object)) ?? Data()
    }

    private func decode(_ data: Data) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }

    @Test("hello, claude, media и note разбираются")
    func parsesPhoneMessages() {
        #expect(PhoneMessage.parse(data(["t": "hello", "token": "abc", "device": "Redmi 9T", "app": "0.1.0", "gif": "ff"]))
            == .hello(token: "abc", device: "Redmi 9T", app: "0.1.0", gifSHA: "ff"))
        #expect(PhoneMessage.parse(data(["t": "claude", "id": "x", "choice": "deny"])) == .claude(id: "x", choice: "deny"))
        #expect(PhoneMessage.parse(data(["t": "media", "cmd": "next"])) == .media(.next))

        let id = UUID().uuidString
        let note = PhoneMessage.parse(data(["t": "note", "id": id, "created": 1_700_000_000_000, "seconds": 7.5, "size": 1024]))
        #expect(note == .note(NoteHeader(id: id, created: Date(timeIntervalSince1970: 1_700_000_000), seconds: 7.5, size: 1024)))
    }

    @Test("Просьба о паре: только четыре цифры кода")
    func parsesPair() {
        #expect(PhoneMessage.parse(data(["t": "pair", "device": "Redmi 9T", "code": "0427", "app": "0.2.0"]))
            == .pair(device: "Redmi 9T", code: "0427", app: "0.2.0"))
        #expect(PhoneMessage.parse(data(["t": "pair", "code": "12a4"])) == nil)
        #expect(PhoneMessage.parse(data(["t": "pair", "code": "12345"])) == nil)
        #expect(PhoneMessage.parse(data(["t": "pair"])) == nil)
        let paired = decode(MacMessage.paired(token: "tok", id: "mac-id", mac: "MacBook"))
        #expect(paired["t"] as? String == "paired")
        #expect(paired["token"] as? String == "tok")
        #expect(paired["id"] as? String == "mac-id")
        #expect(paired["os"] as? String == "mac")
    }

    @Test("Чужое и кривое отбрасывается")
    func rejectsGarbage() {
        #expect(PhoneMessage.parse(Data("не json".utf8)) == nil)
        #expect(PhoneMessage.parse(data(["t": "hello"])) == nil)
        #expect(PhoneMessage.parse(data(["t": "claude", "id": "x", "choice": "always"])) == nil)
        #expect(PhoneMessage.parse(data(["t": "media", "cmd": "volume"])) == nil)
        #expect(PhoneMessage.parse(data(["t": "note", "id": "не-uuid", "size": 10])) == nil)
        #expect(PhoneMessage.parse(data(["t": "note", "id": UUID().uuidString, "size": 0])) == nil)
        #expect(PhoneMessage.parse(data(["t": "note", "id": UUID().uuidString, "size": PhoneMessage.maxNoteBytes + 1])) == nil)
        #expect(PhoneMessage.parse(data(["t": "reboot"])) == nil)
    }

    @Test("Ключ сверяется целиком")
    func comparesTokens() {
        #expect(PhoneMessage.tokensMatch("abcdef", "abcdef"))
        #expect(!PhoneMessage.tokensMatch("abcdeF", "abcdef"))
        #expect(!PhoneMessage.tokensMatch("abc", "abcdef"))
        #expect(!PhoneMessage.tokensMatch("", ""))
    }

    @Test("Снимок состояния: все поля, пустые — null")
    func encodesState() {
        var state = ClockState()
        state.claude = ClaudeStatus(
            state: .waiting, project: "desk-clock", since: Date(timeIntervalSince1970: 10),
            request: .init(id: "r1", kind: "permission", tool: "Edit", title: "Изменить файл?", detail: "Main.kt", canAnswer: true)
        )
        state.music = Music(title: "Song", artist: "Band", app: "Dia", playing: true, elapsed: 12.5, duration: 200,
                            at: Date(timeIntervalSince1970: 20))
        state.vpn = VPNStatus(name: "NL", ms: nil)
        state.telegram = 35
        state.gif = GifInfo(sha: "aa", name: "rain.gif")

        let object = decode(MacMessage.state(state, now: Date(timeIntervalSince1970: 30)))
        let claude = object["claude"] as? [String: Any] ?? [:]
        let request = claude["request"] as? [String: Any] ?? [:]
        let music = object["music"] as? [String: Any] ?? [:]
        let vpn = object["vpn"] as? [String: Any] ?? [:]

        #expect(object["t"] as? String == "state")
        #expect(object["at"] as? Int64 == 30_000)
        #expect(claude["state"] as? String == "waiting")
        #expect(claude["since"] as? Int64 == 10_000)
        #expect(request["canAnswer"] as? Bool == true)
        #expect(music["elapsed"] as? Double == 12.5)
        #expect(music["at"] as? Int64 == 20_000)
        #expect(vpn["ms"] is NSNull)
        #expect(object["event"] is NSNull)
        #expect(object["reminders"] is NSNull)
        #expect(object["telegram"] as? Int == 35)
        #expect((object["gif"] as? [String: Any])?["name"] as? String == "rain.gif")
    }

    @Test("Гифка: с описанием или «нет гифки»")
    func encodesGif() {
        let some = decode(MacMessage.gif(GifInfo(sha: "aa", name: "a.gif"), size: 42))
        #expect(some["size"] as? Int == 42)
        #expect(decode(MacMessage.gif(nil, size: 0))["sha"] is NSNull)
    }
}
