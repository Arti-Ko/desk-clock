import AppKit
import ServiceManagement

@main
@MainActor
enum DeskClockMain {
    static func main() {
        let app = NSApplication.shared
        let delegate = AppDelegate()
        app.delegate = delegate
        app.setActivationPolicy(.accessory)
        app.run()
    }
}

/// Собирает всё вместе: источники → StateHub → сервер → телефон, и обратно — ответы с часов.
@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    private static let loginItemFlag = "loginItemOffered"
    private static let pairHelpFlag = "pairHelpShown"

    private var config = Config.loadOrCreate()
    private let hub = StateHub()
    private let nod = NodMirror()
    private let music = NowPlaying()
    private let calendar = CalendarFeed()
    private lazy var server = PhoneServer(port: config.port, token: config.token, id: config.id, serverVersion: Self.version)
    private lazy var gifs = GifStore(directory: Config.supportDirectory.appending(path: "gif"))
    private lazy var notes = VoiceNotes(folder: config.notesFolderURL, supportDirectory: Config.supportDirectory)
    private lazy var ping = PingProbe(name: config.vpnName, host: config.vpnHost, port: config.vpnPort)
    private lazy var telegram = BadgeFeed(bundleIDs: config.telegramBundles)
    private lazy var usb = UsbBridge(port: config.port)
    private var menu: StatusMenu?

    static var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "dev"
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        hub.update { $0.gif = gifs.current?.info }
        wireServer()
        wireFeeds()

        let menu = StatusMenu(token: { [unowned self] in config.token }) { [unowned self] in
            StatusMenu.Status(
                peers: server.peers, claude: hub.state.claude.state, gif: hub.state.gif,
                hasMusicTool: music.isAvailable, serverError: server.lastError,
                notesFolder: notes.folder, lastNote: notes.lastSaved
            )
        }
        menu.onChooseGif = { [unowned self] url in setGif(url) }
        menu.onClearGif = { [unowned self] in
            gifs.clear()
            hub.update { $0.gif = nil }
        }
        menu.onForgetPhones = { [unowned self] in
            config.token = Config.generateToken()
            config.save()
            server.resetToken(config.token)
        }
        self.menu = menu

        server.start()
        nod.start()
        music.start()
        calendar.start()
        ping.start()
        telegram.start()
        usb.start()
        offerLoginItemOnce()
        showPairHelpOnce()
    }

    /** Первый запуск: сразу объяснить, как подключить телефон, — иначе непонятно, что дальше. */
    private func showPairHelpOnce() {
        let defaults = UserDefaults.standard
        guard !defaults.bool(forKey: Self.pairHelpFlag) else { return }
        defaults.set(true, forKey: Self.pairHelpFlag)
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { PairPrompt.showHelp() }
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        menu?.popUpAtCursor()
        return false
    }

    /// Finder: «Открыть в программе → DeskClock» или файл, брошенный на значок программы.
    func application(_ application: NSApplication, open urls: [URL]) {
        if let url = urls.first { setGif(url) }
    }

    func applicationWillTerminate(_ notification: Notification) {
        music.stop()
    }

    private func wireServer() {
        server.currentState = { [unowned self] in hub.state }
        server.currentGif = { [unowned self] in gifs.current }
        server.onClaudeAnswer = { [unowned self] id, choice, done in nod.answer(id: id, choice: choice, completion: done) }
        server.onMedia = { [unowned self] command in music.send(command) }
        server.onNote = { [unowned self] header, audio, done in notes.save(header, audio: audio, done: done) }
        server.onPairRequest = { request, answer in PairPrompt.ask(request, answer: answer) }
        server.onPeersChange = { [unowned self] peers in menu?.setConnected(!peers.isEmpty) }
        hub.onChange = { [unowned self] state in server.broadcast(state) }
    }

    private func wireFeeds() {
        nod.onStatus = { [unowned self] status in hub.update { $0.claude = status } }
        music.onChange = { [unowned self] music in hub.update { $0.music = music } }
        calendar.onChange = { [unowned self] event, reminders in
            hub.update {
                $0.event = event
                $0.reminders = reminders
            }
        }
        ping.onChange = { [unowned self] vpn in hub.update { $0.vpn = vpn } }
        telegram.onChange = { [unowned self] unread in hub.update { $0.telegram = unread } }
    }

    private func setGif(_ url: URL) {
        do {
            let info = try gifs.set(from: url)
            hub.update { $0.gif = info }
        } catch {
            let alert = NSAlert()
            alert.messageText = "Эту гифку не поставить"
            alert.informativeText = error.localizedDescription
            NSApp.activate()
            alert.runModal()
        }
    }

    /// Часы должны работать и после перезагрузки Мака — автозапуск включается один раз сам,
    /// дальше его можно снять в меню.
    private func offerLoginItemOnce() {
        let defaults = UserDefaults.standard
        guard !defaults.bool(forKey: Self.loginItemFlag), Bundle.main.bundlePath.hasPrefix("/Applications") else { return }
        defaults.set(true, forKey: Self.loginItemFlag)
        try? SMAppService.mainApp.register()
    }
}
