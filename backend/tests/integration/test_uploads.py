"""Uploads and the track state machine against Postgres and S3 (#9).

Covers draft → uploaded → processing → ready → published through the API and the
processing hook, the rejected paths (over 200 MB, not audio, expired upload URL), the
per-user daily quota, the terms gate, visibility, idempotent repeats, processing
outcomes, publishing without a further request (D-082), and the stale-draft cleanup.
"""

import asyncio
import time
from collections.abc import Coroutine, Iterator
from typing import Any
from uuid import UUID, uuid4

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import (
    BACKEND_OPTIONS,
    bearer,
    create_user,
    make_client,
    make_settings,
    s3_settings,
    set_row,
)
from tests.database import needs_database
from watify.api import create_app
from watify.domain.tracks import MAX_UPLOAD_BYTES, RejectReason, TrackStatus
from watify.storage import Storage, cover_key, original_key, peaks_key, stream_key, track_prefix
from watify.tracks.jobs import delete_stale_drafts
from watify.tracks.processing import (
    Ready,
    Rejected,
    StoredFile,
    TrackProcessor,
    TrackToProcess,
    process_track,
)

pytestmark = needs_database

PROBLEMS = "https://watify.app/problems/"
# An MPEG-1 layer III frame header, then filler: enough for the signature check.
MP3 = b"ID3\x04\x00\x00\x00\x00\x00\x00" + b"\xff\xfb\x90\x64" + bytes(2000)
PNG = b"\x89PNG\r\n\x1a\n" + bytes(100)


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


def make_app(database_url: str, **overrides: Any) -> FastAPI:
    app = create_app(make_settings(database_url=database_url, **s3_settings(), **overrides))
    storage: Storage = app.state.storage
    storage.ensure_bucket()
    return app


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return make_app(migrated_database_url)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def storage_of(app: FastAPI) -> Storage:
    storage: Storage = app.state.storage
    return storage


def start_upload(client: TestClient, headers: dict[str, str], **body: Any) -> dict[str, Any]:
    payload: dict[str, Any] = {"title": "Night drive", "content_type": "audio/mpeg"}
    payload.update(body)
    path = "/tracks/multipart" if "size_bytes" in payload else "/tracks"
    response = client.post(path, json=payload, headers=headers)
    assert response.status_code == 201, response.text
    return response.json()


def put(target: dict[str, Any], content: bytes) -> httpx.Response:
    assert target["method"] == "PUT"
    return httpx.put(target["url"], content=content, headers=target["headers"])


def status_of(db: Engine, track_id: str) -> tuple[str, str | None]:
    with db.connect() as connection:
        row = connection.execute(
            text("SELECT status, status_reason FROM tracks WHERE id = :id"), {"id": track_id}
        ).one()
    return row.status, row.status_reason


def jobs_for(db: Engine, track_id: str) -> list[str]:
    with db.connect() as connection:
        return list(
            connection.execute(
                text(
                    "SELECT status::text FROM procrastinate_jobs "
                    "WHERE task_name = 'tracks.process_track' AND args->>'track_id' = :id"
                ),
                {"id": track_id},
            ).scalars()
        )


class FakeProcessor:
    """Stands in for #10's transcoder: writes the files, records the state it saw."""

    def __init__(self, storage: Storage, db: Engine) -> None:
        self.storage = storage
        self.db = db
        self.seen: list[str] = []

    def _write(self, key: str, content: bytes, content_type: str) -> None:
        response = httpx.put(
            self.storage.presign_put(key, content_type, expires=60),
            content=content,
            headers={"Content-Type": content_type},
        )
        assert response.status_code == 200

    async def process(self, track: TrackToProcess) -> Ready | Rejected:
        self.seen.append(status_of(self.db, str(track.track_id))[0])
        key = str(track.track_id)
        assert track.original_key == original_key(key)
        self._write(stream_key(key), b"stream", "audio/mp4")
        self._write(peaks_key(key), b"[0.1, 0.5]", "application/json")
        files = [
            StoredFile("stream", stream_key(key), size_bytes=6),
            StoredFile("peaks", peaks_key(key), size_bytes=10),
        ]
        if self.storage.head(track.cover_upload_key) is not None:
            for size in (512, 256):
                self._write(cover_key(key, size), b"RIFF0000WEBP", "image/webp")
                files.append(StoredFile("cover", cover_key(key, size), variant=str(size)))
        return Ready(duration_ms=180_000, files=files)


