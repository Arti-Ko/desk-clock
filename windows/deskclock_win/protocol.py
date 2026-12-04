"""Сообщения протокола DeskClock (docs/protocol.md). Всё, что не разобралось, — None."""

from __future__ import annotations

import hmac
import json
import time
import uuid
from dataclasses import dataclass

MAX_NOTE_BYTES = 25 * 1024 * 1024
MEDIA_COMMANDS = frozenset({"toggle", "next", "prev"})


@dataclass(frozen=True)
class Hello:
    token: str
    device: str
    app: str
    gif: str | None


@dataclass(frozen=True)
class Pair:
    device: str
    code: str
    app: str


@dataclass(frozen=True)
class Claude:
    id: str
    choice: str


@dataclass(frozen=True)
class Media:
    cmd: str


@dataclass(frozen=True)
class Note:
    id: str
    created: int
    seconds: float
    size: int


PhoneMessage = Hello | Pair | Claude | Media | Note


def _str(data: dict, key: str) -> str | None:
    value = data.get(key)
    return value if isinstance(value, str) else None


def _num(data: dict, key: str) -> float | None:
    value = data.get(key)
    return value if isinstance(value, (int, float)) and not isinstance(value, bool) else None


def parse_phone(text: str) -> PhoneMessage | None:
    try:
        data = json.loads(text)
    except ValueError:
        return None
    if not isinstance(data, dict):
        return None
    kind = data.get("t")
    if kind == "hello":
        token = _str(data, "token")
        if token is None:
            return None
        return Hello(token, _str(data, "device") or "Телефон", _str(data, "app") or "", _str(data, "gif"))
    if kind == "pair":
        code = _str(data, "code")
        if code is None or len(code) != 4 or not code.isascii() or not code.isdigit():
            return None
        device = (_str(data, "device") or "")[:64] or "Телефон"
        return Pair(device, code, _str(data, "app") or "")
    if kind == "claude":
        id_, choice = _str(data, "id"), _str(data, "choice")
        return Claude(id_, choice) if id_ and choice in ("allow", "deny") else None
    if kind == "media":
        cmd = _str(data, "cmd")
        return Media(cmd) if cmd in MEDIA_COMMANDS else None
    if kind == "note":
        id_, size = _str(data, "id"), _num(data, "size")
        if id_ is None or size is None or not (1 <= size <= MAX_NOTE_BYTES):
            return None
        try:
            uuid.UUID(id_)
        except ValueError:
            return None
        created = _num(data, "created")
        return Note(id_, int(created if created is not None else now_ms()), float(_num(data, "seconds") or 0), int(size))
    return None


def tokens_match(given: str, expected: str) -> bool:
    """Сравнение без раннего выхода: время ответа не подсказывает, сколько символов совпало."""
    return bool(expected) and hmac.compare_digest(given.encode(), expected.encode())


def now_ms() -> int:
    return int(time.time() * 1000)


def _encode(data: dict) -> str:
    return json.dumps(data, ensure_ascii=False, sort_keys=True)


DENIED = _encode({"t": "denied"})


def welcome(name: str, server: str, id_: str) -> str:
    return _encode({"t": "welcome", "mac": name, "server": server, "id": id_, "os": "windows"})


def paired(token: str, id_: str, name: str) -> str:
    return _encode({"t": "paired", "token": token, "id": id_, "mac": name, "os": "windows"})


def result(id_: str, ok: bool) -> str:
    return _encode({"t": "result", "id": id_, "ok": ok})


def note_saved(id_: str, text: str | None) -> str:
    return _encode({"t": "noteSaved", "id": id_, "text": text})


def gif(sha: str | None, name: str = "", size: int = 0) -> str:
    if sha is None:
        return _encode({"t": "gif", "sha": None})
    return _encode({"t": "gif", "sha": sha, "name": name, "size": size})


# Claude Code на Windows не отслеживается: Nod есть только для Мака. Часы покажут это сообщение.
CLAUDE_OFFLINE = {"state": "offline", "message": "На Windows статус Claude Code не показывается"}


def state(*, at: int, music: dict | None, vpn: dict | None, gif_ref: dict | None) -> str:
    return _encode({
        "t": "state",
        "at": at,
        "claude": CLAUDE_OFFLINE,
        "music": music,
        "event": None,
        "reminders": None,
        "vpn": vpn,
        "telegram": None,
        "gif": gif_ref,
    })
