"""Editing a track, renewing its upload links and discarding a draft (U6, D-075), on Postgres
and S3: what changes where, who may, and what the server does with a draft whose form is open."""

import asyncio
import time
from collections.abc import Iterator
from datetime import UTC, datetime, timedelta
from typing import Any
from uuid import UUID, uuid4

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text

from tests.conftest import bearer, create_user, make_client, make_track, set_row
from tests.database import needs_database
from tests.integration.test_upload_arrival import Sessions, look, next_look, with_sessions
from tests.integration.test_uploads import (
    MP3,
    PNG,
    PROBLEMS,
    FakeProcessor,
    jobs_for,
    make_app,
    put,
    run,
    run_processing,
    start_upload,
    status_of,
    storage_of,
    uploaded_track,
)
from watify.api.problems import ProblemError
from watify.domain.tracks import DRAFT_TTL, FREE_DISCARDS
from watify.storage import cover_upload_key, original_key
from watify.tracks.arrival import finish_arrived_uploads, look_for_upload
from watify.tracks.editing import delete_discarded, update_details

pytestmark = needs_database

AUDIO = {"content_type": "audio/mpeg"}


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return make_app(migrated_database_url)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def found(client: TestClient, query: str) -> list[str]:
    answer = client.get("/search", params={"q": query})
    assert answer.status_code == 200
    return [item["id"] for item in answer.json()["tracks"]["items"]]


def genre_count(client: TestClient, genre: str) -> int:
    genres = client.get("/genres").json()["genres"]
    return next(item["track_count"] for item in genres if item["genre"] == genre)


def exists(db: Engine, table: str, column: str, track_id: str) -> bool:
    with db.connect() as connection:
        return bool(
            connection.execute(
                text(f"SELECT count(*) FROM {table} WHERE {column} = :id"), {"id": track_id}
            ).scalar_one()
        )


# --- PATCH --------------------------------------------------------------------------------


def test_the_owner_edits_a_published_track(app: FastAPI, client: TestClient, db: Engine) -> None:
    user = create_user(db)
    owner = bearer(app, user)
    track_id = str(make_track(db, user))
    old, new, tag = (f"w{uuid4().hex}" for _ in range(3))
    url = f"/tracks/{track_id}"

    edited = client.patch(url, json={"title": old, "description": " Words "}, headers=owner)
    assert edited.status_code == 200, edited.text
    assert (edited.json()["title"], edited.json()["description"]) == (old, "Words")
    assert found(client, old) == [track_id]

    # What is not sent stays; search follows title and tags.
    edited = client.patch(url, json={"title": new, "tags": [tag.upper(), tag]}, headers=owner)
    assert edited.json()["description"] == "Words"
    assert edited.json()["tags"] == [tag]
    assert found(client, old) == []
    assert found(client, new) == [track_id]
    assert found(client, tag) == [track_id]
    cleared = client.patch(url, json={"description": None, "tags": []}, headers=owner).json()
    assert (cleared["title"], cleared["description"], cleared["tags"]) == (new, None, [])
    assert found(client, tag) == []
    assert client.patch(url, json={}, headers=owner).json() == cleared