async def run_processing(
    database_url: str,
    storage: Storage,
    processor: TrackProcessor | None,
    track_id: str,
    *,
    last_attempt: bool = False,
) -> TrackStatus | None:
    engine = create_async_engine(database_url)
    try:
        sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
        return await process_track(
            sessions, storage, processor, UUID(track_id), last_attempt=last_attempt
        )
    finally:
        await engine.dispose()


def test_upload_goes_from_draft_to_published(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    other = bearer(app, create_user(db))
    storage = storage_of(app)

    draft = start_upload(client, owner, tags=["House", "night"], cover_content_type="image/png")
    track = draft["track"]
    track_id = track["id"]
    assert track["status"] == "draft"
    assert track["tags"] == ["house", "night"]
    assert draft["upload"]["headers"] == {"Content-Type": "audio/mpeg"}
    assert draft["cover_upload"]["headers"] == {"Content-Type": "image/png"}
    # Only the owner sees an unpublished track.
    assert client.get(f"/tracks/{track_id}", headers=owner).json()["status"] == "draft"
    assert client.get(f"/tracks/{track_id}").status_code == 404
    assert client.get(f"/tracks/{track_id}", headers=other).status_code == 404

    # Completing before the file arrived: 409, still a draft.
    early = client.post(f"/tracks/{track_id}/complete", headers=owner)
    assert early.status_code == 409
    assert early.json()["type"] == PROBLEMS + "upload-not-found"
    # The pinned content type is part of the signature.
    assert httpx.put(
        draft["upload"]["url"], content=MP3, headers={"Content-Type": "audio/wav"}
    ).status_code in (400, 403)

    assert put(draft["upload"], MP3).status_code == 200
    assert put(draft["cover_upload"], PNG).status_code == 200
    # Someone else cannot complete it.
    assert client.post(f"/tracks/{track_id}/complete", headers=other).status_code == 404

    completed = client.post(f"/tracks/{track_id}/complete", headers=owner)
    assert completed.status_code == 200, completed.text
    assert completed.json()["status"] == "uploaded"
    assert jobs_for(db, track_id) == ["todo"]
    with db.connect() as connection:
        size = connection.execute(
            text("SELECT size_bytes FROM track_files WHERE track_id = :id AND kind = 'original'"),
            {"id": track_id},
        ).scalar_one()
    assert size == len(MP3)
    # A retry after success answers the same state and queues nothing new.
    again = client.post(f"/tracks/{track_id}/complete", headers=owner)
    assert again.status_code == 200
    assert again.json()["status"] == "uploaded"
    assert jobs_for(db, track_id) == ["todo"]
    # Not ready yet: publishing is refused.
    early_publish = client.post(f"/tracks/{track_id}/publish", headers=owner)
    assert early_publish.status_code == 409
    assert early_publish.json()["type"] == PROBLEMS + "illegal-transition"

    processor = FakeProcessor(storage, db)
    status = run(run_processing(migrated_database_url, storage, processor, track_id))
    assert processor.seen == ["processing"]
    assert status is TrackStatus.READY
    # A repeated job leaves a processed track alone.
    assert run(run_processing(migrated_database_url, storage, processor, track_id)) == "ready"
    assert processor.seen == ["processing"]
    # Ready before the analysis, which is queued as its own job (D-051).
    pending = client.get(f"/tracks/{track_id}", headers=owner).json()
    assert (pending["status"], pending["analysis_status"]) == ("ready", "pending")
    with db.connect() as connection:
        analyze_jobs = connection.execute(
            text(
                "SELECT count(*) FROM procrastinate_jobs "
                "WHERE task_name = 'tracks.analyze_track' AND args->>'track_id' = :id"
            ),
            {"id": track_id},
        ).scalar_one()
    assert analyze_jobs == 1

    with db.begin() as connection:
        connection.execute(
            text(
                "INSERT INTO track_analysis (track_id, analyzer, model_id, model_version, bpm, "
                "key, scale, top_genre) VALUES (:id, 'test', 'test', '1', 124, 'A', 'minor', "
                "'Electronic')"
            ),
            {"id": track_id},
        )
    ready = client.get(f"/tracks/{track_id}", headers=owner).json()
    assert ready["status"] == "ready"
    assert ready["analysis_status"] == "done"
    assert ready["duration_ms"] == 180_000
    assert ready["analysis"]["bpm"] == 124
    assert ready["analysis"]["top_genre"] == "Electronic"
    media = ready["media"]
    assert media["expires_at"] is not None
    assert httpx.get(media["peaks_url"]).content == b"[0.1, 0.5]"
    assert media["cover_512_url"] and media["cover_256_url"]
    assert client.get(f"/tracks/{track_id}").status_code == 404

    assert client.post(f"/tracks/{track_id}/publish", headers=other).status_code == 404
    published = client.post(f"/tracks/{track_id}/publish", headers=owner)
    assert published.status_code == 200
    assert published.json()["status"] == "published"
    published_at = published.json()["published_at"]
    assert published_at is not None
    republished = client.post(f"/tracks/{track_id}/publish", headers=owner).json()
    assert republished["published_at"] == published_at

    public = client.get(f"/tracks/{track_id}")
    assert public.status_code == 200
    assert public.json()["status"] == "published"
    assert public.json()["status_reason"] is None
    assert client.get(f"/tracks/{track_id}", headers=other).status_code == 200

    # A private track stays the owner's, published or not.
    with db.begin() as connection:
        connection.execute(
            text("UPDATE tracks SET visibility = 'private' WHERE id = :id"), {"id": track_id}
        )
    assert client.get(f"/tracks/{track_id}").status_code == 404
    assert client.get(f"/tracks/{track_id}", headers=other).status_code == 404
    assert client.get(f"/tracks/{track_id}", headers=owner).status_code == 200
    storage.delete_prefix(track_prefix(track_id))


def test_a_file_over_200_mb_is_rejected_and_deleted(
    app: FastAPI, client: TestClient, db: Engine, monkeypatch: pytest.MonkeyPatch
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    draft = start_upload(client, owner)
    track_id = draft["track"]["id"]
    assert put(draft["upload"], MP3).status_code == 200

    real_head = storage.head

    def oversized_head(key: str) -> int | None:
        # Uploading 200 MB in a test is slow: the object is small, HEAD reports it larger.
        return MAX_UPLOAD_BYTES + 1 if key == original_key(track_id) else real_head(key)

    monkeypatch.setattr(storage, "head", oversized_head)
    response = client.post(f"/tracks/{track_id}/complete", headers=owner)
    assert response.status_code == 422
    assert response.json()["type"] == PROBLEMS + "upload-too-large"
    assert status_of(db, track_id) == ("rejected", "too_large")
    assert real_head(original_key(track_id)) is None
    assert jobs_for(db, track_id) == []

    # Repeating the call repeats the answer; the owner sees why.
    repeat = client.post(f"/tracks/{track_id}/complete", headers=owner)
    assert repeat.json()["type"] == PROBLEMS + "upload-too-large"
    shown = client.get(f"/tracks/{track_id}", headers=owner).json()
    assert (shown["status"], shown["status_reason"]) == ("rejected", "too_large")
    assert client.post(f"/tracks/{track_id}/publish", headers=owner).status_code == 409


def test_a_file_that_is_not_audio_is_rejected_and_deleted(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner = bearer(app, create_user(db))
    # Declared as something other than audio: refused before any URL is signed.
    refused = client.post(
        "/tracks", json={"title": "Photo", "content_type": "image/png"}, headers=owner
    )
    assert refused.status_code == 422

    draft = start_upload(client, owner)
    track_id = draft["track"]["id"]
    assert put(draft["upload"], b"just some text, not a song\n" * 10).status_code == 200
    response = client.post(f"/tracks/{track_id}/complete", headers=owner)
    assert response.status_code == 422
    assert response.json()["type"] == PROBLEMS + "upload-not-audio"
    assert status_of(db, track_id) == ("rejected", "not_audio")
    assert storage_of(app).head(original_key(track_id)) is None
    assert jobs_for(db, track_id) == []


def test_an_expired_upload_url_is_refused(migrated_database_url: str, db: Engine) -> None:
    app = make_app(migrated_database_url, upload_url_expires_seconds=1)
    owner = bearer(app, create_user(db))
    with make_client(app) as client:
        draft = start_upload(client, owner)
        track_id = draft["track"]["id"]
        time.sleep(2.5)

        late_put = put(draft["upload"], MP3)
        assert late_put.status_code == 403
        assert storage_of(app).head(original_key(track_id)) is None

        response = client.post(f"/tracks/{track_id}/complete", headers=owner)
        assert response.status_code == 410
        assert response.json()["type"] == PROBLEMS + "upload-url-expired"
        # The draft waits for the stale-draft cleanup.
        assert status_of(db, track_id) == ("draft", None)


def test_the_daily_quota_limits_new_uploads_per_user(
    migrated_database_url: str, db: Engine
) -> None:
    app = make_app(migrated_database_url, upload_daily_quota=2)
    first, second = bearer(app, create_user(db)), bearer(app, create_user(db))
    with make_client(app) as client:
        start_upload(client, first)
        start_upload(client, first)
        refused = client.post(
            "/tracks", json={"title": "Third", "content_type": "audio/mpeg"}, headers=first
        )
        assert refused.status_code == 429
        problem = refused.json()
        assert problem["type"] == PROBLEMS + "upload-quota-exceeded"
        assert problem["quota"] == 2
        assert 0 < int(refused.headers["Retry-After"]) <= 24 * 3600 + 1
        # Another user has their own quota.
        start_upload(client, second)


def test_uploading_needs_a_signed_in_user_with_current_terms(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    body = {"title": "Song", "content_type": "audio/mpeg"}
    assert client.post("/tracks", json=body).status_code == 401
    no_terms = bearer(app, create_user(db, accept_terms=False))
    refused = client.post("/tracks", json=body, headers=no_terms)
    assert refused.status_code == 403
    assert refused.json()["type"] == PROBLEMS + "terms-not-accepted"
    bad_token = {"Authorization": "Bearer not-a-token"}
    read = client.get("/tracks/00000000-0000-0000-0000-000000000000", headers=bad_token)
    assert read.status_code == 401


class RejectingProcessor:
    async def process(self, track: TrackToProcess) -> Ready | Rejected:
        del track
        return Rejected(RejectReason.TOO_LONG)


class FailingProcessor:
    def __init__(self) -> None:
        self.calls = 0

    async def process(self, track: TrackToProcess) -> Ready | Rejected:
        del track
        self.calls += 1
        raise RuntimeError("ffmpeg crashed")


class HoldingProcessor:
    async def process(self, track: TrackToProcess) -> Ready | Rejected:
        del track
        return Ready(duration_ms=180_000, hold_reason="duplicate")


def uploaded_track(
    app: FastAPI, client: TestClient, db: Engine, user: UUID | None = None, **body: Any
) -> str:
    owner = bearer(app, user or create_user(db))
    draft = start_upload(client, owner, **body)
    assert put(draft["upload"], MP3).status_code == 200
    response = client.post(f"/tracks/{draft['track']['id']}/complete", headers=owner)
    assert response.status_code == 200
    return draft["track"]["id"]


def test_processing_outcomes(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)

    # Without a processor (until #10) the track waits in `uploaded`.
    waiting = uploaded_track(app, client, db)
    assert run(run_processing(migrated_database_url, storage, None, waiting)) == "uploaded"
    assert status_of(db, waiting) == ("uploaded", None)

    # The worker rejects: every object goes, the original row keeps no key.
    rejected = uploaded_track(app, client, db)
    outcome = run(run_processing(migrated_database_url, storage, RejectingProcessor(), rejected))
    assert outcome is TrackStatus.REJECTED
    assert status_of(db, rejected) == ("rejected", "too_long")
    assert storage.head(original_key(rejected)) is None
    with db.connect() as connection:
        key, deleted_at = connection.execute(
            text(
                "SELECT storage_key, object_deleted_at FROM track_files "
                "WHERE track_id = :id AND kind = 'original'"
            ),
            {"id": rejected},
        ).one()
    assert key is None and deleted_at is not None

    # A crash is retried (the track stays `processing`); the last attempt marks it failed.
    failing = uploaded_track(app, client, db)
    processor = FailingProcessor()
    with pytest.raises(RuntimeError):
        run(run_processing(migrated_database_url, storage, processor, failing))
    assert status_of(db, failing) == ("processing", None)
    with pytest.raises(RuntimeError):
        run(run_processing(migrated_database_url, storage, processor, failing, last_attempt=True))
    assert status_of(db, failing) == ("failed", "processing_error")
    assert processor.calls == 2

    # An admin retry of the job starts over from `failed`.
    fake = FakeProcessor(storage, db)
    assert run(run_processing(migrated_database_url, storage, fake, failing)) == "ready"
    assert fake.seen == ["processing"]

    # A job for a deleted track does nothing.
    assert (
        run(
            run_processing(
                migrated_database_url, storage, fake, "00000000-0000-0000-0000-000000000000"
            )
        )
        is None
    )
    for track_id in (waiting, failing):
        storage.delete_prefix(track_prefix(track_id))


def analyze_jobs(db: Engine, track_id: str) -> list[str]:
    with db.connect() as connection:
        return list(
            connection.execute(
                text(
                    "SELECT status::text FROM procrastinate_jobs "
                    "WHERE task_name = 'tracks.analyze_track' AND args->>'track_id' = :id"
                ),
                {"id": track_id},
            ).scalars()
        )


def test_publish_when_ready_publishes_without_a_further_request(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    user = create_user(db)
    owner, other = bearer(app, user), bearer(app, create_user(db))
    storage = storage_of(app)
    title = f"Selfpublished {uuid4().hex}"
    track_id = uploaded_track(app, client, db, user, title=title, publish_when_ready=True)
    before = client.get(f"/tracks/{track_id}", headers=owner).json()
    assert before["publish_when_ready"] is True
    assert (before["status"], before["published_at"]) == ("uploaded", None)
    assert client.get("/search", params={"q": title}).json()["tracks"]["items"] == []

    fake = FakeProcessor(storage, db)
    assert run(run_processing(migrated_database_url, storage, fake, track_id)) == "published"

    track = client.get(f"/tracks/{track_id}", headers=other).json()
    assert track["status"] == "published"
    assert track["published_at"] is not None
    # Like `status_reason`, the setting is the owner's only.
    assert track["publish_when_ready"] is None
    found = client.get("/search", params={"q": title}).json()["tracks"]["items"]
    assert [item["id"] for item in found] == [track_id]
    # The analysis is still queued, as for any ready track (D-051).
    assert analyze_jobs(db, track_id) == ["todo"]

    # The job again (a worker that died after the commit), or Publish, changes nothing.
    assert run(run_processing(migrated_database_url, storage, fake, track_id)) == "published"
    assert fake.seen == ["processing"]
    again = client.post(f"/tracks/{track_id}/publish", headers=owner)
    assert again.status_code == 200
    assert again.json()["published_at"] == track["published_at"]
    storage.delete_prefix(track_prefix(track_id))


def test_a_track_waits_for_its_owner_unless_they_asked(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    user = create_user(db)
    fake = FakeProcessor(storage, db)
    for body in ({}, {"publish_when_ready": False}):
        track_id = uploaded_track(app, client, db, user, **body)
        assert run(run_processing(migrated_database_url, storage, fake, track_id)) == "ready"
        track = client.get(f"/tracks/{track_id}", headers=bearer(app, user)).json()
        assert (track["publish_when_ready"], track["published_at"]) == (False, None)
        storage.delete_prefix(track_prefix(track_id))


def test_held_rejected_and_failed_tracks_are_not_published_by_themselves(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)

    def upload() -> str:
        return uploaded_track(app, client, db, publish_when_ready=True)

    held = upload()
    for _ in range(2):  # a repeated job does not publish it either
        outcome = run(run_processing(migrated_database_url, storage, HoldingProcessor(), held))
        assert outcome is TrackStatus.HELD_FOR_REVIEW
    assert status_of(db, held) == ("held_for_review", "duplicate")

    rejected = upload()
    run(run_processing(migrated_database_url, storage, RejectingProcessor(), rejected))
    assert status_of(db, rejected) == ("rejected", "too_long")

    failing = upload()
    for last_attempt in (False, True):
        with pytest.raises(RuntimeError):
            run(
                run_processing(
                    migrated_database_url,
                    storage,
                    FailingProcessor(),
                    failing,
                    last_attempt=last_attempt,
                )
            )
    assert status_of(db, failing) == ("failed", "processing_error")

    with db.connect() as connection:
        published = connection.execute(
            text("SELECT count(*) FROM tracks WHERE id = ANY(:ids) AND published_at IS NOT NULL"),
            {"ids": [UUID(held), UUID(rejected), UUID(failing)]},
        ).scalar_one()
    assert published == 0
    for track_id in (held, failing):
        storage.delete_prefix(track_prefix(track_id))


@pytest.mark.parametrize("out_of_retries", [False, True])
def test_a_retried_job_publishes_once_it_succeeds(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    migrated_database_url: str,
    out_of_retries: bool,
) -> None:
    """A retry by the queue, and one by an admin after the track became `failed`."""
    storage = storage_of(app)
    track_id = uploaded_track(app, client, db, publish_when_ready=True)
    with pytest.raises(RuntimeError):
        run(
            run_processing(
                migrated_database_url,
                storage,
                FailingProcessor(),
                track_id,
                last_attempt=out_of_retries,
            )
        )
    assert status_of(db, track_id)[0] == ("failed" if out_of_retries else "processing")

    fake = FakeProcessor(storage, db)
    assert run(run_processing(migrated_database_url, storage, fake, track_id)) == "published"
    assert status_of(db, track_id) == ("published", None)
    assert analyze_jobs(db, track_id) == ["todo"]
    storage.delete_prefix(track_prefix(track_id))


@pytest.mark.parametrize(
    ("change", "refused"),
    [
        ("UPDATE users SET upload_banned = true WHERE id = :id", 403),
        ("UPDATE users SET status = 'banned' WHERE id = :id", 401),
        # As when a new version of the terms came out during processing.
        ("DELETE FROM terms_acceptances WHERE user_id = :id", 403),
    ],
    ids=["upload-banned", "account-banned", "terms-not-accepted"],
)
def test_the_track_of_an_owner_who_may_not_publish_stays_ready(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    migrated_database_url: str,
    change: str,
    refused: int,
) -> None:
    storage = storage_of(app)
    user = create_user(db)
    track_id = uploaded_track(app, client, db, user, publish_when_ready=True)
    set_row(db, change, id=user)

    fake = FakeProcessor(storage, db)
    assert run(run_processing(migrated_database_url, storage, fake, track_id)) == "ready"
    assert status_of(db, track_id) == ("ready", None)
    assert analyze_jobs(db, track_id) == ["todo"]
    # The worker and the endpoint apply the same rule.
    by_hand = client.post(f"/tracks/{track_id}/publish", headers=bearer(app, user))
    assert by_hand.status_code == refused
    storage.delete_prefix(track_prefix(track_id))


def test_stale_drafts_are_deleted_with_their_objects(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    stale = start_upload(client, owner)
    fresh = start_upload(client, owner)
    for draft in (stale, fresh):
        assert put(draft["upload"], MP3).status_code == 200
    stale_id, fresh_id = stale["track"]["id"], fresh["track"]["id"]
    with db.begin() as connection:
        connection.execute(
            text(
                "UPDATE tracks SET created_at = now() - interval '25 hours', "
                "upload_expires_at = now() - interval '24 hours 45 minutes', "
                "updated_at = now() - interval '25 hours' WHERE id = :id"
            ),
            {"id": stale_id},
        )

    async def cleanup() -> int:
        engine = create_async_engine(migrated_database_url)
        try:
            async with async_sessionmaker[AsyncSession](engine)() as session:
                return await delete_stale_drafts(session, storage)
        finally:
            await engine.dispose()

    assert run(cleanup()) >= 1
    with db.connect() as connection:
        ids = set(
            connection.execute(
                text("SELECT id::text FROM tracks WHERE id IN (:a, :b)"),
                {"a": stale_id, "b": fresh_id},
            ).scalars()
        )
    assert ids == {fresh_id}
    assert storage.head(original_key(stale_id)) is None
    assert storage.head(original_key(fresh_id)) == len(MP3)
    assert run(cleanup()) == 0
    storage.delete_prefix(track_prefix(fresh_id))
