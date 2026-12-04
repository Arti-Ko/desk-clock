import pytest

from deskclock_win.storage import GifError, GifStore, VoiceNotes


def test_gif_store_accepts_images_only(tmp_path):
    store = GifStore(tmp_path / "gif")
    image = tmp_path / "rain.gif"
    image.write_bytes(b"GIF89a" + b"\0" * 10)
    gif = store.set(image)
    assert gif.name == "rain.gif" and GifStore(tmp_path / "gif").current == gif
    text = tmp_path / "x.txt"
    text.write_text("привет", encoding="utf-8")
    with pytest.raises(GifError):
        store.set(text)
    store.clear()
    assert store.current is None and GifStore(tmp_path / "gif").current is None


def test_note_saved_once(tmp_path):
    notes = VoiceNotes(tmp_path / "notes")
    first = notes.save("12345678-aaaa", 1_700_000_000_000, b"audio")
    again = notes.save("12345678-aaaa", 1_700_000_000_000, b"audio")
    assert first == again and first.read_bytes() == b"audio"
    assert len(list((tmp_path / "notes").iterdir())) == 1


def test_local_addresses_skip_virtual_and_put_home_first(monkeypatch):
    from types import SimpleNamespace

    from deskclock_win import bonjour

    def adapter(name, *ips):
        return SimpleNamespace(name=name, nice_name=name, ips=[SimpleNamespace(ip=ip) for ip in ips])

    monkeypatch.setattr(bonjour.ifaddr, "get_adapters", lambda: [
        adapter("vEthernet (WSL)", "172.28.0.1"),
        adapter("Hyper-V Virtual Ethernet Adapter", "172.17.208.1"),
        adapter("Ethernet", "172.16.5.4", ("fe80::1", 0, 0)),
        adapter("Wi-Fi", "192.168.1.5", "169.254.3.3"),
        adapter("Tailscale", "100.101.1.1"),
        adapter("Microsoft Hyper-V Network Adapter", "10.1.0.4"),
    ])
    assert bonjour.local_addresses() == ["192.168.1.5", "10.1.0.4", "172.16.5.4"]
