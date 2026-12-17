"""The server finishes an upload whose page was closed (U5, D-074), on Postgres and S3.

A file is PUT and `complete` is never called: the woken worker stays up, finds the file,
processes it and exits. Also: `complete` racing with the worker makes one processing job,
a promised cover is waited for but not for ever, a bad file is rejected as by `complete`,
owners who may not upload are left alone, and what the worker missed is found by the
periodic job before old drafts are deleted.
"""

import asyncio
import shutil
from collections.abc import Awaitable, Callable, Iterator
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any
from uuid import UUID

import httpx2 as httpx
import pytest
from alembic import command
from botocore.exceptions import EndpointConnectionError
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import bearer, create_user, make_client, make_settings, s3_settings, set_row
from tests.database import alembic_config, needs_database, scratch_database
from tests.fixtures.generate import generate
from tests.integration.test_uploads import (
    MP3,
    PNG,
    jobs_for,
    make_app,
    put,
    run,
    start_upload,
    status_of,
    storage_of,
)
from watify import queue
from watify.domain.tracks import (
    ARRIVAL_CHECK_EVERY,
    COVER_GRACE,
    DRAFT_TTL,
    FIRST_ARRIVAL_CHECK,
    UPLOAD_IN_FLIGHT,
)
from watify.storage import Storage, cover_upload_key, original_key
from watify.tracks.arrival import finish_arrived_uploads, look_for_upload
from watify.tracks.jobs import delete_stale_drafts
from watify.tracks.service import complete_upload
from watify.worker import Worker

pytestmark = needs_database

type Sessions = async_sessionmaker[AsyncSession]


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return make_app(migrated_database_url)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def with_sessions[T](url: str, work: Callable[[Sessions], Awaitable[T]]) -> T:
    async def main() -> T:
        engine = create_async_engine(url)
        try:
            return await work(async_sessionmaker[AsyncSession](engine, expire_on_commit=False))
        finally:
            await engine.dispose()

    return run(main())


def look(url: str, storage: Storage, track_id: str) -> str | None:
    """What the job `tracks.finish_upload` does, with its result."""
    return with_sessions(url, lambda s: look_for_upload(s, storage, UUID(track_id)))


def next_look(db: Engine, track_id: str) -> timedelta | None:
    """How far away the waiting look for the track's file is; None when none waits."""
    with db.connect() as connection:
        due: datetime | None = connection.execute(
            text(
                "SELECT scheduled_at FROM procrastinate_jobs WHERE status = 'todo' "
                "AND task_name = 'tracks.finish_upload' AND args->>'track_id' = :id"
            ),
            {"id": track_id},
        ).scalar_one_or_none()
    return due - datetime.now(UTC) if due is not None else None


def take_look(db: Engine, track_id: str) -> None:
    """The waiting job is taken by the worker (so that it can plan its successor)."""
    set_row(
        db,
        "UPDATE procrastinate_jobs SET status = 'succeeded' WHERE status = 'todo' "
        "AND task_name = 'tracks.finish_upload' AND args->>'track_id' = :id",
        id=track_id,
    )


def about(expected: timedelta) -> Any:
    return pytest.approx(expected.total_seconds(), abs=5)


