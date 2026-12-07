"""For you, the taste vector, onboarding genres and impressions against Postgres (#25, D-058).

The tests share the session's migrated database with other modules, so every embedding and
analysis row here is written under a model version of this module's own: other tests'
tracks can show up only as popular candidates without an embedding, never near a taste.
"""

import asyncio
import uuid
from collections import Counter
from collections.abc import Callable, Coroutine, Iterator
from datetime import UTC, datetime, timedelta
from types import SimpleNamespace
from typing import Any, cast
from uuid import UUID

import numpy as np
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import (
    BACKEND_OPTIONS,
    bearer,
    block,
    create_user,
    make_client,
    make_settings,
    make_track,
    set_row,
)
from tests.database import needs_database
from watify import queue
from watify.api import create_app
from watify.domain.recs import TASTE_HALF_LIFE
from watify.recs import impressions, jobs, taste
from watify.recs.similar import decode_halfvec
from watify.settings import Settings

pytestmark = needs_database

VERSION = f"recs-test-{uuid.uuid4().hex[:8]}"
DIMS = 1280


def direction(i: int, noise: float = 0.0, seed: int = 0) -> list[float]:
    """Unit-ish vector along axis i, plus a little deterministic noise."""
    rng = np.random.default_rng(seed)
    vector = rng.uniform(-noise, noise, DIMS)
    vector[i] += 1.0
    return [float(x) for x in vector]


def set_embedding(db: Engine, track: UUID, vector: list[float]) -> None:
    set_row(
        db,
        "INSERT INTO track_embeddings_discogs_effnet (track_id, model_version, embedding) "
        "VALUES (:t, :mv, CAST(:v AS halfvec))",
        t=track,
        mv=VERSION,
        v="[" + ",".join(f"{x:.5f}" for x in vector) + "]",
    )


def track_near(
    db: Engine, owner: UUID, axis: int, seed: int, noise: float = 0.01, **kwargs: Any
) -> UUID:
    track = make_track(db, owner, **kwargs)
    set_embedding(db, track, direction(axis, noise, seed))
    return track


def set_genre_and_plays(db: Engine, track: UUID, genre: str, plays: int) -> None:
    set_row(
        db,
        "INSERT INTO track_analysis (track_id, analyzer, model_id, model_version, top_genre) "
        "VALUES (:t, 'test', 'test', :mv, :g)",
        t=track,
        mv=VERSION,
        g=genre,
    )
    set_row(
        db,
        "INSERT INTO track_stats (track_id, play_count, like_count) VALUES (:t, :p, 0)",
        t=track,
        p=plays,
    )


@pytest.fixture
def settings(migrated_database_url: str) -> Settings:
    return make_settings(database_url=migrated_database_url, active_analyzer_version=VERSION)


@pytest.fixture
def api(settings: Settings) -> Iterator[tuple[FastAPI, TestClient]]:
    app = create_app(settings)
    with make_client(app, raise_server_exceptions=False) as client:
        yield app, client


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


def in_session[T](url: str, work: Callable[[AsyncSession], Coroutine[Any, Any, T]]) -> T:
    async def go() -> T:
        engine = create_async_engine(url)
        try:
            async with async_sessionmaker[AsyncSession](engine)() as session:
                result = await work(session)
                await session.commit()
                return result
        finally:
            await engine.dispose()

    return run(go())


def refresh(url: str, user: UUID) -> bool:
    return in_session(url, lambda s: taste.refresh_taste(s, user, model_version=VERSION))


def stored_taste(db: Engine, user: UUID) -> np.ndarray[Any, np.dtype[np.float32]] | None:
    with db.connect() as connection:
        data = connection.execute(
            text(
                "SELECT halfvec_send(taste) FROM user_taste "
                "WHERE user_id = :u AND model_version = :mv"
            ),
            {"u": user, "mv": VERSION},
        ).scalar_one_or_none()
    return decode_halfvec(bytes(data)) if data is not None else None


def listen(db: Engine, user: UUID, track: UUID, reason: str, *, at: datetime | None = None) -> None:
    at = at or datetime.now(UTC)
    for event, listened, why in (("start", None, None), ("end", 60_000, reason)):
        set_row(
            db,
            "INSERT INTO listen_events (user_id, track_id, event, position_ms, listened_ms,"
            " reason, source, client_event_id, occurred_at)"
            " VALUES (:u, :t, :e, 0, :l, :r, 'track', :c, :at)",
            u=user,
            t=track,
            e=event,
            l=listened,
            r=why,
            c=uuid.uuid4(),
            at=at,
        )


def like(db: Engine, user: UUID, track: UUID, *, at: datetime | None = None) -> None:
    set_row(
        db,
        "INSERT INTO likes (user_id, track_id, created_at) VALUES (:u, :t, :at)",
        u=user,
        t=track,
        at=at or datetime.now(UTC),
    )


