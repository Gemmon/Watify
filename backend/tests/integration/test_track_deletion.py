"""Owners delete tracks whose upload has ended and change their covers (#122, D-088), on
Postgres and S3: what goes where, what a report keeps, and who may."""

import io
from collections.abc import Iterator
from typing import Any
from uuid import UUID, uuid4

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from PIL import Image
from sqlalchemy import Engine, text

from tests.conftest import bearer, create_user, make_client, make_playlist, make_track, set_row
from tests.database import needs_database
from tests.integration.test_account_deletion import report_open
from tests.integration.test_recs import (
    VERSION,
    direction,
    ids,
    refresh,
    set_embedding,
    set_genre_and_plays,
    shelf,
)
from tests.integration.test_upload_arrival import Sessions, with_sessions
from tests.integration.test_uploads import PNG, make_app, put, storage_of
from watify.storage import Storage, cover_key, cover_upload_key, peaks_key, stream_key
from watify.tracks.covers import process_cover
from watify.tracks.deletion import purge_deleted

pytestmark = needs_database


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return make_app(migrated_database_url)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def count(db: Engine, sql: str, **params: object) -> int:
    with db.connect() as connection:
        return int(connection.execute(text(sql), params).scalar_one())


def add_to_playlist(db: Engine, playlist: UUID, *tracks: UUID) -> None:
    for position, track in enumerate(tracks):
        set_row(
            db,
            "INSERT INTO playlist_tracks (playlist_id, position, track_id) VALUES (:p, :n, :t)",
            p=playlist,
            n=position,
            t=track,
        )


def positions(db: Engine, playlist: UUID) -> list[tuple[int, UUID]]:
    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT position, track_id FROM playlist_tracks WHERE playlist_id = :p "
                "ORDER BY position"
            ),
            {"p": playlist},
        )
        return [(row.position, row.track_id) for row in rows]


def image(color: str = "red", size: int = 600) -> bytes:
    out = io.BytesIO()
    Image.new("RGB", (size, size), color).save(out, "PNG")
    return out.getvalue()


def store(app: FastAPI, key: str, content: bytes = b"x") -> None:
    kind = "application/octet-stream"
    url = storage_of(app).presign_put(key, kind)
    assert httpx.put(url, content=content, headers={"Content-Type": kind}).status_code == 200


# --- deleting -----------------------------------------------------------------------------