@pytest.mark.skipif(shutil.which("ffmpeg") is None, reason="needs ffmpeg and ffprobe on PATH")
@pytest.mark.parametrize("multipart", [False, True])
def test_a_closed_page_ends_with_a_ready_track(tmp_path: Path, multipart: bool) -> None:
    """End to end, with the worker as it runs on Fly: woken by the API, exiting when idle."""
    wav = generate(tmp_path)["music_120bpm.wav"].read_bytes()

    async def main(url: str, db: Engine) -> None:
        base: dict[str, Any] = {"database_url": url, **s3_settings()}
        worker = Worker(
            make_settings(**base, worker_exit_when_idle_seconds=1),
            host="127.0.0.1",
            port=0,
            poll_interval=0.2,
            idle_check_interval=0.1,
        )
        running = asyncio.create_task(worker.run())
        await asyncio.wait_for(worker.started.wait(), 30)

        def upload_and_leave() -> str:
            app = make_app(url, worker_wake_url=f"http://127.0.0.1:{worker.port}")
            with make_client(app) as client:
                owner = bearer(app, create_user(db))
                opts = {"size_bytes": len(wav)} if multipart else {}
                draft = start_upload(client, owner, content_type="audio/wav", **opts)
                if multipart:
                    response = client.post(
                        f"/tracks/{draft['track']['id']}/upload-parts", headers=owner
                    )
                    assert response.status_code == 200
                    for target in response.json()["missing"]:
                        start = target["offset"]
                        part = wav[start : start + target["size_bytes"]]
                        assert httpx.put(target["url"], content=part).status_code == 200
                else:
                    assert put(draft["upload"], wav).status_code == 200
                # Creation and multipart signing wake the worker before any bytes arrive.
                assert client.portal is not None
                assert client.portal.call(queue.wait_for_wakes) == [True] * (2 if multipart else 1)
            return draft["track"]["id"]

        track_id = await asyncio.to_thread(upload_and_leave)
        due = next_look(db, track_id)
        assert due is not None
        assert due.total_seconds() == about(FIRST_ARRIVAL_CHECK)
        # Only the waiting is shortened, to longer than the worker's idle limit.
        await asyncio.sleep(2)
        assert not running.done()
        set_row(
            db,
            "UPDATE procrastinate_jobs SET scheduled_at = now() + interval '1 second' "
            "WHERE task_name = 'tracks.finish_upload'",
        )
        reason = await asyncio.wait_for(running, 120)
        assert status_of(db, track_id) == ("ready", None)
        assert jobs_for(db, track_id) == ["succeeded"]
        assert reason == "idle"

    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        db = create_engine(url)
        try:
            run(main(url, db))
        finally:
            db.dispose()


