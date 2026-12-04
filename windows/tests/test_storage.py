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
