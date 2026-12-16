"""Multipart upload recovery against Postgres and SeaweedFS."""

import asyncio
from collections.abc import Iterator
from typing import Any
from urllib.parse import parse_qs, urlsplit
from uuid import UUID

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine

from tests.conftest import bearer, create_user, make_client, set_row
from tests.database import needs_database
from tests.integration.test_upload_arrival import Sessions, look, with_sessions
from tests.integration.test_uploads import (
    MP3,
    jobs_for,
    make_app,
    start_upload,
    status_of,
    storage_of,
)
from watify.accounts.deletion import delete_account
from watify.domain.tracks import MAX_UPLOAD_BYTES, PART_BYTES
from watify.storage import original_key
from watify.tracks import parts
from watify.tracks.arrival import look_for_upload
from watify.tracks.jobs import delete_stale_drafts
from watify.tracks.service import complete_upload

pytestmark = needs_database


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return make_app(migrated_database_url)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def targets(client: TestClient, owner: dict[str, str], track_id: str) -> dict[str, Any]:
    response = client.post(f"/tracks/{track_id}/upload-parts", headers=owner)
    assert response.status_code == 200, response.text
    return response.json()


def test_resume_repairs_wrong_part_and_races_with_worker(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    user = create_user(db)
    owner = bearer(app, user)
    storage = storage_of(app)
    audio = MP3.ljust(PART_BYTES + 32, b"\x00")
    draft = start_upload(client, owner, size_bytes=len(audio))
    assert "upload" not in draft
    track_id = draft["track"]["id"]
    url = f"/tracks/{track_id}/upload-parts"
    assert client.post(url, headers=bearer(app, create_user(db))).status_code == 404

    first, last = targets(client, owner, track_id)["missing"]
    assert httpx.put(first["url"], content=audio[:PART_BYTES]).status_code == 200
    assert httpx.put(last["url"], content=b"wrong size").status_code == 200
    assert look(migrated_database_url, storage, track_id) == "not_arrived"

    resumed = targets(client, owner, track_id)
    assert resumed["arrived"] == [1]
    (missing,) = resumed["missing"]
    assert missing["part_number"] == 2
    assert httpx.put(missing["url"], content=audio[missing["offset"] :]).status_code == 200

    async def race(sessions: Sessions) -> None:
        async with sessions() as session:
            await asyncio.gather(
                complete_upload(session, storage, UUID(track_id), user),
                look_for_upload(sessions, storage, UUID(track_id)),
            )

    with_sessions(migrated_database_url, race)
    assert status_of(db, track_id) == ("uploaded", None)
    assert jobs_for(db, track_id) == ["todo"]


def test_each_way_to_start_gives_its_own_links(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner = bearer(app, create_user(db))
    audio = {"title": "Links", "content_type": "audio/mpeg"}
    cover = {"cover_content_type": "image/png"}

    whole = start_upload(client, owner, **cover)
    assert whole["upload"]["url"] and whole["cover_upload"]["url"]
    in_parts = start_upload(client, owner, size_bytes=len(MP3), **cover)
    assert set(in_parts) == {"track", "cover_upload"}
    assert in_parts["cover_upload"]["url"]

    for size in (None, 0, MAX_UPLOAD_BYTES + 1):
        body = audio if size is None else {**audio, "size_bytes": size}
        assert client.post("/tracks/multipart", json=body, headers=owner).status_code == 422
    assert client.post("/tracks/multipart", json={**audio, "size_bytes": 1}).status_code == 401

    for draft, has_upload in ((whole, True), (in_parts, False)):
        renewed = client.post(
            f"/tracks/{draft['track']['id']}/renew-upload",
            json={"content_type": "audio/mpeg", **cover},
            headers=owner,
        )
        assert renewed.status_code == 200, renewed.text
        assert (renewed.json()["upload"] is not None) == has_upload
        assert renewed.json()["cover_upload"]["url"]


def test_worker_recovers_after_storage_completion_and_rollback(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    track_id = start_upload(client, owner, size_bytes=len(MP3))["track"]["id"]
    (target,) = targets(client, owner, track_id)["missing"]
    assert httpx.put(target["url"], content=MP3).status_code == 200

    async def interrupted(sessions: Sessions) -> None:
        async with sessions() as session:
            upload = await parts.find(session, UUID(track_id))
            assert upload is not None
            assert await parts.arrived_size(session, storage, upload) == len(MP3)
            await session.rollback()

    with_sessions(migrated_database_url, interrupted)
    assert status_of(db, track_id) == ("draft", None)
    assert targets(client, owner, track_id)["arrived"] == [1]
    assert look(migrated_database_url, storage, track_id) == "finished"
    assert jobs_for(db, track_id) == ["todo"]


@pytest.mark.parametrize("reason", ["discard", "expired", "account"])
def test_draft_deletion_aborts_parts(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str, reason: str
) -> None:
    user = create_user(db)
    owner = bearer(app, user)
    storage = storage_of(app)
    track_id = start_upload(client, owner, size_bytes=PART_BYTES + 1)["track"]["id"]
    first = targets(client, owner, track_id)["missing"][0]
    assert httpx.put(first["url"], content=bytes(PART_BYTES)).status_code == 200
    url: str = first["url"]
    upload_id = parse_qs(urlsplit(url).query)["uploadId"][0]
    key = original_key(track_id)
    assert storage.list_parts(key, upload_id)
    if reason == "discard":
        assert client.delete(f"/tracks/{track_id}", headers=owner).status_code == 204
    elif reason == "expired":
        set_row(
            db,
            "UPDATE tracks SET created_at = now() - interval '25 hours', "
            "upload_expires_at = now() - interval '1 hour', "
            "updated_at = now() - interval '1 hour' WHERE id = :id",
            id=track_id,
        )

        async def cleanup(sessions: Sessions) -> None:
            async with sessions() as session:
                assert await delete_stale_drafts(session, storage) >= 1

        with_sessions(migrated_database_url, cleanup)
    else:
        set_row(db, "UPDATE users SET status = 'deleted' WHERE id = :id", id=user)
        assert (
            with_sessions(
                migrated_database_url, lambda sessions: delete_account(sessions, storage, user)
            )
            == "deleted"
        )
    assert storage.list_parts(key, upload_id) is None
