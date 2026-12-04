"""Значок DeskClock в трее: состояние связи и всё управление — в его меню."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass

import pystray
from PIL import Image, ImageDraw

ICON_SIZE = 64
GREEN = (76, 195, 138, 255)
INK = (233, 236, 239, 255)


def clock_image(connected: bool) -> Image.Image:
    image = Image.new("RGBA", (ICON_SIZE, ICON_SIZE), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    draw.ellipse((6, 6, 58, 58), outline=INK, width=6)
    draw.line((32, 32, 32, 16), fill=INK, width=6)
    draw.line((32, 32, 44, 38), fill=INK, width=6)
    if connected:
        draw.ellipse((40, 40, 62, 62), fill=GREEN)
    return image


@dataclass(frozen=True)
class TrayActions:
    status_lines: Callable[[], list[str]]
    gif_name: Callable[[], str | None]
    pair_help: Callable[[], None]
    forget_phones: Callable[[], None]
    choose_gif: Callable[[], None]
    clear_gif: Callable[[], None]
    open_notes: Callable[[], None]
    autostart: Callable[[], bool]
    toggle_autostart: Callable[[], None]
    quit: Callable[[], None]


def build_icon(actions: TrayActions) -> pystray.Icon:
    # pystray строит меню заново при каждом открытии, если ему дать одну функцию.
    def items():
        name = actions.gif_name()
        yield from (pystray.MenuItem(line, None, enabled=False) for line in actions.status_lines())
        yield pystray.Menu.SEPARATOR
        yield pystray.MenuItem(f"Гифка: {name}" if name else "Гифка не выбрана", None, enabled=False)
        yield pystray.MenuItem("Выбрать гифку…", lambda: actions.choose_gif())
        yield pystray.MenuItem("Убрать гифку", lambda: actions.clear_gif(), enabled=name is not None)
        yield pystray.MenuItem("Открыть голосовые заметки", lambda: actions.open_notes())
        yield pystray.Menu.SEPARATOR
        yield pystray.MenuItem("Подключить телефон…", lambda: actions.pair_help(), default=True)
        yield pystray.MenuItem("Отвязать все телефоны…", lambda: actions.forget_phones())
        yield pystray.MenuItem("Запускать при входе", lambda: actions.toggle_autostart(), checked=lambda _i: actions.autostart())
        yield pystray.Menu.SEPARATOR
        yield pystray.MenuItem("Выйти из DeskClock", lambda: actions.quit())

    return pystray.Icon("DeskClock", clock_image(False), "DeskClock", pystray.Menu(items))
