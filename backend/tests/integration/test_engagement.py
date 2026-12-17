"""Likes, listen events, play counts and the nightly roll-up against Postgres (#18, D-042)."""

import asyncio
import uuid
from collections.abc import Callable, Coroutine, Iterator
from datetime import UTC, datetime
from typing import Any
from uuid import UUID

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text
from sqlalchemy import event as sql_event
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import BACKEND_OPTIONS, bearer, block, create_user, make_client, make_settings
from tests.database import needs_database
from watify.api import create_app
from watify.engagement import service
from watify.tracks import stats as track_stats

pytestmark = needs_database


@pytest.fixture
def api(migrated_database_url: str) -> Iterator[tuple[FastAPI, TestClient]]:
    app = create_app(make_settings(database_url=migrated_database_url))
    with make_client(app, raise_server_exceptions=False) as client:
        yield app, client


def create_track(
    db: Engine, owner: UUID, *, status: str = "published", visibility: str = "public"
) -> UUID:
    with db.begin() as connection:
        track_id: UUID = connection.execute(
            text(
                "INSERT INTO tracks (owner_id, title, status, visibility, published_at,"
                " duration_ms) VALUES (:owner, 'A track', :status, :visibility, now(), 200000)"
                " RETURNING id"
            ),
            {"owner": owner, "status": status, "visibility": visibility},
        ).scalar_one()
    return track_id


def event(track: UUID, kind: str = "start", **overrides: Any) -> dict[str, Any]:
    body: dict[str, Any] = {
        "client_event_id": str(uuid.uuid4()),
        "track_id": str(track),
        "event": kind,
        "position_ms": 0,
        "source": "search",
        "occurred_at": datetime.now(UTC).isoformat(),
    }
    if kind == "end":
        body |= {"listened_ms": 45_000, "reason": "complete", "position_ms": 45_000}
    body.update(overrides)
    return body


def post_listens(
    client: TestClient, headers: dict[str, str], *events: dict[str, Any]
) -> dict[str, Any]:
    response = client.post("/listens", json={"events": list(events)}, headers=headers)
    assert response.status_code == 200, response.text
    result: dict[str, Any] = response.json()
    return result


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


def in_session[T](url: str, work: Callable[[AsyncSession], Coroutine[Any, Any, T]]) -> T:
    async def go() -> T:
        engine = create_async_engine(url)
        try:
            async with async_sessionmaker[AsyncSession](engine)() as session:
                return await work(session)
        finally:
            await engine.dispose()

    return run(go())


def scalar(db: Engine, sql: str, **params: Any) -> Any:
    with db.connect() as connection:
        return connection.execute(text(sql), params).scalar_one()


def stats(db: Engine, track: UUID) -> tuple[int, int]:
    with db.connect() as connection:
        row = connection.execute(
            text("SELECT play_count, like_count FROM track_stats WHERE track_id = :t"), {"t": track}
        ).one()
    return row.play_count, row.like_count


# Likes