def shelf(
    client: TestClient, headers: dict[str, str], name: str, limit: int = 20
) -> dict[str, Any]:
    response = client.get(
        "/me/recommendations", params={"shelf": name, "limit": limit}, headers=headers
    )
    assert response.status_code == 200, response.text
    body: dict[str, Any] = response.json()
    assert body["shelf"] == name
    return body


def ids(body: dict[str, Any]) -> list[UUID]:
    return [UUID(item["track"]["id"]) for item in body["items"]]


# --- onboarding genres --------------------------------------------------------------------


def test_onboarding_genres_need_three_known_genres(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    user = create_user(db, accept_terms=False)
    headers = bearer(app, user)
    url = "/me/onboarding-genres"
    assert client.get(url).status_code == 401
    assert client.get(url, headers=headers).json() == {"genres": []}

    for bad in (["Rock", "Jazz"], ["Rock", "rock", "Jazz"], ["Rock", "Jazz", "Polka"]):
        response = client.put(url, json={"genres": bad}, headers=headers)
        assert response.status_code == 422, bad
        assert response.headers["content-type"].startswith("application/problem+json")

    response = client.put(url, json={"genres": ["rock", "hip hop", "JAZZ"]}, headers=headers)
    assert response.status_code == 200, response.text
    assert response.json() == {"genres": ["Hip Hop", "Jazz", "Rock"]}
    client.put(url, json={"genres": ["Jazz", "Pop", "Latin", "Blues"]}, headers=headers)
    assert client.get(url, headers=headers).json() == {"genres": ["Blues", "Jazz", "Latin", "Pop"]}


# --- taste --------------------------------------------------------------------------------


def test_the_taste_vector_weighs_likes_completions_and_skips(
    db: Engine, migrated_database_url: str
) -> None:
    owner = create_user(db)
    listener = create_user(db)
    liked = track_near(db, owner, 0, seed=1, noise=0.0)
    completed = track_near(db, owner, 1, seed=2, noise=0.0)
    skipped = track_near(db, owner, 2, seed=3, noise=0.0)
    old = track_near(db, owner, 3, seed=4, noise=0.0)
    like(db, listener, liked)
    listen(db, listener, completed, "complete")
    listen(db, listener, skipped, "skip")
    # Two half-lives ago: a quarter of a completion.
    listen(db, listener, old, "complete", at=datetime.now(UTC) - 2 * TASTE_HALF_LIFE)
    listen(db, listener, old, "stop")  # neither complete nor skip: no signal

    assert refresh(migrated_database_url, listener)
    vector = stored_taste(db, listener)
    assert vector is not None
    unit = vector / np.linalg.norm(vector)
    expected = np.array([3.0, 1.0, -0.5, 0.25]) / np.linalg.norm([3.0, 1.0, -0.5, 0.25])
    assert unit[:4].tolist() == pytest.approx(expected.tolist(), abs=0.03)

    # Only skips left: no taste at all, and a stored one is removed.
    set_row(db, "DELETE FROM likes WHERE user_id = :u", u=listener)
    set_row(
        db,
        "DELETE FROM listen_events WHERE user_id = :u AND reason = 'complete'",
        u=listener,
    )
    assert not refresh(migrated_database_url, listener)
    assert stored_taste(db, listener) is None


def test_rolled_up_days_count_as_signals(db: Engine, migrated_database_url: str) -> None:
    owner = create_user(db)
    listener = create_user(db)
    track = track_near(db, owner, 5, seed=5)
    set_row(
        db,
        "INSERT INTO listen_daily (day, user_id, track_id, plays, completions, skips) "
        "VALUES (current_date - 200, :u, :t, 3, 3, 0)",
        u=listener,
        t=track,
    )
    assert refresh(migrated_database_url, listener)
    vector = stored_taste(db, listener)
    assert vector is not None
    assert int(np.argmax(vector)) == 5


def jobs_for(db: Engine, user: UUID) -> list[str]:
    with db.connect() as connection:
        return list(
            connection.execute(
                text(
                    "SELECT status::text FROM procrastinate_jobs "
                    "WHERE task_name = :kind AND args->>'user_id' = :u"
                ),
                {"kind": taste.REFRESH_TASTE, "u": str(user)},
            ).scalars()
        )


def test_likes_and_listen_batches_queue_one_taste_refresh(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    owner = create_user(db)
    listener = create_user(db)
    headers = bearer(app, listener)
    track = make_track(db, owner)

    def batch(*events: dict[str, Any]) -> None:
        response = client.post("/listens", json={"events": list(events)}, headers=headers)
        assert response.status_code == 200, response.text

    def event(kind: str, **extra: Any) -> dict[str, Any]:
        return {
            "client_event_id": str(uuid.uuid4()),
            "track_id": str(track),
            "event": kind,
            "position_ms": 0,
            "source": "recs:for_you",
            "occurred_at": datetime.now(UTC).isoformat(),
            **extra,
        }

    batch(event("start"))
    batch(event("end", listened_ms=1000, reason="stop"))
    assert jobs_for(db, listener) == []  # nothing that changes a taste

    batch(event("start"), event("end", listened_ms=200_000, reason="complete"))
    assert jobs_for(db, listener) == ["todo"]
    batch(event("end", listened_ms=2_000, reason="skip"))
    assert client.put(f"/tracks/{track}/like", headers=headers).status_code == 204
    assert client.delete(f"/tracks/{track}/like", headers=headers).status_code == 204
    assert jobs_for(db, listener) == ["todo"]  # one waiting job per user


# --- shelves ------------------------------------------------------------------------------


def test_for_you_blends_taste_follows_and_popular_and_leaves_out_what_it_must(
    api: tuple[FastAPI, TestClient], db: Engine, migrated_database_url: str
) -> None:
    app, client = api
    listener = create_user(db)
    headers = bearer(app, listener)
    uploaders = [create_user(db) for _ in range(4)]
    near = [track_near(db, uploaders[i % 4], 10, seed=100 + i) for i in range(12)]
    far = [track_near(db, uploaders[i % 4], 20, seed=200 + i) for i in range(4)]
    history = [track_near(db, uploaders[0], 10, seed=300 + i) for i in range(3)]
    for track in history:
        listen(db, listener, track, "complete")
    liked_near = track_near(db, uploaders[1], 10, seed=400)
    like(db, listener, liked_near)
    own = track_near(db, listener, 10, seed=500)
    blocked = create_user(db)
    blocked_track = track_near(db, blocked, 10, seed=600)
    block(db, listener, blocked)
    private = track_near(db, uploaders[2], 10, seed=700, visibility="private")
    followed = create_user(db)
    set_row(db, "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b)",
            a=listener, b=followed)  # fmt: skip
    followed_new = track_near(db, followed, 30, seed=800)
    followed_old = track_near(db, followed, 30, seed=801)
    set_row(
        db,
        "UPDATE tracks SET published_at = now() - interval '60 days' WHERE id = :t",
        t=followed_old,
    )
    assert refresh(migrated_database_url, listener)

    body = shelf(client, headers, "for_you", limit=20)
    got = ids(body)
    sources = {UUID(item["track"]["id"]): item["sources"] for item in body["items"]}
    assert got[0] in near and "taste" in sources[got[0]]
    assert set(near) & set(got[:8]) == set(got[:8])  # taste first; 4 uploaders, 2 each
    owners = Counter(item["track"]["owner_id"] for item in body["items"])
    assert max(owners.values()) <= 2
    assert followed_new in got and "followed" in sources[followed_new]
    for hidden in (*history, liked_near, own, blocked_track, private):
        assert hidden not in got
    # Older than 30 days: no longer a followed upload (it may still come as popular).
    assert "followed" not in sources.get(followed_old, [])
    assert not set(far) & set(got[:8])

    # Every item is an impression, in answer order.
    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT position, track_id FROM rec_impressions "
                "WHERE user_id = :u AND shelf = 'for_you' ORDER BY position"
            ),
            {"u": listener},
        ).all()
    assert [(r.position, r.track_id) for r in rows] == list(enumerate(got))

    # A play started from the shelf is its click.
    started = datetime.now(UTC) - timedelta(minutes=1)
    response = client.post(
        "/listens",
        json={
            "events": [
                {
                    "client_event_id": str(uuid.uuid4()),
                    "track_id": str(got[0]),
                    "event": "start",
                    "position_ms": 0,
                    "source": "recs:for_you",
                    "occurred_at": datetime.now(UTC).isoformat(),
                }
            ]
        },
        headers=headers,
    )
    assert response.status_code == 200
    stats = {
        s.shelf: s
        for s in in_session(migrated_database_url, lambda s: impressions.shelf_stats(s, started))
    }
    assert stats["for_you"].impressions >= len(got)
    assert stats["for_you"].clicked >= 1

    # Now that it was played, it is a recent play and leaves the shelf.
    assert got[0] not in ids(shelf(client, headers, "for_you"))


