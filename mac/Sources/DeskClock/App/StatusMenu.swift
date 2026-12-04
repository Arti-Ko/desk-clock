import AppKit
import ServiceManagement
import UniformTypeIdentifiers

/// Значок в строке меню. Гифку можно бросить прямо на значок, выбрать в меню
/// или открыть в Finder через «Открыть в программе → DeskClock».
@MainActor
final class StatusMenu: NSObject, NSMenuDelegate, NSWindowDelegate, NSDraggingDestination {
    struct Status {
        let peers: [PhoneServer.PeerInfo]
        let claude: ClaudeStatus.State
        let gif: GifInfo?
        let hasMusicTool: Bool
        let serverError: String?
        let notesFolder: URL
        let lastNote: URL?
    }

    static let imageTypes: [UTType] = [.gif, .webP, .png, .jpeg]

    var status: () -> Status
    var onChooseGif: ((URL) -> Void)?
    var onClearGif: (() -> Void)?
    var onForgetPhones: (() -> Void)?

    private let token: () -> String
    private let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
    private let menu = NSMenu()

    init(token: @escaping () -> String, status: @escaping () -> Status) {
        self.token = token
        self.status = status
        super.init()
        menu.delegate = self
        menu.autoenablesItems = false
        item.menu = menu
        setConnected(false)
        if let window = item.button?.window {
            window.registerForDraggedTypes([.fileURL])
            window.delegate = self
        }
    }

    func setConnected(_ connected: Bool) {
        let image = NSImage(systemSymbolName: connected ? "clock.badge.checkmark" : "clock",
                            accessibilityDescription: connected ? "DeskClock: часы на связи" : "DeskClock")
        image?.isTemplate = true
        item.button?.image = image
    }

    /// Запасной вход, если macOS спрятала значок: повторный запуск открывает меню под курсором.
    func popUpAtCursor() {
        menuNeedsUpdate(menu)
        menu.popUp(positioning: nil, at: NSEvent.mouseLocation, in: nil)
    }

    // MARK: - Меню

    func menuNeedsUpdate(_ menu: NSMenu) {
        let now = status()
        menu.removeAllItems()

        if now.peers.isEmpty {
            menu.addItem(info("Часы не подключены"))
        }
        for peer in now.peers {
            menu.addItem(info("Часы на связи: \(peer.device) · \(peer.via)"))
        }
        if let error = now.serverError { menu.addItem(info(error)) }
        menu.addItem(info(now.claude == .offline ? "Claude Code: Nod не запущен" : "Claude Code: через Nod"))
        if !now.hasMusicTool { menu.addItem(info("Музыка: нужен media-control (brew install media-control)")) }

        menu.addItem(.separator())
        menu.addItem(info(now.gif.map { "Гифка: \($0.name)" } ?? "Гифка не выбрана"))
        menu.addItem(action("Выбрать гифку…", #selector(chooseGif)))
        let clear = action("Убрать гифку", #selector(clearGif))
        clear.isEnabled = now.gif != nil
        menu.addItem(clear)
        menu.addItem(action("Открыть голосовые заметки", #selector(openNotes)))

        menu.addItem(.separator())
        menu.addItem(action("Подключить телефон…", #selector(pairHelp)))
        menu.addItem(action("Отвязать все телефоны…", #selector(forgetPhones)))
        menu.addItem(action("Скопировать ключ пары", #selector(copyToken)))
        let login = action("Запускать при входе", #selector(toggleLogin))
        login.state = SMAppService.mainApp.status == .enabled ? .on : .off
        menu.addItem(login)
        menu.addItem(.separator())
        menu.addItem(NSMenuItem(title: "Выйти из DeskClock", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q"))
    }

    private func info(_ title: String) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: nil, keyEquivalent: "")
        item.isEnabled = false
        return item
    }

    private func action(_ title: String, _ selector: Selector) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: selector, keyEquivalent: "")
        item.target = self
        return item
    }

    @objc private func chooseGif() {
        let panel = NSOpenPanel()
        panel.title = "Гифка для часов"
        panel.allowedContentTypes = Self.imageTypes
        panel.allowsMultipleSelection = false
        NSApp.activate()
        guard panel.runModal() == .OK, let url = panel.url else { return }
        onChooseGif?(url)
    }

    @objc private func clearGif() {
        onClearGif?()
    }

    @objc private func openNotes() {
        let now = status()
        try? FileManager.default.createDirectory(at: now.notesFolder, withIntermediateDirectories: true)
        if let last = now.lastNote {
            NSWorkspace.shared.activateFileViewerSelecting([last])
        } else {
            NSWorkspace.shared.open(now.notesFolder)
        }
    }

    @objc private func pairHelp() {
        PairPrompt.showHelp()
    }

    @objc private func forgetPhones() {
        guard PairPrompt.confirmForget() else { return }
        onForgetPhones?()
    }

    @objc private func copyToken() {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(token(), forType: .string)
    }

    @objc private func toggleLogin() {
        let service = SMAppService.mainApp
        if service.status == .enabled {
            try? service.unregister()
        } else {
            try? service.register()
        }
    }

    // MARK: - Перетаскивание на значок

    func draggingEntered(_ sender: NSDraggingInfo) -> NSDragOperation {
        imageURL(sender) != nil ? .copy : []
    }

    func performDragOperation(_ sender: NSDraggingInfo) -> Bool {
        guard let url = imageURL(sender) else { return false }
        onChooseGif?(url)
        return true
    }

    private func imageURL(_ sender: NSDraggingInfo) -> URL? {
        let options: [NSPasteboard.ReadingOptionKey: Any] = [
            .urlReadingFileURLsOnly: true,
            .urlReadingContentsConformToTypes: Self.imageTypes.map(\.identifier),
        ]
        return (sender.draggingPasteboard.readObjects(forClasses: [NSURL.self], options: options) as? [URL])?.first
    }
}
