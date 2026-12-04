"""WebSocket-сервер для часов: ключ пары в первом сообщении, а без ключа — просьба о паре.

Повторяет поведение DeskClock на Маке (mac/Sources/DeskClock/Link/PhoneServer.swift): одна
просьба о паре за раз, человек подтверждает код, после подтверждения соединение работает дальше.
"""

from __future__ import annotations

import asyncio
import logging
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field

from websockets.asyncio.server import Server, ServerConnection, serve
from websockets.exceptions import ConnectionClosed

from deskclock_win import protocol
from deskclock_win.protocol import Claude, Hello, Media, Note, Pair
from deskclock_win.storage import Gif

log = logging.getLogger("deskclock.server")

HELLO_TIMEOUT = 10.0
PAIR_TIMEOUT = 60.0
DENY_GRACE = 0.5
MAX_MESSAGE = 32 * 1024 * 1024
LOOPBACKS = ("127.", "::1", "::ffff:127.")


@dataclass(frozen=True)
class PairRequest:
    device: str
    code: str
    via: str


@dataclass(frozen=True)
class PeerInfo:
    device: str
    via: str


@dataclass
class _Peer:
    ws: ServerConnection
    device: str | None = None
    gif_sha: str | None = None
    pending_note: Note | None = None
    lock: asyncio.Lock = field(default_factory=asyncio.Lock)

    @property
    def via(self) -> str:
        address = str((self.ws.remote_address or ("?",))[0])
        return "USB" if address.startswith(LOOPBACKS) else address


AskPair = Callable[[PairRequest], Awaitable[bool]]


class PhoneServer:
    def __init__(
        self,
        *,
        port: int,
        token: str,
        server_id: str,
        name: str,
        version: str,
        ask_pair: AskPair,
        state: Callable[[], str],
        gif: Callable[[], Gif | None],
        on_media: Callable[[str], None] = lambda _cmd: None,
        on_note: Callable[[Note, bytes], None] = lambda _note, _audio: None,
        on_peers: Callable[[list[PeerInfo]], None] = lambda _peers: None,
        host: str | None = None,
    ) -> None:
        self.port = port
        self._token = token
        self._id = server_id
        self._name = name
        self._version = version
        self._ask_pair = ask_pair
        self._state = state
        self._gif = gif
        self._on_media = on_media
        self._on_note = on_note
        self._on_peers = on_peers
        self._host = host
        self._peers: list[_Peer] = []
        self._pairing = False
        self._server: Server | None = None

    @property
    def peers(self) -> list[PeerInfo]:
        return [PeerInfo(p.device, p.via) for p in self._peers if p.device is not None]

    async def start(self) -> None:
        self._server = await serve(self._handle, self._host, self.port, max_size=MAX_MESSAGE, ping_interval=None)
        log.info("слушаю порт %s", self.port)

    async def stop(self) -> None:
        if self._server is not None:
            self._server.close()
            await self._server.wait_closed()

    async def reset_token(self, token: str) -> None:
        """Новый ключ: все телефоны отключаются и вернутся только через пару."""
        self._token = token
        for peer in [p for p in self._peers if p.device is not None]:
            await self._send(peer, protocol.DENIED)
            await peer.ws.close()

    async def broadcast(self) -> None:
        """Новый снимок — всем, кто прошёл проверку ключа; заодно догоняем сменившуюся гифку."""
        for peer in [p for p in self._peers if p.device is not None]:
            await self._send_state(peer)

    # MARK: соединение

    async def _handle(self, ws: ServerConnection) -> None:
        peer = _Peer(ws)
        self._peers.append(peer)
        try:
            if await self._authenticate(peer):
                await self._serve(peer)
        except ConnectionClosed:
            pass
        except Exception:  # noqa: BLE001 — одно кривое соединение не должно ронять сервер
            log.exception("соединение %s оборвалось с ошибкой", peer.via)
        finally:
            self._peers.remove(peer)
            if peer.device is not None:
                self._on_peers(self.peers)

    async def _authenticate(self, peer: _Peer) -> bool:
        try:
            first = await asyncio.wait_for(peer.ws.recv(), HELLO_TIMEOUT)
        except TimeoutError:
            return False
        message = protocol.parse_phone(first) if isinstance(first, str) else None
        if isinstance(message, Hello) and protocol.tokens_match(message.token, self._token):
            await self._admit(peer, message.device, message.gif)
            return True
        if isinstance(message, Pair) and await self._pair(peer, message):
            return True
        log.info("чужой ключ от %s", peer.via)
        await self._deny(peer)
        return False

    async def _pair(self, peer: _Peer, message: Pair) -> bool:
        if self._pairing:
            return False
        self._pairing = True
        log.info("просьба о паре: %s · %s", message.device, peer.via)
        try:
            request = PairRequest(message.device, message.code, peer.via)
            allowed = await asyncio.wait_for(self._ask_pair(request), PAIR_TIMEOUT)
        except TimeoutError:
            allowed = False
        finally:
            self._pairing = False
        if not allowed:
            return False
        await self._send(peer, protocol.paired(self._token, self._id, self._name))
        await self._admit(peer, message.device, None)
        return True

    async def _admit(self, peer: _Peer, device: str, gif_sha: str | None) -> None:
        peer.device = device
        peer.gif_sha = gif_sha
        await self._send(peer, protocol.welcome(self._name, self._version, self._id))
        await self._send_state(peer)
        self._on_peers(self.peers)

    async def _deny(self, peer: _Peer) -> None:
        await self._send(peer, protocol.DENIED)
        await asyncio.sleep(DENY_GRACE)
        await peer.ws.close()

    async def _serve(self, peer: _Peer) -> None:
        async for raw in peer.ws:
            if isinstance(raw, bytes):
                await self._binary(peer, raw)
                continue
            message = protocol.parse_phone(raw)
            if isinstance(message, Claude):
                # Отвечать Claude Code с Windows нечем — часы сразу узнают, что ответ не прошёл.
                await self._send(peer, protocol.result(message.id, False))
            elif isinstance(message, Media):
                self._on_media(message.cmd)
            elif isinstance(message, Note):
                peer.pending_note = message

    async def _binary(self, peer: _Peer, data: bytes) -> None:
        note, peer.pending_note = peer.pending_note, None
        if note is None:
            return
        if len(data) != note.size:
            log.error("заметка %s: ждали %s байт, пришло %s", note.id, note.size, len(data))
            return
        await asyncio.to_thread(self._on_note, note, data)
        await self._send(peer, protocol.note_saved(note.id, None))

    # MARK: отправка

    async def _send_state(self, peer: _Peer) -> None:
        async with peer.lock:
            await peer.ws.send(self._state())
            gif = self._gif()
            sha = gif.sha if gif else None
            if peer.gif_sha == sha:
                return
            peer.gif_sha = sha
            # Двоичный кадр идёт строго следом за объявлением — под тем же замком.
            if gif is None:
                await peer.ws.send(protocol.gif(None))
            else:
                await peer.ws.send(protocol.gif(gif.sha, gif.name, len(gif.data)))
                await peer.ws.send(gif.data)

    async def _send(self, peer: _Peer, text: str) -> None:
        async with peer.lock:
            try:
                await peer.ws.send(text)
            except ConnectionClosed:
                pass
