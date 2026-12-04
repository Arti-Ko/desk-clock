"""DeskClock для Windows: сервер и Bonjour в фоновом потоке asyncio, значок в трее — в главном."""

from __future__ import annotations

import asyncio
import logging
import os
import socket
import sys
import threading
from collections.abc import Coroutine
from concurrent.futures import Future
from logging.handlers import RotatingFileHandler
from pathlib import Path

from deskclock_win import __version__, dialogs, protocol
from deskclock_win.bonjour import Announcer, local_addresses
from deskclock_win.config import Config, load_or_create, support_dir
from deskclock_win.feeds import Music, Ping
from deskclock_win.protocol import Note
from deskclock_win.server import PAIR_TIMEOUT, PairRequest, PeerInfo, PhoneServer
from deskclock_win.storage import GifError, GifStore, VoiceNotes

log = logging.getLogger("deskclock")
LOG_BYTES = 512 * 1024


def computer_name() -> str:
    return os.environ.get("COMPUTERNAME") or socket.gethostname().split(".")[0] or "Windows"


class App:
    def __init__(self, config: Config) -> None:
        self.config = config
        self.name = computer_name()
        self.gifs = GifStore(support_dir() / "gif")
        self.notes = VoiceNotes(Path(config.notes_folder).expanduser())
        self.loop = asyncio.new_event_loop()
        self.music = Music(on_change=lambda _m: self._broadcast_soon())
        self.ping = Ping(config.vpn_name, config.vpn_host, config.vpn_port, on_change=lambda _v: self._broadcast_soon())
        self.server = PhoneServer(
            port=config.port,
            token=config.token,
            server_id=config.id,
            name=self.name,
            version=__version__,
            ask_pair=self._ask_pair,
            state=self._state,
            gif=lambda: self.gifs.current,
            on_media=lambda cmd: self.loop.create_task(self.music.command(cmd)),
            on_note=self._save_note,
            on_peers=self._peers_changed,
        )
        self.announcer = Announcer(self.name, config.port, config.id)
        self.server_error: str | None = None
        self.icon = None

    # MARK: фоновый поток

    def start_background(self) -> None:
        ready = threading.Event()
        threading.Thread(target=self._run_loop, args=(ready,), name="deskclock-loop", daemon=True).start()
        ready.wait()

    def _run_loop(self, ready: threading.Event) -> None:
        asyncio.set_event_loop(self.loop)
        try:
            self.loop.run_until_complete(self._start_services())
        finally:
            ready.set()
        self.loop.run_forever()

    async def _start_services(self) -> None:
        try:
            await self.server.start()
        except OSError as error:
            self.server_error = f"Порт {self.config.port} занят: DeskClock уже запущен? ({error.strerror})"
            log.error(self.server_error)
            return
        try:
            await self.announcer.start()
        except Exception:  # noqa: BLE001 — без Bonjour остаётся ввод адреса вручную
            log.exception("Bonjour не запустился")
        self.loop.create_task(self.music.run())
        self.loop.create_task(self.ping.run())

    def submit(self, coro: Coroutine) -> Future:
        return asyncio.run_coroutine_threadsafe(coro, self.loop)

    def _broadcast_soon(self) -> None:
        self.loop.create_task(self.server.broadcast())

    def _state(self) -> str:
        gif = self.gifs.current
        return protocol.state(at=protocol.now_ms(), music=self.music.current, vpn=self.ping.current,
                              gif_ref=gif.ref if gif else None)

    async def _ask_pair(self, request: PairRequest) -> bool:
        return await asyncio.to_thread(dialogs.ask_pair, request, PAIR_TIMEOUT)

    def _save_note(self, note: Note, audio: bytes) -> None:
        path = self.notes.save(note.id, note.created, audio)
        log.info("заметка: %s", path.name)

    def _peers_changed(self, peers: list[PeerInfo]) -> None:
        if self.icon is not None:
            from deskclock_win.tray import clock_image

            self.icon.icon = clock_image(bool(peers))
            self.icon.update_menu()

    # MARK: меню в трее

    def status_lines(self) -> list[str]:
        lines = [f"Часы на связи: {p.device} · {p.via}" for p in self.server.peers] or ["Часы не подключены"]
        if self.server_error:
            lines.append(self.server_error)
        if not self.music.available:
            lines.append("Музыка: только в Windows 10/11")
        return lines

    def pair_help(self) -> None:
        addresses = local_addresses()
        manual = f"\n\nЕсли компьютера нет в списке — введите адрес вручную: {' или '.join(addresses)}." if addresses else ""
        dialogs.info("Подключить телефон", (
            "1. Поставьте на телефон приложение «Часы» и откройте его.\n"
            "2. Долгое нажатие на время → «Подключить компьютер».\n"
            f"3. Выберите «{self.name}» — здесь появится окно с кодом, подтвердите его.\n\n"
            "Телефон и компьютер должны быть в одной Wi-Fi. Если Windows спросит про брандмауэр — "
            "разрешите доступ в частных сетях." + manual
        ))

    def forget_phones(self) -> None:
        if not dialogs.confirm("Отвязать все телефоны?",
                               "Ключ пары сменится, часы отключатся. Подключить их снова — "
                               "через «Подключить компьютер» на телефоне."):
            return
        self.config = self.config.with_new_token()
        self.config.save()
        self.submit(self.server.reset_token(self.config.token))

    def choose_gif(self) -> None:
        path = dialogs.choose_image()
        if path is None:
            return
        try:
            self.gifs.set(path)
        except (OSError, GifError) as error:
            dialogs.warn("Эту гифку не поставить", str(error))
            return
        self.submit(self.server.broadcast())

    def clear_gif(self) -> None:
        self.gifs.clear()
        self.submit(self.server.broadcast())

    def open_notes(self) -> None:
        self.notes.folder.mkdir(parents=True, exist_ok=True)
        if self.notes.last_saved and self.notes.last_saved.exists():
            dialogs.reveal(self.notes.last_saved)
        else:
            dialogs.open_path(self.notes.folder)

    def toggle_autostart(self) -> None:
        if not dialogs.set_autostart(not dialogs.autostart_enabled()):
            dialogs.info("Автозапуск", "Автозапуск работает у собранного DeskClock.exe.")

    def quit(self) -> None:
        self.submit(self._shutdown()).result(timeout=5)
        if self.icon is not None:
            self.icon.stop()

    async def _shutdown(self) -> None:
        await self.announcer.stop()
        await self.server.stop()