def test_the_owner_deletes_a_published_track_everywhere(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, fan = create_user(db), create_user(db)
    track, other = make_track(db, owner), make_track(db, owner)
    set_row(db, "INSERT INTO likes (user_id, track_id) VALUES (:u, :t)", u=fan, t=track)
    playlist = make_playlist(db, fan)
    add_to_playlist(db, playlist, other, track, other)
    store(app, stream_key(str(track)))

    deleted = client.delete(f"/tracks/{track}", headers=bearer(app, owner))

    assert deleted.status_code == 204, deleted.text
    assert count(db, "SELECT count(*) FROM tracks WHERE id = :id", id=track) == 0
    assert count(db, "SELECT count(*) FROM likes WHERE track_id = :id", id=track) == 0
    assert positions(db, playlist) == [(0, other), (1, other)]
    assert storage_of(app).head(stream_key(str(track))) is None
    assert client.get(f"/tracks/{track}", headers=bearer(app, fan)).status_code == 404
    assert client.delete(f"/tracks/{track}", headers=bearer(app, owner)).status_code == 404
    # It stays in the daily quota.
    remembered = "SELECT count(*) FROM discarded_uploads WHERE track_id = :id"
    assert count(db, remembered, id=track) == 1


def test_a_deleted_track_leaves_search_browse_recommendations_and_likes(
    migrated_database_url: str, db: Engine
) -> None:
    app = make_app(migrated_database_url, active_analyzer_version=VERSION)
    owner, fan, listener = create_user(db), create_user(db), create_user(db)
    track, other = make_track(db, owner), make_track(db, owner)
    title = f"Deletion {uuid4().hex}"
    keys = [
        stream_key(str(track)),
        peaks_key(str(track)),
        cover_key(str(track), 512),
        cover_key(str(track), 256),
    ]
    for key in keys:
        store(app, key)
    for seed, item in enumerate((track, other)):
        set_embedding(db, item, direction(700, 0.01, seed))
        set_genre_and_plays(db, item, "Jazz", plays=0)

    with make_client(app) as client:
        as_fan, as_listener = bearer(app, fan), bearer(app, listener)

        def get(path: str, headers: dict[str, str], **params: Any) -> dict[str, Any]:
            response = client.get(path, params=params, headers=headers)
            assert response.status_code == 200, response.text
            body: dict[str, Any] = response.json()
            return body

        def places() -> dict[str, bool]:
            """Where the track shows up, for people who are not its owner."""
            found = get("/search", as_fan, q=title)["tracks"]["items"]
            newest = get("/tracks", as_fan, genre="Jazz", sort="new", limit=100)["items"]
            liked = get("/me/likes", as_fan, limit=50)["items"]
            similar = get(f"/tracks/{other}/similar", as_fan)
            return {
                "search": str(track) in [item["id"] for item in found],
                "browse": str(track) in [item["id"] for item in newest],
                "likes": str(track) in str(liked),
                "similar": str(track) in str(similar),
                "for you": track in ids(shelf(client, as_listener, "for_you")),
            }

        for item in (track, other):
            renamed = client.patch(
                f"/tracks/{item}",
                json={"title": title if item == track else "Kept"},
                headers=bearer(app, owner),
            )
            assert renamed.status_code == 200, renamed.text
            assert client.put(f"/tracks/{item}/like", headers=as_fan).status_code == 204
        assert client.put(f"/tracks/{other}/like", headers=as_listener).status_code == 204
        assert refresh(migrated_database_url, listener)
        assert all(places().values()), places()

        assert client.delete(f"/tracks/{track}", headers=bearer(app, owner)).status_code == 204

        assert not any(places().values()), places()
        # Its counts go with it; the likes of the fan's other track stay counted.
        assert count(db, "SELECT count(*) FROM track_stats WHERE track_id = :id", id=track) == 0
        kept = "SELECT like_count FROM track_stats WHERE track_id = :id"
        assert count(db, kept, id=other) == 2
    assert [key for key in keys if storage_of(app).head(key) is not None] == []


def test_only_the_owner_deletes_and_not_while_it_is_processed(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, stranger = create_user(db), create_user(db)
    published = make_track(db, owner)
    assert client.delete(f"/tracks/{published}", headers=bearer(app, stranger)).status_code == 404
    for status in ("uploaded", "processing", "removed"):
        track = make_track(db, owner, status=status)
        refused = client.delete(f"/tracks/{track}", headers=bearer(app, owner))
        assert refused.status_code == 409
        assert refused.json()["track_status"] == status
    for status in ("ready", "held_for_review", "failed", "rejected"):
        track = make_track(db, owner, status=status)
        assert client.delete(f"/tracks/{track}", headers=bearer(app, owner)).status_code == 204


def test_a_reported_track_is_hidden_and_kept_until_the_report_closes(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner, reporter = create_user(db), create_user(db)
    track = make_track(db, owner)
    report_open(db, reporter, "track", track)
    store(app, stream_key(str(track)))

    assert client.delete(f"/tracks/{track}", headers=bearer(app, owner)).status_code == 204

    with db.connect() as connection:
        row = connection.execute(
            text("SELECT status, status_reason, deleted_at FROM tracks WHERE id = :id"),
            {"id": track},
        ).one()
    assert (row.status, row.status_reason) == ("removed", "deleted_by_owner")
    assert row.deleted_at is not None
    for viewer in (owner, reporter):
        assert client.get(f"/tracks/{track}", headers=bearer(app, viewer)).status_code == 404
    mine = client.get("/me/tracks", headers=bearer(app, owner)).json()["items"]
    assert str(track) not in [item["id"] for item in mine]
    assert storage_of(app).head(stream_key(str(track))) is not None

    storage = storage_of(app)
    assert with_sessions(migrated_database_url, lambda s: _purge(s, storage)) == 0
    set_row(db, "UPDATE reports SET status = 'resolved' WHERE target_id = :t", t=track)
    assert with_sessions(migrated_database_url, lambda s: _purge(s, storage)) == 1
    assert count(db, "SELECT count(*) FROM tracks WHERE id = :id", id=track) == 0
    assert storage.head(stream_key(str(track))) is None


def test_a_kept_track_goes_after_90_days_even_with_the_report_open(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner, reporter = create_user(db), create_user(db)
    track = make_track(db, owner)
    report_open(db, reporter, "track", track)
    assert client.delete(f"/tracks/{track}", headers=bearer(app, owner)).status_code == 204
    set_row(db, "UPDATE tracks SET deleted_at = now() - interval '91 days' WHERE id = :t", t=track)
    storage = storage_of(app)
    assert with_sessions(migrated_database_url, lambda s: _purge(s, storage)) == 1


async def _purge(sessions: Sessions, storage: Storage) -> int:
    async with sessions() as session:
        return await purge_deleted(session, storage)


# --- the cover ----------------------------------------------------------------------------


def test_the_owner_replaces_the_cover_and_the_audio_stays(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = create_user(db)
    track = make_track(db, owner)
    store(app, stream_key(str(track)), b"audio")
    headers = bearer(app, owner)

    target = client.post(
        f"/tracks/{track}/cover", json={"content_type": "image/png"}, headers=headers
    )
    assert target.status_code == 200, target.text
    assert put(target.json(), image()).status_code == 200
    done = client.post(f"/tracks/{track}/cover/complete", headers=headers)
    assert done.status_code == 200, done.text
    assert done.json()["cover_processing"] is True

    storage = storage_of(app)
    assert with_sessions(migrated_database_url, lambda s: process_cover(s, storage, track))

    answer = client.get(f"/tracks/{track}", headers=headers).json()
    assert answer["cover_processing"] is False
    served = httpx.get(answer["media"]["cover_512_url"])
    assert served.status_code == 200
    assert Image.open(io.BytesIO(served.content)).size == (512, 512)
    assert storage.head(cover_upload_key(str(track))) is None
    assert storage.read_start(stream_key(str(track)), 10) == b"audio"

    # A second cover keeps the same object keys, so clients cache by its version (D-088).
    first = answer["media"]["cover_version"]
    assert first
    target = client.post(
        f"/tracks/{track}/cover", json={"content_type": "image/png"}, headers=headers
    )
    assert put(target.json(), image("blue")).status_code == 200
    assert client.post(f"/tracks/{track}/cover/complete", headers=headers).status_code == 200
    assert with_sessions(migrated_database_url, lambda s: process_cover(s, storage, track))
    again = client.get(f"/tracks/{track}", headers=headers).json()
    assert again["media"]["cover_version"] not in (None, first)


def test_a_new_cover_leaves_the_peaks_and_the_analysis_alone(
    app: FastAPI, client: TestClient, db: Engine, migrated_database_url: str
) -> None:
    owner = create_user(db)
    track = make_track(db, owner)
    set_genre_and_plays(db, track, "Jazz", plays=0)
    set_embedding(db, track, direction(701))
    for kind, key in (("stream", stream_key(str(track))), ("peaks", peaks_key(str(track)))):
        store(app, key, kind.encode())
        set_row(
            db,
            "INSERT INTO track_files (track_id, kind, storage_key) VALUES (:t, :kind, :key)",
            t=track,
            kind=kind,
            key=key,
        )

    def sound() -> list[str]:
        """Every row about the track's audio, as text."""
        with db.connect() as connection:
            return [
                row
                for table in ("track_files", "track_analysis", "track_embeddings_discogs_effnet")
                for row in connection.execute(
                    text(
                        f"SELECT to_jsonb(r)::text FROM {table} r WHERE track_id = :t "
                        "AND coalesce(to_jsonb(r)->>'kind', '') <> 'cover' ORDER BY 1"
                    ),
                    {"t": track},
                ).scalars()
            ]

    before = sound()
    assert len(before) == 4
    headers = bearer(app, owner)
    target = client.post(
        f"/tracks/{track}/cover", json={"content_type": "image/png"}, headers=headers
    )
    assert put(target.json(), image()).status_code == 200
    assert client.post(f"/tracks/{track}/cover/complete", headers=headers).status_code == 200
    storage = storage_of(app)
    assert with_sessions(migrated_database_url, lambda s: process_cover(s, storage, track))

    assert count(db, "SELECT count(*) FROM track_files WHERE track_id = :id", id=track) == 4
    assert sound() == before
    assert storage.read_start(stream_key(str(track)), 10) == b"stream"
    assert storage.read_start(peaks_key(str(track)), 10) == b"peaks"


def test_a_cover_that_is_not_an_image_is_refused(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner = create_user(db)
    track = make_track(db, owner)
    headers = bearer(app, owner)
    early = client.post(f"/tracks/{track}/cover/complete", headers=headers)
    assert early.status_code == 409
    target = client.post(
        f"/tracks/{track}/cover", json={"content_type": "image/png"}, headers=headers
    )
    assert put(target.json(), b"not an image at all").status_code == 200
    refused = client.post(f"/tracks/{track}/cover/complete", headers=headers)
    assert refused.status_code == 422
    assert storage_of(app).head(cover_upload_key(str(track))) is None


def test_the_owner_removes_the_cover_and_others_cannot_touch_it(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, stranger = create_user(db), create_user(db)
    track = make_track(db, owner)
    for size in (512, 256):
        key = cover_key(str(track), size)
        store(app, key, PNG)
        set_row(
            db,
            "INSERT INTO track_files (track_id, kind, variant, storage_key) "
            "VALUES (:t, 'cover', :v, :k)",
            t=track,
            v=str(size),
            k=key,
        )
    other = bearer(app, stranger)
    assert client.delete(f"/tracks/{track}/cover", headers=other).status_code == 404
    body = {"content_type": "image/png"}
    assert client.post(f"/tracks/{track}/cover", json=body, headers=other).status_code == 404

    assert client.delete(f"/tracks/{track}/cover", headers=bearer(app, owner)).status_code == 204
    answer = client.get(f"/tracks/{track}", headers=bearer(app, owner)).json()
    assert answer["media"]["cover_512_url"] is None
    assert storage_of(app).head(cover_key(str(track), 512)) is None


def test_a_draft_changes_its_cover_through_renew_upload(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner = create_user(db)
    draft = make_track(db, owner, status="draft")
    refused = client.post(
        f"/tracks/{draft}/cover", json={"content_type": "image/png"}, headers=bearer(app, owner)
    )
    assert refused.status_code == 409
