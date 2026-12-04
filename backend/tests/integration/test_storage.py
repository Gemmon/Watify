import os
import uuid
from collections.abc import Iterator

import httpx2 as httpx
import pytest

from tests.conftest import make_settings, s3_settings
from watify.storage import Storage, original_key, peaks_key, track_prefix

S3_ENDPOINT = os.environ.get("TEST_S3_ENDPOINT")

requires_s3 = pytest.mark.skipif(not S3_ENDPOINT, reason="TEST_S3_ENDPOINT is not set")


@pytest.fixture
def storage() -> Iterator[Storage]:
    store = Storage(make_settings(**s3_settings()))
    store.ensure_bucket()
    yield store


@requires_s3
def test_presigned_put_then_ranged_get(storage: Storage) -> None:
    track_id = uuid.uuid4().hex
    key = original_key(track_id)
    body = bytes(range(256)) * 40
    try:
        put = httpx.put(
            storage.presign_put(key, "audio/mpeg", expires=60),
            content=body,
            headers={"Content-Type": "audio/mpeg"},
        )
        assert put.status_code == 200

        assert storage.head(key) == len(body)

        ranged = httpx.get(storage.presign_get(key, expires=60), headers={"Range": "bytes=10-19"})
        assert ranged.status_code == 206
        assert ranged.content == body[10:20]
        assert ranged.headers["content-range"] == f"bytes 10-19/{len(body)}"
    finally:
        storage.delete_prefix(track_prefix(track_id))
    assert storage.head(key) is None


@requires_s3
def test_delete_and_delete_prefix(storage: Storage) -> None:
    track_id = uuid.uuid4().hex
    for key in (original_key(track_id), peaks_key(track_id)):
        response = httpx.put(
            storage.presign_put(key, "application/octet-stream", expires=60),
            content=b"x",
            headers={"Content-Type": "application/octet-stream"},
        )
        assert response.status_code == 200
    storage.delete(peaks_key(track_id))
    assert storage.head(peaks_key(track_id)) is None
    assert storage.delete_prefix(track_prefix(track_id)) == 1
    assert storage.head(original_key(track_id)) is None


@requires_s3
def test_read_start_reads_the_first_bytes(storage: Storage) -> None:
    key = original_key(uuid.uuid4().hex)
    try:
        assert storage.read_start(key, 4) is None
        for body, expected in ((b"ID3abcdef", b"ID3a"), (b"ab", b"ab"), (b"", b"")):
            response = httpx.put(
                storage.presign_put(key, "audio/mpeg", expires=60),
                content=body,
                headers={"Content-Type": "audio/mpeg"},
            )
            assert response.status_code == 200
            assert storage.read_start(key, 4) == expected
    finally:
        storage.delete(key)