def _setup_logging() -> None:
    folder = support_dir()
    folder.mkdir(parents=True, exist_ok=True)
    handlers: list[logging.Handler] = [RotatingFileHandler(folder / "deskclock.log", maxBytes=LOG_BYTES, backupCount=1, encoding="utf-8")]
    if sys.stderr is not None:  # у .exe без консоли stderr нет
        handlers.append(logging.StreamHandler())
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(name)s %(levelname)s %(message)s", handlers=handlers)


def _offer_autostart_once(config_dir: Path) -> None:
    """Часы должны работать и после перезагрузки — автозапуск включается один раз сам."""
    flag = config_dir / "autostart-offered"
    if flag.exists():
        return
    if dialogs.set_autostart(True):
        flag.touch()


def _self_check(app: App) -> int:
    """`DeskClock.exe --check` для CI: сервер, Bonjour, музыка и трей поднимаются в собранном exe."""
    import pystray  # noqa: F401 — в собранном exe падает здесь, если потерялся бэкенд трея

    problems = []
    if app.server_error:
        problems.append(app.server_error)
    if dialogs.IS_WINDOWS and not app.music.available:
        problems.append("нет winsdk — музыка не будет работать")
    if app.announcer._zeroconf is None:
        problems.append("Bonjour не объявлен")
    app.submit(app._shutdown()).result(timeout=5)
    for problem in problems:
        log.error("проверка: %s", problem)
    log.info("проверка: %s", "ошибки" if problems else "всё в порядке")
    return 1 if problems else 0


def _show_pair_help_once(app: App) -> None:
    """Первый запуск: подсказка, как подключить телефон, — в своём потоке, чтобы трей уже был."""
    flag = support_dir() / "pair-help-shown"
    if flag.exists():
        return
    flag.touch()
    threading.Thread(target=app.pair_help, name="deskclock-help", daemon=True).start()


def main() -> None:
    _setup_logging()
    app = App(load_or_create())
    app.start_background()
    if "--check" in sys.argv:
        sys.exit(_self_check(app))
    _offer_autostart_once(support_dir())

    from deskclock_win.tray import TrayActions, build_icon

    actions = TrayActions(
        status_lines=app.status_lines,
        gif_name=lambda: app.gifs.current.name if app.gifs.current else None,
        pair_help=app.pair_help,
        forget_phones=app.forget_phones,
        choose_gif=app.choose_gif,
        clear_gif=app.clear_gif,
        open_notes=app.open_notes,
        autostart=dialogs.autostart_enabled,
        toggle_autostart=app.toggle_autostart,
        quit=app.quit,
    )
    app.icon = build_icon(actions)
    if app.server_error:
        dialogs.warn("DeskClock", app.server_error)
    _show_pair_help_once(app)
    app.icon.run()


if __name__ == "__main__":
    main()
