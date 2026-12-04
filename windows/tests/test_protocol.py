import json
import uuid

from deskclock_win import protocol
from deskclock_win.config import Config
from deskclock_win.protocol import Hello, Media, Note, Pair


def test_parses_phone_messages():
    assert protocol.parse_phone('{"t":"hello","token":"abc","device":"Redmi","app":"0.2","gif":null}') == Hello("abc", "Redmi", "0.2", None)
    assert protocol.parse_phone('{"t":"pair","device":"Redmi","code":"0427","app":"0.2"}') == Pair("Redmi", "0427", "0.2")
    assert protocol.parse_phone('{"t":"media","cmd":"next"}') == Media("next")
    note_id = str(uuid.uuid4())
    assert protocol.parse_phone(json.dumps({"t": "note", "id": note_id, "created": 5, "seconds": 2.5, "size": 10})) == Note(note_id, 5, 2.5, 10)


def test_rejects_garbage():
    for text in ['не json', '[]', '{"t":"hello"}', '{"t":"pair","code":"12a4"}', '{"t":"pair","code":"12345"}',
                 '{"t":"pair","code":"١٢٣٤"}', '{"t":"media","cmd":"volume"}', '{"t":"note","id":"x","size":1}',
                 '{"t":"note","id":"%s","size":0}' % uuid.uuid4(), '{"t":"reboot"}']:
        assert protocol.parse_phone(text) is None, text


def test_tokens_compare_whole():
    assert protocol.tokens_match("abc", "abc")
    assert not protocol.tokens_match("abd", "abc")
    assert not protocol.tokens_match("", "")


def test_state_for_windows():
    state = json.loads(protocol.state(at=1, music=None, vpn=None, gif_ref=None))
    assert state["t"] == "state"
    assert state["claude"]["state"] == "offline"
    assert state["event"] is None and state["telegram"] is None


def test_config_roundtrip_and_defaults(tmp_path):
    config = Config.from_dict({"token": "short", "port": 70000, "vpnHost": "1.2.3.4"})
    assert len(config.token) == 32 and len(config.id) == 12
    assert config.port == 47800 and config.vpn_host == "1.2.3.4"
    assert Config.from_dict(config.to_dict()) == config
    config.save(tmp_path)
    assert json.loads((tmp_path / "config.json").read_text(encoding="utf-8"))["token"] == config.token
    assert config.with_new_token().token != config.token