def test_a_visibility_change_counts_everywhere_at_once(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    user = create_user(db)
    owner, other = bearer(app, user), bearer(app, create_user(db))
    track_id = str(make_track(db, user))
    word = f"w{uuid4().hex}"
    url = f"/tracks/{track_id}"
    client.patch(url, json={"title": word}, headers=owner)
    set_row(db, "INSERT INTO track_overrides (track_id, genre) VALUES (:id, 'Reggae')", id=track_id)
    before = genre_count(client, "Reggae")  # cached by the API from here on

    hidden = client.patch(url, json={"visibility": "private"}, headers=owner)
    assert hidden.json()["visibility"] == "private"
    assert client.get(url, headers=other).status_code == 404
    assert client.get(f"{url}/stream", headers=other).status_code == 404
    assert found(client, word) == []
    assert genre_count(client, "Reggae") == before - 1
    assert client.get(url, headers=owner).status_code == 200

    client.patch(url, json={"visibility": "public"}, headers=owner)
    assert client.get(url, headers=other).status_code == 200
    assert found(client, word) == [track_id]
    assert genre_count(client, "Reggae") == before


@pytest.mark.parametrize(
    ("status", "expected"),
    [
        ("draft", 200),
        ("uploaded", 200),
        ("processing", 200),
        ("ready", 200),
        ("failed", 200),
        ("held_for_review", 200),
        ("rejected", 409),
        ("removed", 409),
    ],
)
def test_editing_by_state(
    app: FastAPI, client: TestClient, db: Engine, status: str, expected: int
) -> None:
    user = create_user(db)
    track_id = str(make_track(db, user, status=status))
    answer = client.patch(f"/tracks/{track_id}", json={"title": "New"}, headers=bearer(app, user))
    assert answer.status_code == expected
    if expected == 409:
        assert answer.json()["type"] == PROBLEMS + "illegal-transition"
        assert answer.json()["track_status"] == status
    else:
        assert (answer.json()["title"], answer.json()["status"]) == ("New", status)


def test_only_the_owner_who_may_upload_edits(app: FastAPI, client: TestClient, db: Engine) -> None:
    user = create_user(db)
    url = f"/tracks/{make_track(db, user)}"
    stranger = bearer(app, create_user(db))
    assert client.patch(url, json={"title": "Mine"}).status_code == 401
    assert client.patch(url, json={"title": "Mine"}, headers=stranger).status_code == 404
    invalid = client.patch(url, json={"title": " "}, headers=bearer(app, user))
    assert invalid.status_code == 422
    set_row(db, "UPDATE users SET upload_banned = true WHERE id = :id", id=user)
    assert client.patch(url, json={"title": "X"}, headers=bearer(app, user)).status_code == 403


def test_publish_when_ready_can_be_chosen_until_processing_ends(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    user = create_user(db)
    owner = bearer(app, user)
    fake = FakeProcessor(storage_of(app), db)

    def edit(track_id: str, value: bool) -> Any:
        return client.patch(
            f"/tracks/{track_id}", json={"publish_when_ready": value}, headers=owner
        )

    # Before: the worker does what the last edit said.
    for first, last, status in ((False, True, "published"), (True, False, "ready")):
        track_id = uploaded_track(app, client, db, user, publish_when_ready=first)
        answer = edit(track_id, last).json()
        assert (answer["status"], answer["publish_when_ready"]) == ("uploaded", last)
        assert run(run_processing(migrated_database_url, storage_of(app), fake, track_id)) == status

    # After: the answer never promises what will not happen any more.
    late = edit(track_id, True).json()
    assert (late["status"], late["publish_when_ready"]) == ("published", True)
    assert late["published_at"] is not None
    refused = edit(track_id, False)
    assert refused.status_code == 409
    assert refused.json()["track_status"] == "published"
    assert client.get(f"/tracks/{track_id}", headers=owner).json()["publish_when_ready"] is True

    # A track a moderator cleared has it on already: an edit that repeats it does not publish.
    cleared = str(make_track(db, user, status="ready"))
    set_row(db, "UPDATE tracks SET publish_when_ready = true WHERE id = :id", id=cleared)
    assert edit(cleared, True).json()["status"] == "ready"


@pytest.mark.parametrize("wanted", [True, False])
def test_an_edit_racing_with_processing_is_answered_truthfully(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str, wanted: bool
) -> None:
    """Edits and the end of processing at once, with the edit at a different moment each time."""
    user = create_user(db)
    fake = FakeProcessor(storage_of(app), db)
    for delay in (0.0, 0.01, 0.02, 0.03, 0.05, 0.08):
        track_id = uploaded_track(app, client, db, user, publish_when_ready=not wanted)

        async def race(
            sessions: Sessions, track_id: str = track_id, delay: float = delay
        ) -> str | None:
            async def edit() -> str | None:
                await asyncio.sleep(delay)
                async with sessions() as session:
                    try:
                        track = await update_details(
                            session,
                            UUID(track_id),
                            user,
                            {"publish_when_ready": wanted},
                            active_model_version="1",
                        )
                    except ProblemError:
                        return None  # 409: already published
                    return track.status.value

            answer, _ = await asyncio.gather(
                edit(), run_processing(migrated_database_url, storage_of(app), fake, track_id)
            )
            return answer

        answer = with_sessions(migrated_database_url, race)
        after = status_of(db, track_id)[0]
        if wanted:
            assert answer is not None
            assert after == "published"
        else:
            # Refused exactly when the track had been published before the edit.
            assert after == ("published" if answer is None else "ready")


# --- a draft whose form is still open -----------------------------------------------------


def test_a_draft_with_pending_details_is_not_finished_by_anyone(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    draft = start_upload(client, owner, title="song.mp3", details_pending=True)
    track_id = draft["track"]["id"]
    url = f"/tracks/{track_id}"
    assert put(draft["upload"], MP3).status_code == 200

    assert next_look(db, track_id) is None
    assert look(migrated_database_url, storage, track_id) is None
    with_sessions(migrated_database_url, lambda s: finish_arrived_uploads(s, storage))
    early = client.post(f"{url}/complete", headers=owner)
    assert early.status_code == 409
    assert early.json()["type"] == PROBLEMS + "upload-details-pending"
    # Editing alone does not release it.
    assert client.patch(url, json={"title": "Half"}, headers=owner).status_code == 200
    assert status_of(db, track_id) == ("draft", None)
    assert next_look(db, track_id) is None

    # The user presses Upload and closes the page: the worker is asked to look.
    pressed = client.patch(
        url,
        json={"title": "Song", "publish_when_ready": True, "details_pending": False},
        headers=owner,
    )
    assert (pressed.json()["title"], pressed.json()["status"]) == ("Song", "draft")
    assert next_look(db, track_id) is not None
    assert look(migrated_database_url, storage, track_id) == "finished"
    assert jobs_for(db, track_id) == ["todo"]


# --- renewing -----------------------------------------------------------------------------


def test_renewing_an_expired_link_keeps_the_track_and_the_quota(
    migrated_database_url: str, db: Engine
) -> None:
    app = make_app(migrated_database_url, upload_url_expires_seconds=1, upload_daily_quota=1)
    owner, stranger = bearer(app, create_user(db)), bearer(app, create_user(db))
    with make_client(app) as client:
        draft = start_upload(client, owner)
        track_id = draft["track"]["id"]
        url = f"/tracks/{track_id}"
        time.sleep(2.5)
        assert put(draft["upload"], MP3).status_code == 403
        assert client.post(f"{url}/complete", headers=owner).status_code == 410

        assert client.post(f"{url}/renew-upload", json=AUDIO, headers=stranger).status_code == 404
        body = {**AUDIO, "cover_content_type": "image/png"}
        answers = [
            client.post(f"{url}/renew-upload", json=body, headers=owner)
            for _ in range(3)  # the quota of 1 is used up, and does not matter
        ]
        assert [answer.status_code for answer in answers] == [200] * 3
        answer = answers[-1].json()
        assert answer["track"]["id"] == track_id
        assert set(answer) == set(draft)
        assert answer["upload"]["expires_at"] > draft["upload"]["expires_at"]
        assert (
            client.post("/tracks", json={"title": "B", **AUDIO}, headers=owner).status_code == 429
        )


def test_a_renewed_link_works_for_audio_and_a_cover_picked_later(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    draft = start_upload(client, owner)
    track_id = draft["track"]["id"]
    assert draft["cover_upload"] is None
    renewed = client.post(
        f"/tracks/{track_id}/renew-upload",
        json={"content_type": "audio/wav", "cover_content_type": "image/png"},
        headers=owner,
    ).json()
    assert put(renewed["upload"], MP3).status_code == 200
    # The cover is now expected.
    assert look(migrated_database_url, storage, track_id) == "cover_in_flight"
    assert put(renewed["cover_upload"], PNG).status_code == 200
    assert look(migrated_database_url, storage, track_id) == "finished"
    assert storage.head(cover_upload_key(track_id)) == len(PNG)

    ended = client.post(f"/tracks/{track_id}/renew-upload", json=AUDIO, headers=owner)
    assert ended.status_code == 409
    assert ended.json()["track_status"] == "uploaded"


def test_a_draft_cannot_be_renewed_for_ever(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner = bearer(app, create_user(db))
    track_id = start_upload(client, owner)["track"]["id"]
    set_row(
        db,
        "UPDATE tracks SET created_at = now() - CAST(:age AS interval) WHERE id = :id",
        age=DRAFT_TTL,
        id=track_id,
    )
    refused = client.post(f"/tracks/{track_id}/renew-upload", json=AUDIO, headers=owner)
    assert refused.status_code == 410
    assert refused.json()["type"] == PROBLEMS + "upload-draft-expired"


# --- discarding ---------------------------------------------------------------------------


def test_a_discarded_draft_leaves_nothing(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    user = create_user(db)
    owner, stranger = bearer(app, user), bearer(app, create_user(db))
    storage = storage_of(app)
    draft = start_upload(client, owner, details_pending=True)
    track_id = draft["track"]["id"]
    url = f"/tracks/{track_id}"
    assert put(draft["upload"], MP3).status_code == 200

    assert client.delete(url).status_code == 401
    assert client.delete(url, headers=stranger).status_code == 404
    # Also without the right to upload: it only takes away.
    set_row(db, "UPDATE users SET upload_banned = true WHERE id = :id", id=user)
    assert client.delete(url, headers=owner).status_code == 204
    assert client.get(url, headers=owner).status_code == 404
    assert client.delete(url, headers=owner).status_code == 404
    assert storage.head(original_key(track_id)) is None
    assert not exists(db, "tracks", "id", track_id)

    # A PUT that was still running stores its file afterwards; the cleanup finds it.
    assert put(draft["upload"], MP3).status_code == 200

    async def cleanup(sessions: Sessions) -> int:
        async with sessions() as session:
            return await delete_discarded(session, storage)

    with_sessions(migrated_database_url, cleanup)
    assert storage.head(original_key(track_id)) == len(MP3)  # not due yet
    set_row(
        db,
        "UPDATE discarded_uploads SET delete_after = now() - interval '1 second' "
        "WHERE track_id = :id",
        id=track_id,
    )
    assert with_sessions(migrated_database_url, cleanup) >= 1
    assert storage.head(original_key(track_id)) is None
    assert not exists(db, "discarded_uploads", "track_id", track_id)


def test_an_upload_being_processed_cannot_be_deleted(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    # Ready and later tracks are deleted, not discarded: test_track_deletion (#122).
    user = create_user(db)
    for status in ("uploaded", "processing"):
        track_id = make_track(db, user, status=status)
        refused = client.delete(f"/tracks/{track_id}", headers=bearer(app, user))
        assert refused.status_code == 409
        assert refused.json()["track_status"] == status


def test_a_few_discarded_drafts_are_free_and_more_count(
    migrated_database_url: str, db: Engine
) -> None:
    app = make_app(migrated_database_url, upload_daily_quota=2)
    owner = bearer(app, create_user(db))
    with make_client(app) as client:

        def pick_and_drop() -> None:
            track_id = start_upload(client, owner)["track"]["id"]
            assert client.delete(f"/tracks/{track_id}", headers=owner).status_code == 204

        for _ in range(FREE_DISCARDS):
            pick_and_drop()
        start_upload(client, owner)  # the quota is still whole
        pick_and_drop()  # this one counts
        refused = client.post("/tracks", json={"title": "C", **AUDIO}, headers=owner)
        assert refused.status_code == 429
        assert 0 < int(refused.headers["Retry-After"]) <= 24 * 3600 + 1


def test_remaining_upload_quota_matches_creation_and_discards(
    migrated_database_url: str, db: Engine
) -> None:
    app = make_app(migrated_database_url, upload_daily_quota=2)
    owner = bearer(app, create_user(db))
    other = bearer(app, create_user(db))
    with make_client(app) as client:

        def quota(headers: dict[str, str]) -> dict[str, Any]:
            response = client.get("/me/upload-quota", headers=headers)
            assert response.status_code == 200, response.text
            return response.json()

        assert client.get("/me/upload-quota").status_code == 401
        start_upload(client, other)
        assert quota(owner) == {"limit": 2, "used": 0, "remaining": 2, "resets_at": None}
        assert quota(other)["used"] == 1

        # Give the first discard a distinct expiry. It opens a slot even though the five
        # newest discards are free: after it expires only five remain in the window.
        oldest = datetime.now(UTC) - timedelta(hours=23)
        for index in range(FREE_DISCARDS + 1):
            track = start_upload(client, owner)["track"]
            if index == 0:
                set_row(
                    db,
                    "UPDATE tracks SET created_at = :at WHERE id = :id",
                    at=oldest,
                    id=track["id"],
                )
            assert quota(owner)["used"] == 1
            assert client.delete(f"/tracks/{track['id']}", headers=owner).status_code == 204
            assert quota(owner)["used"] == int(index == FREE_DISCARDS)

        start_upload(client, owner)
        full = quota(owner)
        assert (full["limit"], full["used"], full["remaining"]) == (2, 2, 0)
        assert datetime.fromisoformat(full["resets_at"]) == oldest + timedelta(hours=24)
        refused = client.post("/tracks", json={"title": "Over quota", **AUDIO}, headers=owner)
        assert refused.status_code == 429
        assert refused.json()["type"] == PROBLEMS + "upload-quota-exceeded"
        assert datetime.fromisoformat(refused.json()["resets_at"]) == datetime.fromisoformat(
            full["resets_at"]
        )
        assert quota(other)["remaining"] == 1


def test_discarding_and_finishing_at_once_end_in_one_of_the_two(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = bearer(app, create_user(db))
    storage = storage_of(app)
    for _ in range(4):
        draft = start_upload(client, owner)
        track_id: str = draft["track"]["id"]
        assert put(draft["upload"], MP3).status_code == 200

        async def race(sessions: Sessions, track_id: str = track_id) -> tuple[Any, int]:
            finished, discarded = await asyncio.gather(
                look_for_upload(sessions, storage, UUID(track_id)),
                asyncio.to_thread(client.delete, f"/tracks/{track_id}", headers=owner),
            )
            return finished, discarded.status_code

        outcome = with_sessions(migrated_database_url, race)
        assert outcome in (("finished", 409), (None, 204))
        assert exists(db, "tracks", "id", track_id) == (outcome[1] == 409)
        assert len(jobs_for(db, track_id)) == (outcome[1] == 409)


def test_a_deleted_account_still_has_its_discarded_objects_cleaned_up(db: Engine) -> None:
    user = create_user(db)
    track_id = str(uuid4())
    set_row(
        db,
        "INSERT INTO discarded_uploads (track_id, owner_id, created_at, delete_after) "
        "VALUES (:id, :owner, now(), now() + CAST(:ttl AS interval))",
        id=track_id,
        owner=user,
        ttl=timedelta(hours=24),
    )
    set_row(db, "DELETE FROM users WHERE id = :id", id=user)
    assert exists(db, "discarded_uploads", "track_id", track_id)