def test_complete_and_the_worker_make_one_processing_job(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = create_user(db)
    storage = storage_of(app)
    draft = start_upload(client, bearer(app, owner))
    track_id = draft["track"]["id"]
    assert put(draft["upload"], MP3).status_code == 200

    async def race(sessions: Sessions) -> list[object]:
        async def complete() -> object:
            async with sessions() as session:
                return (await complete_upload(session, storage, UUID(track_id), owner)).status

        async def server() -> object:
            return await look_for_upload(sessions, storage, UUID(track_id))

        return list(await asyncio.gather(complete(), server(), complete(), server(), complete()))

    answers = with_sessions(migrated_database_url, race)
    # Every `complete` sees the finished upload, whoever finished it.
    assert [answers[0], answers[2], answers[4]] == ["uploaded"] * 3
    assert status_of(db, track_id) == ("uploaded", None)
    assert jobs_for(db, track_id) == ["todo"]


def test_the_worker_keeps_looking_until_no_put_can_be_running(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    draft = start_upload(client, bearer(app, create_user(db)))
    track_id = draft["track"]["id"]
    first = next_look(db, track_id)
    assert first is not None
    assert first.total_seconds() == about(FIRST_ARRIVAL_CHECK)

    take_look(db, track_id)
    assert look(migrated_database_url, storage, track_id) == "not_arrived"
    again = next_look(db, track_id)
    assert again is not None
    assert again.total_seconds() == about(ARRIVAL_CHECK_EVERY)

    # The link expired, but a PUT that started in time may still be running.
    expire = "UPDATE tracks SET upload_expires_at = now() - CAST(:ago AS interval) WHERE id = :id"
    set_row(db, expire, ago=UPLOAD_IN_FLIGHT - timedelta(minutes=1), id=track_id)
    take_look(db, track_id)
    assert look(migrated_database_url, storage, track_id) == "not_arrived"
    assert next_look(db, track_id) is not None

    set_row(db, expire, ago=UPLOAD_IN_FLIGHT, id=track_id)
    take_look(db, track_id)
    assert look(migrated_database_url, storage, track_id) == "not_arrived"
    assert next_look(db, track_id) is None
    assert status_of(db, track_id) == ("draft", None)

    # A track that is gone, or past draft, needs nothing.
    assert look(migrated_database_url, storage, "00000000-0000-0000-0000-000000000000") is None


def test_a_storage_error_means_looking_again(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    migrated_database_url: str,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    storage = storage_of(app)
    draft = start_upload(client, bearer(app, create_user(db)))
    track_id = draft["track"]["id"]
    take_look(db, track_id)

    def unreachable(key: str) -> int | None:
        raise EndpointConnectionError(endpoint_url=key)

    with monkeypatch.context() as patch:
        patch.setattr(storage, "head", unreachable)
        assert look(migrated_database_url, storage, track_id) == "not_arrived"
    assert next_look(db, track_id) is not None


def test_a_cover_still_in_flight_is_waited_for(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)

    def audio_without_cover() -> dict[str, Any]:
        draft = start_upload(client, owner, cover_content_type="image/png")
        assert put(draft["upload"], MP3).status_code == 200
        take_look(db, draft["track"]["id"])
        assert look(migrated_database_url, storage, draft["track"]["id"]) == "cover_in_flight"
        return draft

    draft = audio_without_cover()
    track_id = draft["track"]["id"]
    assert status_of(db, track_id) == ("draft", None)
    wait = next_look(db, track_id)
    assert wait is not None
    assert wait.total_seconds() == about(COVER_GRACE)
    assert put(draft["cover_upload"], PNG).status_code == 200
    assert look(migrated_database_url, storage, track_id) == "finished"
    assert storage.head(cover_upload_key(track_id)) == len(PNG)

    # The client may go on without it.
    other = audio_without_cover()["track"]["id"]
    assert client.post(f"/tracks/{other}/complete", headers=owner).json()["status"] == "uploaded"


def test_a_cover_that_never_comes_does_not_hold_the_upload(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    migrated_database_url: str,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    storage = storage_of(app)
    draft = start_upload(client, bearer(app, create_user(db)), cover_content_type="image/png")
    track_id = draft["track"]["id"]
    assert put(draft["upload"], MP3).status_code == 200
    long_ago = datetime.now(UTC) - COVER_GRACE - timedelta(seconds=1)

    def arrived_long_ago(key: str) -> datetime | None:
        assert key == original_key(track_id)
        return long_ago

    monkeypatch.setattr(storage, "last_modified", arrived_long_ago)
    # The owner touched the draft just now (D-075): the cover may have been picked only now.
    assert look(migrated_database_url, storage, track_id) == "cover_in_flight"
    set_row(db, "UPDATE tracks SET updated_at = :at WHERE id = :id", at=long_ago, id=track_id)
    assert look(migrated_database_url, storage, track_id) == "finished"
    assert status_of(db, track_id) == ("uploaded", None)


def test_the_worker_rejects_as_complete_does(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    draft = start_upload(client, owner, cover_content_type="image/png")
    track_id = draft["track"]["id"]
    assert put(draft["upload"], b"just some text, not a song\n" * 10).status_code == 200
    assert put(draft["cover_upload"], PNG).status_code == 200

    assert look(migrated_database_url, storage, track_id) == "rejected"
    assert status_of(db, track_id) == ("rejected", "not_audio")
    assert storage.head(original_key(track_id)) is None
    assert storage.head(cover_upload_key(track_id)) is None
    assert jobs_for(db, track_id) == []
    # The client that asks afterwards is told why.
    late = client.post(f"/tracks/{track_id}/complete", headers=owner)
    assert late.status_code == 422
    assert late.json()["type"].endswith("/upload-not-audio")


@pytest.mark.parametrize(
    "refusal",
    [
        "UPDATE users SET upload_banned = true WHERE id = :id",
        "UPDATE users SET status = 'banned' WHERE id = :id",
        "DELETE FROM terms_acceptances WHERE user_id = :id",
    ],
)
def test_an_owner_who_may_not_upload_is_left_alone(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str, refusal: str
) -> None:
    owner = create_user(db)
    storage = storage_of(app)
    draft = start_upload(client, bearer(app, owner))
    track_id = draft["track"]["id"]
    assert put(draft["upload"], MP3).status_code == 200
    set_row(db, refusal, id=owner)
    take_look(db, track_id)

    assert client.post(f"/tracks/{track_id}/complete", headers=bearer(app, owner)).is_client_error
    assert look(migrated_database_url, storage, track_id) is None
    assert status_of(db, track_id) == ("draft", None)
    assert jobs_for(db, track_id) == []
    assert next_look(db, track_id) is None


def test_the_periodic_job_finishes_before_it_deletes(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    arrived, missing, renewed, released = (start_upload(client, owner) for _ in range(4))
    pending = start_upload(client, owner, details_pending=True)
    assert put(arrived["upload"], MP3).status_code == 200
    ids = [draft["track"]["id"] for draft in (arrived, missing, renewed, released, pending)]
    for track_id in ids:
        set_row(
            db,
            "UPDATE tracks SET created_at = now() - CAST(:age AS interval), "
            "updated_at = now() - interval '23 hours', "
            "upload_expires_at = now() - interval '23 hours' WHERE id = :id",
            age=DRAFT_TTL + timedelta(hours=1),
            id=track_id,
        )
    # Renewed at the last moment: its link still works.
    set_row(
        db,
        "UPDATE tracks SET upload_expires_at = now() + interval '5 minutes' WHERE id = :id",
        id=ids[2],
    )
    # Upload was pressed a moment ago (D-075); a form that is merely open spares nothing.
    for track_id in ids[3:]:
        set_row(db, "UPDATE tracks SET updated_at = now() WHERE id = :id", id=track_id)

    async def periodic(sessions: Sessions) -> None:
        # The two steps of `tracks.delete_stale_drafts`.
        assert await finish_arrived_uploads(sessions, storage) >= 1
        async with sessions() as session:
            assert await delete_stale_drafts(session, storage) >= 1

    with_sessions(migrated_database_url, periodic)
    assert status_of(db, ids[0]) == ("uploaded", None)
    assert jobs_for(db, ids[0]) == ["todo"]
    with db.connect() as connection:
        left = set(
            connection.execute(
                text("SELECT id::text FROM tracks WHERE id = ANY(CAST(:ids AS uuid[]))"),
                {"ids": ids},
            ).scalars()
        )
    assert left == {ids[0], ids[2], ids[3]}


def test_a_storage_error_on_one_draft_keeps_only_that_draft(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    migrated_database_url: str,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    broken, stale = (start_upload(client, owner)["track"]["id"] for _ in range(2))
    for track_id in (broken, stale):
        set_row(
            db,
            "UPDATE tracks SET created_at = now() - CAST(:age AS interval), "
            "updated_at = now() - interval '23 hours', "
            "upload_expires_at = now() - interval '23 hours' WHERE id = :id",
            age=DRAFT_TTL + timedelta(hours=1),
            id=track_id,
        )
    head = storage.head

    def broken_for_one(key: str) -> int | None:
        if broken in key:
            raise EndpointConnectionError(endpoint_url=key)
        return head(key)

    unchecked: set[UUID] = set()

    async def periodic(sessions: Sessions) -> None:
        # The two steps of `tracks.delete_stale_drafts`, as the job runs them.
        await finish_arrived_uploads(sessions, storage, unchecked)
        async with sessions() as session:
            assert await delete_stale_drafts(session, storage, keep=unchecked) == 1

    with monkeypatch.context() as patch:
        patch.setattr(storage, "head", broken_for_one)
        with_sessions(migrated_database_url, periodic)
    assert unchecked == {UUID(broken)}
    assert status_of(db, broken) == ("draft", None)
    with db.connect() as connection:
        assert (
            connection.execute(
                text("SELECT count(*) FROM tracks WHERE id = CAST(:id AS uuid)"), {"id": stale}
            ).scalar_one()
            == 0
        )