def test_because_you_listened_starts_from_the_last_completed_track(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    listener = create_user(db)
    headers = bearer(app, listener)
    assert shelf(client, headers, "because_you_listened") == {
        "shelf": "because_you_listened",
        "because": None,
        "items": [],
    }
    uploaders = [create_user(db) for _ in range(3)]
    earlier = track_near(db, uploaders[0], 40, seed=900)
    latest = track_near(db, uploaders[0], 41, seed=901)
    near_latest = [track_near(db, uploaders[i % 3], 41, seed=910 + i) for i in range(5)]
    for i in range(5):
        track_near(db, uploaders[i % 3], 40, seed=920 + i)  # near the earlier one
    listen(db, listener, earlier, "complete", at=datetime.now(UTC) - timedelta(hours=2))
    listen(db, listener, latest, "complete")
    listen(db, listener, near_latest[0], "skip")  # skipped, not completed, and recent

    body = shelf(client, headers, "because_you_listened", limit=10)
    assert body["because"]["id"] == str(latest)
    got = ids(body)
    assert set(near_latest[1:]) <= set(got)
    assert latest not in got and near_latest[0] not in got and earlier not in got
    assert set(got[:4]) <= set(near_latest)
    assert all(item["sources"] == ["similar"] for item in body["items"])


def test_popular_in_genres_follows_the_onboarding_genres(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    listener = create_user(db)
    headers = bearer(app, listener)
    genres = ["Latin", "Blues", "Children's"]
    assert (
        client.put("/me/onboarding-genres", json={"genres": genres}, headers=headers).status_code
        == 200
    )
    uploaders = [create_user(db) for _ in range(3)]
    picks: list[UUID] = []
    for i in range(9):
        track = make_track(db, uploaders[i % 3])
        set_genre_and_plays(db, track, genres[i % 3], plays=1_000_000 - i)
        picks.append(track)
    other_genre = make_track(db, uploaders[0])
    set_genre_and_plays(db, other_genre, "Non-Music", plays=2_000_000)

    body = shelf(client, headers, "popular_in_genres", limit=20)
    got = ids(body)
    assert other_genre not in got
    mine = [track for track in got if track in picks]
    # Most played first, at most two per uploader.
    assert mine == [picks[i] for i in range(6)]
    assert all(item["sources"] == ["popular"] for item in body["items"])

    # A new user without a taste: For you is these popular tracks (and nothing near).
    cold = ids(shelf(client, headers, "for_you", limit=20))
    assert [track for track in cold if track in picks] == [picks[i] for i in range(6)]


def test_more_like_this_logs_impressions_for_a_signed_in_viewer(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    viewer = create_user(db)
    uploaders = [create_user(db) for _ in range(3)]
    source = track_near(db, uploaders[0], 50, seed=1000)
    for i in range(4):
        track_near(db, uploaders[i % 3], 50, seed=1001 + i)
    anonymous = client.get(f"/tracks/{source}/similar")
    assert anonymous.status_code == 200 and anonymous.json()["items"]
    response = client.get(f"/tracks/{source}/similar", headers=bearer(app, viewer))
    shown = [UUID(item["track"]["id"]) for item in response.json()["items"]]
    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT position, track_id FROM rec_impressions "
                "WHERE user_id = :u AND shelf = 'more_like_this' ORDER BY position"
            ),
            {"u": viewer},
        ).all()
    assert [(r.position, r.track_id) for r in rows] == list(enumerate(shown))


def test_the_nightly_job_refreshes_tastes_and_drops_old_impressions(
    db: Engine, settings: Settings, migrated_database_url: str
) -> None:
    owner = create_user(db)
    listener = create_user(db)
    gone = create_user(db)
    track = track_near(db, owner, 60, seed=1100)
    like(db, listener, track)
    # A stale taste whose signals are gone is removed.
    set_row(
        db,
        "INSERT INTO user_taste (user_id, model_version, taste) "
        "VALUES (:u, :mv, CAST(:v AS halfvec))",
        u=gone,
        mv=VERSION,
        v="[" + ",".join(f"{x:.3f}" for x in direction(61)) + "]",
    )
    set_row(
        db,
        "INSERT INTO rec_impressions (user_id, shelf, position, track_id, shown_at) VALUES "
        "(:u, 'for_you', 0, :t, now() - interval '200 days'), (:u, 'for_you', 1, :t, now())",
        u=listener,
        t=track,
    )

    async def nightly() -> dict[str, int]:
        engine = create_async_engine(migrated_database_url)
        try:
            resources = queue.WorkerResources(
                settings=settings, sessionmaker=async_sessionmaker[AsyncSession](engine)
            )
            context = SimpleNamespace(additional_context={queue.RESOURCES_KEY: resources})
            return await jobs.nightly_job(cast(queue.JobContext, context))
        finally:
            await engine.dispose()

    result = run(nightly())
    assert result["impressions_deleted"] >= 1
    taste_vector = stored_taste(db, listener)
    assert taste_vector is not None and int(np.argmax(taste_vector)) == 60
    assert stored_taste(db, gone) is None
    with db.connect() as connection:
        left = connection.execute(
            text("SELECT position FROM rec_impressions WHERE user_id = :u"), {"u": listener}
        ).scalars()
        assert list(left) == [1]
