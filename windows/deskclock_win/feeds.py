"""Что часы показывают с Windows: музыка из системных медиа-сессий и пинг VPN-сервера.

Музыка — через Windows.Media.Control (то же, что видит регулятор громкости Windows): Spotify,
Яндекс Музыка в браузере, плеер Windows и т.д. На других системах источника нет — прочерк.
"""

from __future__ import annotations

import asyncio
import logging
import time
from collections.abc import Callable

from deskclock_win.protocol import now_ms

log = logging.getLogger("deskclock.feeds")

MUSIC_POLL_S = 2.0
PING_EVERY_S = 30.0
PING_TIMEOUT_S = 5.0

try:  # winsdk есть только на Windows
    from winsdk.windows.media.control import (
        GlobalSystemMediaTransportControlsSessionManager as MediaManager,
        GlobalSystemMediaTransportControlsSessionPlaybackStatus as PlaybackStatus,
    )
except ImportError:  # pragma: no cover — на Маке и в тестах
    MediaManager = None
    PlaybackStatus = None


class Music:
    """Опрос текущей медиа-сессии раз в 2 с; при изменении — on_change(dict | None)."""

    def __init__(self, on_change: Callable[[dict | None], None]) -> None:
        self._on_change = on_change
        self._manager = None
        self._last_key: tuple | None = None
        self.current: dict | None = None

    @property
    def available(self) -> bool:
        return MediaManager is not None

    async def run(self) -> None:
        if MediaManager is None:
            return
        self._manager = await MediaManager.request_async()
        while True:
            try:
                await self._poll()
            except Exception:  # noqa: BLE001 — плеер закрылся посреди опроса и т.п.
                log.debug("музыка не прочиталась", exc_info=True)
            await asyncio.sleep(MUSIC_POLL_S)

    async def _poll(self) -> None:
        session = self._manager.get_current_session() if self._manager else None
        music = await _describe(session) if session else None
        # Позиция меняется каждую секунду — сравниваем без неё, иначе шлём снимок без конца.
        key = None if music is None else (music["title"], music["artist"], music["playing"], round(music["elapsed"] / 5))
        if key != self._last_key:
            self._last_key = key
            self.current = music
            self._on_change(music)

    async def command(self, cmd: str) -> None:
        session = self._manager.get_current_session() if self._manager else None
        if session is None:
            return
        if cmd == "toggle":
            await session.try_toggle_play_pause_async()
        elif cmd == "next":
            await session.try_skip_next_async()
        elif cmd == "prev":
            await session.try_skip_previous_async()


async def _describe(session) -> dict | None:
    props = await session.try_get_media_properties_async()
    title = (props.title or "").strip()
    if not title:
        return None
    playback = session.get_playback_info()
    timeline = session.get_timeline_properties()
    elapsed = timeline.position.total_seconds() if timeline else 0.0
    duration = timeline.end_time.total_seconds() if timeline else 0.0
    # Позицию Windows обновляет не каждую секунду: досчитываем от момента последнего обновления.
    updated = timeline.last_updated_time.timestamp() if timeline and timeline.last_updated_time else time.time()
    playing = playback.playback_status == PlaybackStatus.PLAYING
    if playing:
        elapsed += max(0.0, time.time() - updated)
    app = (session.source_app_user_model_id or "").split("!")[0].removesuffix(".exe")
    return {
        "title": title,
        "artist": props.artist or "",
        "app": app or None,
        "playing": playing,
        "elapsed": round(elapsed, 1),
        "duration": round(duration, 1) if duration > 0 else None,
        "at": now_ms(),
    }


class Ping:
    """Время TCP-соединения с VPN-сервером; пустой адрес в настройках — строки на часах нет."""

    def __init__(self, name: str, host: str, port: int, on_change: Callable[[dict | None], None]) -> None:
        self._name, self._host, self._port = name or "VPN", host, port
        self._on_change = on_change
        self.current: dict | None = None

    async def run(self) -> None:
        if not self._host:
            return
        while True:
            ms = await self._measure()
            value = {"name": self._name, "ms": ms}
            if value != self.current:
                self.current = value
                self._on_change(value)
            await asyncio.sleep(PING_EVERY_S)

    async def _measure(self) -> int | None:
        started = time.perf_counter()
        try:
            _, writer = await asyncio.wait_for(asyncio.open_connection(self._host, self._port), PING_TIMEOUT_S)
        except (OSError, TimeoutError):
            return None
        writer.close()
        return round((time.perf_counter() - started) * 1000)
