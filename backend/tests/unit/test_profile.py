"""Profile, avatar, deletion and export pieces that need no database (#16)."""

from fastapi.testclient import TestClient

from watify import queue
from watify.accounts import deletion
from watify.accounts.profile import is_avatar_id, looks_like_image, new_avatar_id
from watify.storage import avatar_key, avatar_prefix

PNG = b"\x89PNG\r\n\x1a\n" + bytes(8)
JPEG = b"\xff\xd8\xff\xe0" + bytes(12)
WEBP = b"RIFF\x00\x00\x00\x00WEBPVP8 "


def test_image_signatures() -> None:
    assert looks_like_image(PNG)
    assert looks_like_image(JPEG)
    assert looks_like_image(WEBP)
    assert not looks_like_image(b"GIF89a" + bytes(10))
    assert not looks_like_image(b"RIFF\x00\x00\x00\x00WAVEfmt ")
    assert not looks_like_image(b"")
    assert not looks_like_image(b"<svg xmlns=")


def test_avatar_ids_are_32_hex_characters() -> None:
    made = new_avatar_id()
    assert is_avatar_id(made)
    assert new_avatar_id() != made
    assert not is_avatar_id("")
    assert not is_avatar_id("../" + "a" * 29)
    assert not is_avatar_id("A" * 32)
    assert not is_avatar_id("a" * 33)


def test_avatar_keys_live_under_the_users_prefix() -> None:
    assert avatar_key("u1", "abc").startswith(avatar_prefix("u1"))
    assert avatar_prefix("u1") != avatar_prefix("u10")


def test_the_deletion_jobs_are_registered_and_one_is_periodic() -> None:
    assert queue.find_task(deletion.DELETE_ACCOUNT).name == deletion.DELETE_ACCOUNT
    assert queue.find_task(deletion.REQUEUE_DELETIONS).name == deletion.REQUEUE_DELETIONS
    assert deletion.REQUEUE_DELETIONS in [job.kind for job in queue.PERIODIC_JOBS]
    assert queue.find_task(deletion.PURGE_EVIDENCE).name == deletion.PURGE_EVIDENCE
    assert deletion.PURGE_EVIDENCE in [job.kind for job in queue.PERIODIC_JOBS]


def test_me_endpoints_need_sign_in(client: TestClient) -> None:
    for method, path in (
        ("GET", "/me"),
        ("PATCH", "/me"),
        ("DELETE", "/me"),
        ("GET", "/me/export"),
        ("POST", "/me/avatar"),
        ("POST", "/me/email"),
        ("POST", "/me/password"),
    ):
        assert client.request(method, path, json={}).status_code == 401, (method, path)


def test_the_deletion_page_data_is_public(client: TestClient) -> None:
    response = client.get("/account-deletion")
    assert response.status_code == 200
    body = response.json()
    assert body["deleted"]
    assert body["kept"]
    assert body["steps"]
    assert body["backup_retention_days"] == 14
    assert body["confirm_with"] == "password"
