"""Гифка для часов и голосовые заметки с телефона."""

from __future__ import annotations

import hashlib
import json
import os
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path

MAX_GIF_BYTES = 25 * 1024 * 1024


class GifError(ValueError):
    pass


@dataclass(frozen=True)
class Gif:
    sha: str
    name: str
    data: bytes

    @property
    def ref(self) -> dict:
        return {"sha": self.sha, "name": self.name}


def _is_image(data: bytes) -> bool:
    return (
        data[:6] in (b"GIF87a", b"GIF89a")
        or (data[:4] == b"RIFF" and data[8:12] == b"WEBP")
        or data[:8] == b"\x89PNG\r\n\x1a\n"
        or data[:3] == b"\xff\xd8\xff"
    )


class GifStore:
    """Одна гифка: файл `current` и `current.json` с именем рядом."""

    def __init__(self, directory: Path) -> None:
        self._dir = directory
        self.current: Gif | None = self._load()

    def _load(self) -> Gif | None:
        try:
            data = (self._dir / "current").read_bytes()
            meta = json.loads((self._dir / "current.json").read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return None
        name = meta.get("name") if isinstance(meta, dict) else None
        return Gif(hashlib.sha256(data).hexdigest(), name or "gif", data)

    def set(self, source: Path) -> Gif:
        data = source.read_bytes()
        if len(data) > MAX_GIF_BYTES:
            raise GifError("файл больше 25 МБ")
        if not _is_image(data):
            raise GifError("подходят GIF, WebP, PNG и JPEG")
        self._dir.mkdir(parents=True, exist_ok=True)
        (self._dir / "current").write_bytes(data)
        (self._dir / "current.json").write_text(json.dumps({"name": source.name}, ensure_ascii=False), encoding="utf-8")
        self.current = Gif(hashlib.sha256(data).hexdigest(), source.name, data)
        return self.current

    def clear(self) -> None:
        for name in ("current", "current.json"):
            try:
                (self._dir / name).unlink()
            except FileNotFoundError:
                pass
        self.current = None


class VoiceNotes:
    """Заметка лежит на телефоне, пока компьютер не подтвердит запись, — повтор не дублирует файл."""

    def __init__(self, folder: Path) -> None:
        self.folder = folder
        self.last_saved: Path | None = None

    def save(self, note_id: str, created_ms: int, audio: bytes) -> Path:
        self.folder.mkdir(parents=True, exist_ok=True)
        existing = next(self.folder.glob(f"*{note_id[:8]}.m4a"), None)
        if existing is not None:
            return existing
        stamp = datetime.fromtimestamp(created_ms / 1000).strftime("%Y-%m-%d %H.%M.%S")
        target = self.folder / f"Заметка {stamp} {note_id[:8]}.m4a"
        temp = target.with_suffix(".part")
        temp.write_bytes(audio)
        os.replace(temp, target)
        self.last_saved = target
        return target
