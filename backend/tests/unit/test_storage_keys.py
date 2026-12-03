from watify.storage import cover_key, original_key, peaks_key, stream_key, track_prefix


def test_key_layout() -> None:
    assert original_key("t1") == "tracks/t1/original"
    assert stream_key("t1") == "tracks/t1/stream.m4a"
    assert peaks_key("t1") == "tracks/t1/peaks.json"
    assert cover_key("t1", 512) == "tracks/t1/cover-512.webp"
    assert track_prefix("t1") == "tracks/t1/"