def test_like_unlike_and_list(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    owner = create_user(db)
    fan = bearer(app, create_user(db))
    first, second, third = (create_track(db, owner) for _ in range(3))

    for track in (first, second, third):
        assert client.put(f"/tracks/{track}/like", headers=fan).status_code == 204
    # Liking again changes nothing.
    assert client.put(f"/tracks/{first}/like", headers=fan).status_code == 204
    page = client.get("/me/likes?limit=2", headers=fan).json()
    assert [item["track"]["id"] for item in page["items"]] == [str(third), str(second)]
    assert page["next_cursor"] is not None
    assert page["items"][0]["liked_at"]
    assert page["items"][0]["track"]["stats"] == {"likes": 1, "plays": 0, "updated_at": None}
    assert client.get(f"/tracks/{first}").json()["stats"]["likes"] == 1
    rest = client.get(f"/me/likes?limit=2&cursor={page['next_cursor']}", headers=fan).json()
    assert [item["track"]["id"] for item in rest["items"]] == [str(first)]
    assert rest["next_cursor"] is None

    assert client.delete(f"/tracks/{second}/like", headers=fan).status_code == 204
    assert client.delete(f"/tracks/{second}/like", headers=fan).status_code == 204
    ids = [i["track"]["id"] for i in client.get("/me/likes", headers=fan).json()["items"]]
    assert ids == [str(third), str(first)]
    assert client.get(f"/tracks/{second}").json()["stats"]["likes"] == 0


def test_blocks_and_bans_leave_public_counts_intact(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    owner, fan = create_user(db), create_user(db)
    track = create_track(db, owner)
    assert client.put(f"/tracks/{track}/like", headers=bearer(app, fan)).status_code == 204
    block(db, owner, fan)
    assert client.get(f"/tracks/{track}", headers=bearer(app, fan)).status_code == 404
    with db.begin() as connection:
        connection.execute(text("UPDATE users SET status = 'banned' WHERE id = :id"), {"id": fan})
    public = client.get(f"/tracks/{track}").json()["stats"]
    assert public == {"likes": 1, "plays": 0, "updated_at": None}
    assert client.get(f"/tracks/{track}", headers=bearer(app, owner)).json()["stats"] == public


@pytest.mark.parametrize("same_user", [True, False])
def test_concurrent_likes_and_unlikes(
    db: Engine, migrated_database_url: str, same_user: bool
) -> None:
    first = create_user(db)
    second = first if same_user else create_user(db)
    track = create_track(db, create_user(db))

    async def race() -> None:
        engine = create_async_engine(migrated_database_url)
        sessions = async_sessionmaker[AsyncSession](engine)

        async def change(
            action: Callable[[AsyncSession, UUID, UUID], Coroutine[Any, Any, None]], user: UUID
        ) -> None:
            async with sessions() as session:
                await action(session, user, track)
                await session.commit()

        try:
            async with asyncio.timeout(10):
                await asyncio.gather(change(service.like, first), change(service.like, second))
                assert stats(db, track) == (0, 1 if same_user else 2)
                await asyncio.gather(change(service.unlike, first), change(service.unlike, second))
        finally:
            await engine.dispose()

    run(race())
    assert stats(db, track) == (0, 0)


@pytest.mark.parametrize("like_first", [True, False])
def test_recount_and_like_overlap(db: Engine, migrated_database_url: str, like_first: bool) -> None:
    fan = create_user(db)
    track = create_track(db, create_user(db))
    with db.begin() as connection:
        connection.execute(
            text("INSERT INTO track_stats (track_id, like_count) VALUES (:id, 0)"), {"id": track}
        )

    async def race() -> None:
        engine = create_async_engine(migrated_database_url)
        sessions = async_sessionmaker[AsyncSession](engine)

        async def add_like(session: AsyncSession) -> None:
            await service.like(session, fan, track)
            await session.commit()

        try:
            async with sessions() as first, sessions() as second, asyncio.timeout(10):
                first_pid = (await first.execute(text("SELECT pg_backend_pid()"))).scalar_one()
                second_pid = (await second.execute(text("SELECT pg_backend_pid()"))).scalar_one()
                if like_first:
                    await service.like(first, fan, track)
                else:
                    await track_stats.lock_writes(first)
                async with asyncio.TaskGroup() as group:
                    work = service.refresh_track_stats(second) if like_first else add_like(second)
                    pending = group.create_task(work)
                    while not pending.done():
                        blockers = (
                            await first.execute(
                                text("SELECT pg_blocking_pids(:pid)"), {"pid": second_pid}
                            )
                        ).scalar_one()
                        if first_pid in blockers:
                            break
                        await asyncio.sleep(0.01)
                    assert not pending.done(), "the second writer must wait for the first"
                    if like_first:
                        await first.commit()
                    else:
                        await service.refresh_track_stats(first)
        finally:
            await engine.dispose()

    run(race())
    assert stats(db, track) == (0, 1)


@pytest.mark.parametrize("path", ["/search", "/me/tracks"])
def test_track_pages_read_stats_without_per_track_sql(
    api: tuple[FastAPI, TestClient], db: Engine, path: str
) -> None:
    app, client = api
    owner = create_user(db)
    title = f"stats{uuid.uuid4().hex}"
    ids = [create_track(db, owner) for _ in range(21)]
    with db.begin() as connection:
        connection.execute(
            text(
                "UPDATE tracks SET title = :title, search_document = to_tsvector('simple', :title) "
                "WHERE owner_id = :owner"
            ),
            {"title": title, "owner": owner},
        )
        connection.execute(
            text(
                "INSERT INTO track_stats (track_id, play_count, like_count) "
                "SELECT id, 17, 4 FROM tracks WHERE owner_id = :owner"
            ),
            {"owner": owner},
        )

    statements: list[str] = []

    def count(_connection: Any, _cursor: Any, statement: str, *_args: Any) -> None:
        statements.append(statement)

    engine = app.state.engine.sync_engine
    sql_event.listen(engine, "before_cursor_execute", count)
    try:
        counts: list[int] = []
        for limit in (2, 20):
            params = {"limit": str(limit)}
            if path == "/search":
                params["q"] = title
            statements.clear()
            response = client.get(path, params=params, headers=bearer(app, owner))
            assert response.status_code == 200, response.text
            page = response.json()
            if path == "/search":
                page = page["tracks"]
            assert len(page["items"]) == limit
            assert {item["id"] for item in page["items"]} <= {str(track) for track in ids}
            assert all(
                item["stats"] == {"likes": 4, "plays": 17, "updated_at": None}
                for item in page["items"]
            )
            assert sum("plays_counted_at" in sql for sql in statements) == 1
            counts.append(len(statements))
        assert counts[0] == counts[1]
    finally:
        sql_event.remove(engine, "before_cursor_execute", count)


def test_likes_follow_visibility_and_need_a_session(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    owner = create_user(db)
    fan = bearer(app, create_user(db))
    hidden = create_track(db, owner, visibility="private")
    draft = create_track(db, owner, status="draft")
    shown = create_track(db, owner)

    assert client.put(f"/tracks/{hidden}/like", headers=fan).status_code == 404
    assert client.put(f"/tracks/{draft}/like", headers=fan).status_code == 404
    assert client.put(f"/tracks/{uuid.uuid4()}/like", headers=fan).status_code == 404
    assert client.put(f"/tracks/{shown}/like").status_code == 401
    assert client.delete(f"/tracks/{shown}/like").status_code == 401
    assert client.get("/me/likes").status_code == 401

    # The owner may like their own private track; a track that later goes private
    # disappears from other people's lists but the like stays.
    assert client.put(f"/tracks/{shown}/like", headers=fan).status_code == 204
    with db.begin() as connection:
        connection.execute(
            text("UPDATE tracks SET visibility = 'private' WHERE id = :t"), {"t": shown}
        )
    assert client.get("/me/likes", headers=fan).json()["items"] == []
    assert client.get(f"/tracks/{shown}").status_code == 404
    assert client.get(f"/tracks/{draft}", headers=fan).status_code == 404
    assert client.get(f"/tracks/{shown}", headers=bearer(app, owner)).json()["stats"]["likes"] == 1
    assert scalar(db, "SELECT count(*) FROM likes WHERE track_id = :t", t=shown) == 1
    assert client.delete(f"/tracks/{shown}/like", headers=fan).status_code == 204
    assert scalar(db, "SELECT count(*) FROM likes WHERE track_id = :t", t=shown) == 0


# Listen events


def test_batched_start_and_end_events_are_stored(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    listener = create_user(db)
    headers = bearer(app, listener)
    track = create_track(db, create_user(db))

    result = post_listens(
        client,
        headers,
        event(track, "start", source="recs:for_you"),
        event(track, "end", listened_ms=31_000, reason="skip", source="recs:for_you"),
    )
    assert result == {"accepted": 2, "duplicates": 0, "ignored": 0}
    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT event, listened_ms, reason, source FROM listen_events "
                "WHERE user_id = :u ORDER BY event"
            ),
            {"u": listener},
        ).all()
    assert [tuple(row) for row in rows] == [
        ("end", 31_000, "skip", "recs:for_you"),
        ("start", None, None, "recs:for_you"),
    ]


def test_a_resent_batch_is_not_counted_twice(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    listener = create_user(db)
    headers = bearer(app, listener)
    track = create_track(db, create_user(db))
    batch = [event(track, "start"), event(track, "end")]

    assert post_listens(client, headers, *batch) == {"accepted": 2, "duplicates": 0, "ignored": 0}
    assert post_listens(client, headers, *batch) == {"accepted": 0, "duplicates": 2, "ignored": 0}
    # A partly new batch: only the new event is stored, one id twice in a batch counts once.
    fresh = event(track, "end")
    assert post_listens(client, headers, batch[0], fresh, fresh) == {
        "accepted": 1,
        "duplicates": 2,
        "ignored": 0,
    }
    assert scalar(db, "SELECT count(*) FROM listen_events WHERE user_id = :u", u=listener) == 3

    # The key is per user: another user may send the same id.
    other = create_user(db)
    assert post_listens(client, bearer(app, other), batch[0])["accepted"] == 1


def test_events_for_hidden_tracks_are_ignored_not_fatal(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    headers = bearer(app, create_user(db))
    owner = create_user(db)
    shown = create_track(db, owner)
    hidden = create_track(db, owner, visibility="private")

    result = post_listens(client, headers, event(shown), event(hidden), event(uuid.uuid4()))
    assert result == {"accepted": 1, "duplicates": 0, "ignored": 2}


def test_listen_events_are_validated(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    headers = bearer(app, create_user(db))
    track = create_track(db, create_user(db))
    bad: list[dict[str, Any]] = [
        event(track, "end", listened_ms=None),
        event(track, "end", reason=None),
        event(track, "end", reason="exit"),
        event(track, "end", listened_ms=-1),
        event(track, "start", listened_ms=10),
        event(track, "start", reason="stop"),
        event(track, "start", source="radio"),
        event(track, "start", source="recs:nonsense"),
        event(track, "start", position_ms=-5),
        event(track, "start", event="progress"),
        event(track, "start", occurred_at="2026-12-04T10:00:00"),
    ]
    for body in bad:
        response = client.post("/listens", json={"events": [body]}, headers=headers)
        assert response.status_code == 422, body
    for events in ([], [event(track)] * 101):
        assert client.post("/listens", json={"events": events}, headers=headers).status_code == 422
    assert client.post("/listens", json={"events": [event(track)]}).status_code == 401
    assert scalar(db, "SELECT count(*) FROM listen_events WHERE track_id = :t", t=track) == 0


# Listening history


def at(minute: int) -> str:
    return datetime(2026, 12, 1, 12, minute, tzinfo=UTC).isoformat()


def history(client: TestClient, headers: dict[str, str], query: str = "") -> dict[str, Any]:
    response = client.get(f"/me/history{query}", headers=headers)
    assert response.status_code == 200, response.text
    page: dict[str, Any] = response.json()
    return page


def test_history_lists_starts_newest_first_and_folds_repeats(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    owner = create_user(db)
    listener = create_user(db)
    fan = bearer(app, listener)
    first, second, third = (create_track(db, owner) for _ in range(3))

    post_listens(
        client,
        fan,
        event(first, occurred_at=at(0)),
        event(first, "end", occurred_at=at(1)),
        event(second, occurred_at=at(2)),
        # A pause and a replay of the same track are one entry, at the latest start.
        event(second, occurred_at=at(3)),
        event(second, occurred_at=at(4)),
        event(first, occurred_at=at(5)),
        event(third, occurred_at=at(6)),
    )
    # Another listener's history is not mixed in.
    post_listens(client, bearer(app, create_user(db)), event(first, occurred_at=at(7)))

    page = history(client, fan, "?limit=2")
    assert [item["track"]["id"] for item in page["items"]] == [str(third), str(first)]
    assert page["items"][0]["played_at"] == at(6).replace("+00:00", "Z")
    assert page["next_cursor"] is not None
    rest = history(client, fan, f"?limit=2&cursor={page['next_cursor']}")
    assert [item["track"]["id"] for item in rest["items"]] == [str(second), str(first)]
    assert rest["items"][0]["played_at"] == at(4).replace("+00:00", "Z")
    assert rest["next_cursor"] is None

    # A new listen arriving between pages leaves the cursor valid.
    post_listens(client, fan, event(third, occurred_at=at(8)))
    again = history(client, fan, f"?limit=2&cursor={page['next_cursor']}")
    assert again["items"] == rest["items"]


def test_history_follows_visibility_and_needs_a_session(
    api: tuple[FastAPI, TestClient], db: Engine
) -> None:
    app, client = api
    owner = create_user(db)
    fan = bearer(app, create_user(db))
    shown, later_private = create_track(db, owner), create_track(db, owner)

    post_listens(
        client,
        fan,
        event(shown, occurred_at=at(0)),
        event(later_private, occurred_at=at(1)),
        event(shown, occurred_at=at(2)),
    )
    with db.begin() as connection:
        connection.execute(
            text("UPDATE tracks SET visibility = 'private' WHERE id = :t"), {"t": later_private}
        )

    # The hidden track goes, and the starts around it fold into one entry.
    items = history(client, fan)["items"]
    assert [item["track"]["id"] for item in items] == [str(shown)]
    assert client.get("/me/history").status_code == 401
    assert client.get("/me/history?cursor=nope", headers=fan).status_code == 400


# Play counts


def test_only_listens_of_thirty_seconds_count_as_plays(
    api: tuple[FastAPI, TestClient], db: Engine, migrated_database_url: str
) -> None:
    app, client = api
    owner = create_user(db)
    track = create_track(db, owner)
    quiet = create_track(db, owner)
    fan_id = create_user(db)
    fan = bearer(app, fan_id)

    post_listens(
        client,
        fan,
        event(track, "start"),
        event(track, "end", listened_ms=29_999, reason="skip"),
        event(track, "end", listened_ms=30_000, reason="stop"),
        event(track, "end", listened_ms=200_000, reason="complete"),
        event(quiet, "start"),
        event(quiet, "end", listened_ms=5_000, reason="skip"),
    )
    assert client.put(f"/tracks/{track}/like", headers=fan).status_code == 204

    in_session(migrated_database_url, service.refresh_track_stats)
    assert stats(db, track) == (2, 1)
    assert not _has_stats(db, quiet)
    counted = client.get(f"/tracks/{track}").json()["stats"]
    assert counted["plays"] == 2
    assert counted["updated_at"] is not None
    assert client.get(f"/tracks/{quiet}").json()["stats"] == {
        "likes": 0,
        "plays": 0,
        "updated_at": None,
    }

    # Unliking changes only the like count, before the next recount.
    assert client.delete(f"/tracks/{track}/like", headers=fan).status_code == 204
    assert client.get(f"/tracks/{track}").json()["stats"] == {**counted, "likes": 0}
    in_session(migrated_database_url, service.refresh_track_stats)
    in_session(migrated_database_url, service.refresh_track_stats)
    assert stats(db, track) == (2, 0)


def _has_stats(db: Engine, track: UUID) -> bool:
    return bool(scalar(db, "SELECT count(*) FROM track_stats WHERE track_id = :t", t=track))


# Nightly: close, roll up


def test_a_start_without_an_end_is_closed_after_a_day(
    api: tuple[FastAPI, TestClient], db: Engine, migrated_database_url: str
) -> None:
    app, client = api
    listener = create_user(db)
    headers = bearer(app, listener)
    track = create_track(db, create_user(db))
    orphan, finished, recent = event(track), event(track), event(track)
    closing = event(track, "end")
    post_listens(client, headers, orphan, finished, recent, closing)
    with db.begin() as connection:
        for client_event_id, hours in (
            (orphan["client_event_id"], 25),
            (finished["client_event_id"], 26),
            # Its end came two minutes after `finished` started, long before `orphan`.
            (closing["client_event_id"], 26),
        ):
            connection.execute(
                text(
                    "UPDATE listen_events SET received_at = now() - make_interval(hours => :h), "
                    "occurred_at = now() - make_interval(hours => :h) "
                    "WHERE client_event_id = :id"
                ),
                {"h": hours, "id": client_event_id},
            )
        connection.execute(
            text(
                "UPDATE listen_events SET occurred_at = occurred_at + interval '2 minutes' "
                "WHERE client_event_id = :id"
            ),
            {"id": closing["client_event_id"]},
        )

    assert in_session(migrated_database_url, service.close_open_starts) == 1
    with db.connect() as connection:
        closed = connection.execute(
            text(
                "SELECT e.reason, e.listened_ms, e.source FROM listen_events e "
                "WHERE e.user_id = :u AND e.event = 'end' AND e.client_event_id <> :end_id"
            ),
            {"u": listener, "end_id": closing["client_event_id"]},
        ).all()
    assert [tuple(row) for row in closed] == [("close", 0, "search")]
    # The recent start stays open, and a second run adds nothing.
    assert in_session(migrated_database_url, service.close_open_starts) == 0
    assert scalar(db, "SELECT count(*) FROM listen_events WHERE user_id = :u", u=listener) == 5
    # A closed play never counts: stats see only the real end.
    in_session(migrated_database_url, service.refresh_track_stats)
    assert stats(db, track) == (1, 0)


def test_events_older_than_180_days_roll_up_into_daily_rows(
    api: tuple[FastAPI, TestClient], db: Engine, migrated_database_url: str
) -> None:
    app, client = api
    listener = create_user(db)
    headers = bearer(app, listener)
    track = create_track(db, create_user(db))
    old_day = "(now() - interval '181 days')"

    post_listens(
        client,
        headers,
        event(track, "start"),
        event(track, "end", listened_ms=60_000, reason="complete"),
        event(track, "end", listened_ms=40_000, reason="skip"),
        event(track, "end", listened_ms=10_000, reason="skip"),
    )
    recent = event(track, "end", listened_ms=35_000, reason="stop")
    post_listens(client, headers, recent)
    with db.begin() as connection:
        connection.execute(
            text(
                f"UPDATE listen_events SET occurred_at = {old_day} "
                "WHERE user_id = :u AND client_event_id <> :recent"
            ),
            {"u": listener, "recent": recent["client_event_id"]},
        )
        day = connection.execute(text(f"SELECT ({old_day} AT TIME ZONE 'UTC')::date")).scalar_one()

    assert in_session(migrated_database_url, service.roll_up_old_events) == 4
    assert scalar(db, "SELECT count(*) FROM listen_events WHERE user_id = :u", u=listener) == 1
    with db.connect() as connection:
        daily = connection.execute(
            text(
                "SELECT day, plays, listened_ms, completions, skips FROM listen_daily "
                "WHERE user_id = :u AND track_id = :t"
            ),
            {"u": listener, "t": track},
        ).all()
    assert [tuple(row) for row in daily] == [(day, 2, 110_000, 1, 2)]

    # A second run finds nothing, so nothing is counted twice.
    assert in_session(migrated_database_url, service.roll_up_old_events) == 0
    assert scalar(db, "SELECT sum(plays) FROM listen_daily WHERE user_id = :u", u=listener) == 2

    # More old events for the same day and track add to the same row.
    again = event(track, "end", listened_ms=30_000, reason="stop")
    post_listens(client, headers, again)
    with db.begin() as connection:
        connection.execute(
            text(f"UPDATE listen_events SET occurred_at = {old_day} WHERE client_event_id = :id"),
            {"id": again["client_event_id"]},
        )
    assert in_session(migrated_database_url, service.roll_up_old_events) == 1
    with db.connect() as connection:
        rows = connection.execute(
            text("SELECT plays, listened_ms FROM listen_daily WHERE user_id = :u"), {"u": listener}
        ).all()
    assert [tuple(row) for row in rows] == [(3, 140_000)]

    # Stats count plays from the daily rows and the raw events together.
    in_session(migrated_database_url, service.refresh_track_stats)
    assert stats(db, track) == (4, 0)


def test_anonymised_events_roll_up_without_colliding(
    api: tuple[FastAPI, TestClient], db: Engine, migrated_database_url: str
) -> None:
    app, client = api
    track = create_track(db, create_user(db))
    users = [create_user(db), create_user(db)]
    for user in users:
        post_listens(client, bearer(app, user), event(track, "end"))
    with db.begin() as connection:
        connection.execute(
            text(
                "UPDATE listen_events SET occurred_at = now() - interval '200 days', "
                "user_id = NULL WHERE track_id = :t"
            ),
            {"t": track},
        )
    assert in_session(migrated_database_url, service.roll_up_old_events) == 2
    assert scalar(db, "SELECT sum(plays) FROM listen_daily WHERE track_id = :t", t=track) == 2
