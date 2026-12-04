"""Настройки в %APPDATA%\\DeskClock\\config.json (на других системах — ~/.config/deskclock).

Файл можно править руками: недостающие ключи берутся по умолчанию, при запуске файл
переписывается целиком.
"""

from __future__ import annotations

import base64
import json
import os
import secrets
import sys
from dataclasses import asdict, dataclass, replace
from pathlib import Path

DEFAULT_PORT = 47800
MIN_TOKEN = 16
MIN_ID = 8


def support_dir() -> Path:
    override = os.environ.get("DESKCLOCK_HOME")
    if override:
        return Path(override)
    if sys.platform == "win32":
        return Path(os.environ.get("APPDATA", Path.home() / "AppData" / "Roaming")) / "DeskClock"
    return Path.home() / ".config" / "deskclock"


def generate_token() -> str:
    """24 случайных байта в base64url — 32 символа, как на Маке."""
    return base64.urlsafe_b64encode(secrets.token_bytes(24)).decode().rstrip("=")


@dataclass(frozen=True)
class Config:
    token: str
    id: str
    port: int = DEFAULT_PORT
    notes_folder: str = str(Path.home() / "Documents" / "Голосовые заметки")
    vpn_name: str = ""
    vpn_host: str = ""
    vpn_port: int = 443

    @staticmethod
    def from_dict(data: dict) -> Config:
        def text(key: str, minimum: int = 0) -> str | None:
            value = data.get(key)
            return value if isinstance(value, str) and len(value) >= minimum else None

        def port(key: str, fallback: int) -> int:
            value = data.get(key)
            return value if isinstance(value, int) and 0 < value < 65536 else fallback

        defaults = Config(token="", id="")
        return Config(
            token=text("token", MIN_TOKEN) or generate_token(),
            id=text("id", MIN_ID) or generate_token()[:12],
            port=port("port", DEFAULT_PORT),
            notes_folder=text("notesFolder") or defaults.notes_folder,
            vpn_name=text("vpnName") or "",
            vpn_host=text("vpnHost") or "",
            vpn_port=port("vpnPort", 443),
        )

    def to_dict(self) -> dict:
        raw = asdict(self)
        return {
            "token": raw["token"], "id": raw["id"], "port": raw["port"],
            "notesFolder": raw["notes_folder"],
            "vpnName": raw["vpn_name"], "vpnHost": raw["vpn_host"], "vpnPort": raw["vpn_port"],
        }

    def with_new_token(self) -> Config:
        return replace(self, token=generate_token())

    def save(self, directory: Path | None = None) -> None:
        folder = directory or support_dir()
        folder.mkdir(parents=True, exist_ok=True)
        target = folder / "config.json"
        temp = target.with_suffix(".tmp")
        temp.write_text(json.dumps(self.to_dict(), ensure_ascii=False, indent=2, sort_keys=True), encoding="utf-8")
        os.replace(temp, target)
        if sys.platform != "win32":
            os.chmod(target, 0o600)


def load_or_create(directory: Path | None = None) -> Config:
    folder = directory or support_dir()
    try:
        data = json.loads((folder / "config.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        data = {}
    config = Config.from_dict(data if isinstance(data, dict) else {})
    config.save(folder)
    return config
