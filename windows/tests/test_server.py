import asyncio
import json
import uuid

import pytest
from websockets.asyncio.client import connect

from deskclock_win import protocol
from deskclock_win.server import PhoneServer
from deskclock_win.storage import Gif

TOKEN = "t" * 32


class Harness:
    def __init__(self, answer: bool | None = True) -> None:
        self.answer = answer
        self.requests = []
        self.notes = []
        self.gif: Gif | None = None
        self.release = asyncio.Event()

    async def ask(self, request):
        self.requests.append(request)
        if self.answer is None:  # человек думает, пока тест не отпустит
            await self.release.wait()
            return True
        return self.answer


@pytest.fixture
async def server():
    harness = Harness()
    srv = PhoneServer(
        port=0, token=TOKEN, server_id="win-id-123", name="PC", version="test", host="127.0.0.1",
        ask_pair=lambda r: harness.ask(r),
        state=lambda: protocol.state(at=1, music=None, vpn=None, gif_ref=harness.gif.ref if harness.gif else None),
        gif=lambda: harness.gif,
        on_note=lambda note, audio: harness.notes.append((note, audio)),
    )
    await srv.start()
    port = srv._server.sockets[0].getsockname()[1]
    yield srv, harness, f"ws://127.0.0.1:{port}"
    await srv.stop()


async def recv_json(ws):
    return json.loads(await asyncio.wait_for(ws.recv(), 2))


async def test_hello_with_token_gets_welcome_and_state(server):
    _, _, url = server
    async with connect(url) as ws:
        await ws.send(json.dumps({"t": "hello", "token": TOKEN, "device": "Redmi", "app": "1", "gif": None}))
        welcome = await recv_json(ws)
        assert welcome == {"t": "welcome", "mac": "PC", "server": "test", "id": "win-id-123", "os": "windows"}
        assert (await recv_json(ws))["t"] == "state"


async def test_wrong_token_is_denied(server):
    _, _, url = server
    async with connect(url) as ws:
        await ws.send(json.dumps({"t": "hello", "token": "чужой"}))
        assert await recv_json(ws) == {"t": "denied"}


async def test_pair_allowed_gives_token_and_keeps_connection(server):
    srv, harness, url = server
    async with connect(url) as ws:
        await ws.send(protocol._encode({"t": "pair", "device": "Redmi", "code": "0427"}))
        paired = await recv_json(ws)
        assert paired["t"] == "paired" and paired["token"] == TOKEN and paired["id"] == "win-id-123"
        assert (await recv_json(ws))["t"] == "welcome"
        assert (await recv_json(ws))["t"] == "state"
        assert harness.requests[0].code == "0427" and harness.requests[0].via == "USB"
        assert [p.device for p in srv.peers] == ["Redmi"]


async def test_pair_rejected(server):
    _, harness, url = server
    harness.answer = False
    async with connect(url) as ws:
        await ws.send(json.dumps({"t": "pair", "device": "Redmi", "code": "1111"}))
        assert await recv_json(ws) == {"t": "denied"}


async def test_only_one_pair_request_at_a_time(server):
    _, harness, url = server
    harness.answer = None
    async with connect(url) as first, connect(url) as second:
        await first.send(json.dumps({"t": "pair", "device": "A", "code": "1111"}))
        await asyncio.sleep(0.1)
        await second.send(json.dumps({"t": "pair", "device": "B", "code": "2222"}))
        assert await recv_json(second) == {"t": "denied"}
        harness.release.set()
        assert (await recv_json(first))["t"] == "paired"


async def test_note_is_saved_and_confirmed(server):
    _, harness, url = server
    async with connect(url) as ws:
        await ws.send(json.dumps({"t": "hello", "token": TOKEN}))
        await recv_json(ws), await recv_json(ws)
        note_id = str(uuid.uuid4())
        await ws.send(json.dumps({"t": "note", "id": note_id, "created": 1, "seconds": 1, "size": 3}))
        await ws.send(b"abc")
        assert await recv_json(ws) == {"t": "noteSaved", "id": note_id, "text": None}
        assert harness.notes[0][1] == b"abc"


async def test_gif_follows_state_and_reset_token_kicks(server):
    srv, harness, url = server
    harness.gif = Gif("ff", "rain.gif", b"GIF89a-data")
    async with connect(url) as ws:
        await ws.send(json.dumps({"t": "hello", "token": TOKEN}))
        await recv_json(ws), await recv_json(ws)
        assert await recv_json(ws) == {"t": "gif", "sha": "ff", "name": "rain.gif", "size": 11}
        assert await asyncio.wait_for(ws.recv(), 2) == b"GIF89a-data"
        await srv.reset_token("n" * 32)
        assert await recv_json(ws) == {"t": "denied"}
