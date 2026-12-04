"""Окна Windows: подтверждение пары с кодом, подсказки, выбор гифки, автозапуск.

Только системные окна (MessageBox, диалог открытия файла): никаких своих окон и зависимостей.
На других системах (разработка на Маке) окна заменены журналом, а пару решает DESKCLOCK_AUTO_PAIR.
"""

from __future__ import annotations

import logging
import os
import subprocess
import sys
from pathlib import Path

from deskclock_win.server import PairRequest

log = logging.getLogger("deskclock.dialogs")

IS_WINDOWS = sys.platform == "win32"
MB_OK, MB_YESNO = 0x0, 0x4
MB_ICONQUESTION, MB_ICONINFORMATION, MB_ICONWARNING = 0x20, 0x40, 0x30
MB_DEFBUTTON2 = 0x100
MB_SETFOREGROUND, MB_TOPMOST = 0x10000, 0x40000
IDYES = 6
RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
APP_NAME = "DeskClock"


def _message_box(text: str, title: str, flags: int, timeout_s: float | None = None) -> int:
    import ctypes

    user32 = ctypes.windll.user32
    flags |= MB_SETFOREGROUND | MB_TOPMOST
    if timeout_s is None:
        return user32.MessageBoxW(None, text, title, flags)
    # MessageBoxTimeoutW есть в user32 со времён XP: окно само закроется, если никто не ответил.
    return user32.MessageBoxTimeoutW(None, text, title, flags, 0, int(timeout_s * 1000))


def ask_pair(request: PairRequest, timeout_s: float) -> bool:
    """Блокирует поток до ответа человека или таймаута; True — пускать телефон."""
    code = " ".join(request.code)
    text = (
        f"Подключить «{request.device}»?\n\n"
        f"Код на экране телефона должен быть:\n\n        {code}\n\n"
        f"Если кода там нет или он другой — нажмите «Нет».\nПодключение: {request.via}."
    )
    if not IS_WINDOWS:
        allowed = os.environ.get("DESKCLOCK_AUTO_PAIR") == "allow"
        log.warning("пара %s, код %s: %s (DESKCLOCK_AUTO_PAIR)", request.device, request.code, allowed)
        return allowed
    return _message_box(text, "DeskClock — новый телефон", MB_YESNO | MB_ICONQUESTION | MB_DEFBUTTON2, timeout_s) == IDYES


def info(title: str, text: str) -> None:
    if IS_WINDOWS:
        _message_box(text, title, MB_OK | MB_ICONINFORMATION)
    else:
        log.info("%s: %s", title, text)


def warn(title: str, text: str) -> None:
    if IS_WINDOWS:
        _message_box(text, title, MB_OK | MB_ICONWARNING)
    else:
        log.warning("%s: %s", title, text)


def confirm(title: str, text: str) -> bool:
    if not IS_WINDOWS:
        return False
    return _message_box(text, title, MB_YESNO | MB_ICONWARNING | MB_DEFBUTTON2) == IDYES


def choose_image() -> Path | None:
    from tkinter import Tk, filedialog

    root = Tk()
    root.withdraw()
    root.attributes("-topmost", True)
    try:
        name = filedialog.askopenfilename(
            title="Гифка для часов",
            filetypes=[("Картинки", "*.gif *.webp *.png *.jpg *.jpeg"), ("Все файлы", "*.*")],
        )
    finally:
        root.destroy()
    return Path(name) if name else None


def open_path(path: Path) -> None:
    if IS_WINDOWS:
        os.startfile(path)  # noqa: S606 — путь наш, не из сети
    else:
        subprocess.run(["open", str(path)], check=False)


def reveal(path: Path) -> None:
    if IS_WINDOWS:
        subprocess.run(["explorer", f"/select,{path}"], check=False)
    else:
        subprocess.run(["open", "-R", str(path)], check=False)


def _launch_command() -> str | None:
    """Автозапуск имеет смысл только у собранного DeskClock.exe."""
    if not getattr(sys, "frozen", False):
        return None
    return f'"{sys.executable}"'


def autostart_enabled() -> bool:
    if not IS_WINDOWS:
        return False
    import winreg

    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as key:
            winreg.QueryValueEx(key, APP_NAME)
            return True
    except OSError:
        return False


def set_autostart(enabled: bool) -> bool:
    command = _launch_command()
    if not IS_WINDOWS or command is None:
        return False
    import winreg

    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, winreg.KEY_SET_VALUE) as key:
        if enabled:
            winreg.SetValueEx(key, APP_NAME, 0, winreg.REG_SZ, command)
        else:
            try:
                winreg.DeleteValue(key, APP_NAME)
            except FileNotFoundError:
                pass
    return True
