"""Account deletion and the data export through the API against Postgres and S3 (#16, D-059).

The main test is the issue's Done when: a user with tracks (and their stored files), comments,
likes, playlists and follows deletes the account; afterwards no row references them except
anonymised listen events, their objects are gone, other users' content is intact, and
`GET /me/export` returned their data before.
"""

import asyncio
import hashlib
import json
from collections.abc import Coroutine, Iterator
from typing import Any
from uuid import UUID, uuid4

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from pwdlib import PasswordHash
from pwdlib.hashers.argon2 import Argon2Hasher
from sqlalchemy import Engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import (
    BACKEND_OPTIONS,
    bearer,
    create_user,
    make_admin,
    make_client,
    make_comment,
    make_playlist,
    make_settings,
    make_track,
    s3_settings,
    set_row,
)
from tests.database import needs_database
from watify.accounts.deletion import (
    delete_account,
    purge_evidence,
    request_deletion,
    requeue_deletions,
)
from watify.api import create_app
from watify.storage import Storage, avatar_key, original_key, stream_key, track_prefix

pytestmark = needs_database

PROBLEMS = "https://watify.app/problems/"
PASSWORD = "Correct horse battery 1"
PASSWORD_HASH = PasswordHash((Argon2Hasher(),)).hash(PASSWORD)
ANDROID = {"X-Client": "android"}


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    app = create_app(make_settings(database_url=migrated_database_url, **s3_settings()))
    storage: Storage = app.state.storage
    storage.ensure_bucket()
    return app


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def storage_of(app: FastAPI) -> Storage:
    storage: Storage = app.state.storage
    return storage


def put_object(storage: Storage, key: str, content: bytes = b"data") -> None:
    response = httpx.put(
        storage.presign_put(key, "application/octet-stream", expires=60),
        content=content,
        headers={"Content-Type": "application/octet-stream"},
    )
    assert response.status_code == 200


def make_account(db: Engine) -> tuple[UUID, str]:
    """An active, verified user with a password; returns (id, email)."""
    user = create_user(db)
    set_row(
        db, "UPDATE users SET password_hash = :hash WHERE id = :id", id=user, hash=PASSWORD_HASH
    )
    with db.connect() as connection:
        email = connection.execute(
            text("SELECT email FROM users WHERE id = :id"), {"id": user}
        ).scalar_one()
    return user, str(email)


def scalar(db: Engine, sql: str, **params: object) -> Any:
    with db.connect() as connection:
        return connection.execute(text(sql), params).scalar_one()


def delete_request(client: TestClient, headers: dict[str, str], password: str = PASSWORD) -> Any:
    return client.request("DELETE", "/me", json={"password": password}, headers=headers)


def delete_now(url: str, storage: Storage, user: UUID) -> str:
    """Run the `accounts.delete_account` job body, as the worker would."""

    async def go() -> str:
        engine = create_async_engine(url)
        try:
            sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
            return await delete_account(sessions, storage, user)
        finally:
            await engine.dispose()

    return run(go())


def purge_now(url: str, storage: Storage) -> int:
    """Run the `accounts.purge_evidence` job body, as the worker would."""

    async def go() -> int:
        engine = create_async_engine(url)
        try:
            sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
            return await purge_evidence(sessions, storage)
        finally:
            await engine.dispose()

    return run(go())


def tombstone_of(db: Engine, email: str) -> UUID | None:
    """The tombstone account that holds a deleted user's evidence, if there is one."""
    digest = hashlib.sha256(email.strip().lower().encode()).hexdigest()
    with db.connect() as connection:
        found = connection.execute(
            text("SELECT id FROM users WHERE email = :e AND status = 'deleted'"),
            {"e": f"{digest}@deleted.invalid"},
        ).scalar()
    return None if found is None else UUID(str(found))


def report_open(db: Engine, reporter: UUID, target_type: str, target: UUID) -> None:
    set_row(
        db,
        "INSERT INTO reports (reporter_id, target_type, target_id, reason) "
        "VALUES (:r, :type, :t, 'abuse')",
        r=reporter,
        type=target_type,
        t=target,
    )


def resolve_reports(db: Engine, *targets: UUID) -> None:
    set_row(
        db,
        "UPDATE reports SET status = 'resolved', resolved_at = now() "
        "WHERE status = 'open' AND target_id = ANY(:ids)",
        ids=list(targets),
    )


def queue_targets(client: TestClient, admin_headers: dict[str, str]) -> dict[UUID, dict[str, Any]]:
    """Every open moderation queue item by target id (other tests share the database)."""
    items: dict[UUID, dict[str, Any]] = {}
    cursor: str | None = None
    while True:
        params: dict[str, Any] = {"limit": 50}
        if cursor:
            params["cursor"] = cursor
        response = client.get("/admin/moderation", params=params, headers=admin_headers)
        assert response.status_code == 200, response.text
        page = response.json()
        items |= {UUID(item["target_id"]): item for item in page["items"]}
        cursor = page["next_cursor"]
        if cursor is None:
            return items


def references_to(db: Engine, user: UUID) -> dict[str, int]:
    """Rows per foreign-key column that point at `users`, for `user` (all must be zero)."""
    counts: dict[str, int] = {}
    with db.connect() as connection:
        columns = connection.execute(
            text(
                "SELECT c.conrelid::regclass::text AS tbl, a.attname AS col "
                "FROM pg_constraint c JOIN pg_attribute a "
                "ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey) "
                "WHERE c.contype = 'f' AND c.confrelid = 'users'::regclass"
            )
        ).all()
        for table, column in columns:
            counts[f"{table}.{column}"] = connection.execute(
                # Table and column names come from the catalog query above; the id is bound.
                # nosemgrep: avoid-sqlalchemy-text
                text(f"SELECT count(*) FROM {table} WHERE {column} = :id"),
                {"id": user},
            ).scalar_one()
    return counts


def test_deleting_an_account_removes_it_and_leaves_other_users_alone(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    victim, email = make_account(db)
    other, fan, admin = create_user(db), create_user(db), make_admin(db)

    # The victim's content: two tracks with stored files, an avatar.
    mine_a, mine_b = make_track(db, victim), make_track(db, victim, visibility="private")
    for track in (mine_a, mine_b):
        put_object(storage, original_key(str(track)))
        put_object(storage, stream_key(str(track)))
    put_object(storage, avatar_key(str(victim), "a" * 32))
    set_row(
        db,
        "UPDATE users SET avatar_key = :k WHERE id = :id",
        id=victim,
        k=avatar_key(str(victim), "a" * 32),
    )
    set_row(
        db,
        "INSERT INTO track_overrides (track_id, genre, bpm) VALUES (:t, 'Rock', 120)",
        t=mine_a,
    )
    # Someone else's content, and an object that must survive.
    theirs_a, theirs_b = make_track(db, other), make_track(db, other)
    put_object(storage, original_key(str(theirs_a)), b"keep")

    # Comments: the victim's own (with a reply by the fan), the fan's on the victim's track,
    # and the fan's on the other track, which must stay.
    victim_comment = make_comment(db, theirs_a, victim)
    with db.begin() as connection:
        reply = connection.execute(
            text(
                "INSERT INTO comments (track_id, author_id, parent_id, body) "
                "VALUES (:t, :a, :p, 'Reply') RETURNING id"
            ),
            {"t": theirs_a, "a": fan, "p": victim_comment},
        ).scalar_one()
    fan_on_mine = make_comment(db, mine_a, fan)
    fan_on_theirs = make_comment(db, theirs_b, fan)

    # Likes both ways, with the stats the nightly job would have written.
    set_row(db, "INSERT INTO likes (user_id, track_id) VALUES (:u, :t)", u=victim, t=theirs_a)
    set_row(db, "INSERT INTO likes (user_id, track_id) VALUES (:u, :t)", u=fan, t=theirs_a)
    set_row(db, "INSERT INTO likes (user_id, track_id) VALUES (:u, :t)", u=fan, t=mine_a)
    set_row(
        db,
        "INSERT INTO track_stats (track_id, like_count, play_count, plays_counted_at) "
        "VALUES (:t, 2, 3, '2026-01-01T00:00:00Z')",
        t=theirs_a,
    )

    # Playlists: the victim's, and another user's that holds the victim's track in the middle.
    victim_playlist = make_playlist(db, victim)
    set_row(
        db,
        "INSERT INTO playlist_tracks (playlist_id, position, track_id) "
        "VALUES (:p, 0, :a), (:p, 1, :b)",
        p=victim_playlist,
        a=mine_a,
        b=theirs_a,
    )
    shared = make_playlist(db, other)
    set_row(
        db,
        "INSERT INTO playlist_tracks (playlist_id, position, track_id) "
        "VALUES (:p, 0, :a), (:p, 1, :b), (:p, 2, :c)",
        p=shared,
        a=theirs_a,
        b=mine_a,
        c=theirs_b,
    )

    # Follows and a block, both directions.
    set_row(db, "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b)", a=victim, b=other)
    set_row(db, "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b)", a=fan, b=victim)
    set_row(db, "INSERT INTO blocks (blocker_id, blocked_id) VALUES (:a, :b)", a=victim, b=fan)

    # Listening: the victim's event on someone else's track is kept, anonymised; the fan's
    # event on the victim's track goes with the track.
    for user, track in ((victim, theirs_a), (fan, mine_a), (fan, theirs_a)):
        set_row(
            db,
            "INSERT INTO listen_events (user_id, track_id, event, position_ms, listened_ms, "
            "source, client_event_id, occurred_at) "
            "VALUES (:u, :t, 'end', 0, 40000, 'test', :c, now())",
            u=user,
            t=track,
            c=uuid4(),
        )
    set_row(
        db,
        "INSERT INTO listen_daily (day, user_id, track_id, plays) VALUES (current_date, :u, :t, 3)",
        u=victim,
        t=theirs_a,
    )

    # Evidence: the victim reported someone's track; the fan reported the victim's track and
    # comment; a moderator warned about the victim's track and the log mentions the user.
    set_row(
        db,
        "INSERT INTO reports (reporter_id, target_type, target_id, reason) "
        "VALUES (:r, 'track', :t, 'spam')",
        r=victim,
        t=theirs_b,
    )
    set_row(
        db,
        "INSERT INTO reports (reporter_id, target_type, target_id, reason, status, resolved_at) "
        "VALUES (:r, 'track', :t, 'abuse', 'resolved', now()), "
        "(:r, 'comment', :c, 'abuse', 'resolved', now()), "
        "(:r, 'user', :u, 'abuse', 'resolved', now())",
        r=fan,
        t=mine_a,
        c=fan_on_mine,
        u=victim,
    )
    set_row(
        db,
        "INSERT INTO moderation_actions (moderator_id, target_type, target_id, action, note) "
        "VALUES (:m, 'track', :t, 'warn', 'be nice')",
        m=admin,
        t=mine_a,
    )
    set_row(
        db,
        "INSERT INTO audit_log (actor_id, action, target_type, target_id, details) "
        "VALUES (:m, 'moderation.warn', 'track', :t, CAST(:d AS jsonb))",
        m=admin,
        t=mine_a,
        d=json.dumps({"user_id": str(victim), "note": "be nice"}),
    )

    # Sign in, the way a client does.
    login = client.post("/auth/login", json={"email": email, "password": PASSWORD}, headers=ANDROID)
    assert login.status_code == 200, login.text
    headers = {"Authorization": f"Bearer {login.json()['access_token']}"}
    refresh_token = login.json()["refresh_token"]

    # --- the export, before deleting -------------------------------------------------------
    export = client.get("/me/export", headers=headers)
    assert export.status_code == 200
    assert "attachment" in export.headers["content-disposition"]
    data = export.json()
    assert data["format_version"] == 2
    assert data["profile"]["email"] == email
    assert data["profile"]["avatar_url"] is not None
    assert {t["id"] for t in data["tracks"]} == {str(mine_a), str(mine_b)}
    corrected = next(t for t in data["tracks"] if t["id"] == str(mine_a))
    assert corrected["corrections"] == {
        "genre": "Rock",
        "style": None,
        "bpm": 120.0,
        "no_style": False,
    }
    assert corrected["publish_when_ready"] is False
    assert {like["track_id"] for like in data["likes"]} == {str(theirs_a)}
    assert {p["id"] for p in data["playlists"]} == {str(victim_playlist)}
    assert [e["track_id"] for e in data["playlists"][0]["tracks"]] == [str(mine_a), str(theirs_a)]
    assert [f["user_id"] for f in data["following"]] == [str(other)]
    assert [f["user_id"] for f in data["followers"]] == [str(fan)]
    assert [b["user_id"] for b in data["blocked_users"]] == [str(fan)]
    assert [c["id"] for c in data["comments"]] == [str(victim_comment)]
    assert [r["target_id"] for r in data["reports_filed"]] == [str(theirs_b)]
    assert len(data["terms_acceptances"]) == 1
    assert [
        (e["track_id"], e["track_title"], e["event"], e["listened_ms"]) for e in data["listens"]
    ] == [(str(theirs_a), "A track", "end", 40000)]
    assert [(d["track_id"], d["plays"]) for d in data["listens_daily"]] == [(str(theirs_a), 3)]
    assert "password" not in json.dumps(data).lower()

    # --- deletion needs the password -------------------------------------------------------
    assert client.request("DELETE", "/me", headers=headers).status_code == 422
    wrong = delete_request(client, headers, "Not the password 1!")
    assert wrong.status_code == 403
    assert wrong.json()["type"] == PROBLEMS + "wrong-password"
    assert scalar(db, "SELECT status FROM users WHERE id = :id", id=victim) == "active"
    assert client.request("DELETE", "/me", json={"password": PASSWORD}).status_code == 401

    done = delete_request(client, headers)
    assert done.status_code == 202, done.text
    assert done.json()["status"] == "scheduled"

    # The account is closed at once, before the job runs.
    assert scalar(db, "SELECT status FROM users WHERE id = :id", id=victim) == "deleted"
    assert client.get("/me", headers=headers).status_code == 401
    assert (
        client.post(
            "/auth/refresh", json={"refresh_token": refresh_token}, headers=ANDROID
        ).status_code
        == 401
    )
    assert (
        client.post(
            "/auth/login", json={"email": email, "password": PASSWORD}, headers=ANDROID
        ).status_code
        == 401
    )
    assert (
        scalar(
            db,
            "SELECT count(*) FROM refresh_tokens WHERE user_id = :id AND revoked_at IS NULL",
            id=victim,
        )
        == 0
    )
    assert (
        scalar(
            db,
            "SELECT count(*) FROM procrastinate_jobs "
            "WHERE task_name = 'accounts.delete_account' AND args->>'user_id' = :id",
            id=str(victim),
        )
        == 1
    )
    # Deleting again is refused (the token no longer works) and queues nothing more.
    assert delete_request(client, headers).status_code == 401

    # --- the job --------------------------------------------------------------------------
    assert delete_now(migrated_database_url, storage, victim) == "deleted"

    assert scalar(db, "SELECT count(*) FROM users WHERE id = :id", id=victim) == 0
    counts = references_to(db, victim)
    assert len(counts) >= 15, counts  # the catalog query found the foreign keys
    assert {name: n for name, n in counts.items() if n} == {}
    for name in ("listen_events.user_id", "listen_daily.user_id"):
        assert name in counts

    # No object of the victim's remains; someone else's is untouched.
    for track in (mine_a, mine_b):
        assert storage.head(original_key(str(track))) is None
        assert storage.head(stream_key(str(track))) is None
    assert storage.head(avatar_key(str(victim), "a" * 32)) is None
    assert storage.head(original_key(str(theirs_a))) == 4

    # Rows: the victim's content is gone ...
    assert scalar(db, "SELECT count(*) FROM tracks WHERE owner_id = :id", id=victim) == 0
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = ANY(:ids)", ids=[mine_a, mine_b]) == 0
    assert scalar(db, "SELECT count(*) FROM playlists WHERE id = :id", id=victim_playlist) == 0
    assert (
        scalar(
            db,
            "SELECT count(*) FROM comments WHERE id = ANY(:ids)",
            ids=[victim_comment, reply, fan_on_mine],
        )
        == 0
    )
    assert (
        scalar(db, "SELECT count(*) FROM follows WHERE follower_id = :f OR followee_id = :f", f=fan)
        == 0
    )
    assert scalar(db, "SELECT count(*) FROM blocks WHERE blocked_id = :f", f=fan) == 0
    assert scalar(db, "SELECT count(*) FROM likes WHERE track_id = :t", t=mine_a) == 0
    # ... with its reports, moderation actions and the ids in the log.
    assert (
        scalar(
            db,
            "SELECT count(*) FROM reports WHERE target_id = ANY(:ids)",
            ids=[mine_a, fan_on_mine, victim],
        )
        == 0
    )
    assert scalar(db, "SELECT count(*) FROM moderation_actions WHERE target_id = :t", t=mine_a) == 0
    assert (
        scalar(
            db,
            "SELECT count(*) FROM audit_log "
            "WHERE target_id = ANY(:ids) OR details::text LIKE :like",
            ids=[victim, mine_a],
            like=f"%{victim}%",
        )
        == 0
    )
    assert scalar(db, "SELECT count(*) FROM audit_log WHERE action = 'moderation.warn'") >= 1
    assert scalar(db, "SELECT count(*) FROM audit_log WHERE action = 'account.deleted'") >= 1

    # Anonymised, not deleted: what the victim listened to elsewhere, and their report.
    assert (
        scalar(
            db,
            "SELECT count(*) FROM listen_events WHERE track_id = :t AND user_id IS NULL",
            t=theirs_a,
        )
        == 1
    )
    assert scalar(db, "SELECT count(*) FROM listen_events WHERE track_id = :t", t=mine_a) == 0
    assert (
        scalar(
            db,
            "SELECT plays FROM listen_daily WHERE track_id = :t AND user_id IS NULL",
            t=theirs_a,
        )
        == 3
    )
    assert (
        scalar(
            db,
            "SELECT count(*) FROM reports WHERE target_id = :t AND reporter_id IS NULL",
            t=theirs_b,
        )
        == 1
    )

    # Other users' content is intact.
    assert (
        scalar(db, "SELECT count(*) FROM tracks WHERE id = ANY(:ids)", ids=[theirs_a, theirs_b])
        == 2
    )
    assert scalar(db, "SELECT count(*) FROM comments WHERE id = :id", id=fan_on_theirs) == 1
    assert (
        scalar(
            db, "SELECT count(*) FROM likes WHERE user_id = :f AND track_id = :t", f=fan, t=theirs_a
        )
        == 1
    )
    assert scalar(db, "SELECT like_count FROM track_stats WHERE track_id = :t", t=theirs_a) == 1
    result = client.get(f"/tracks/{theirs_a}", headers=bearer(app, other))
    assert result.status_code == 200
    assert result.json()["stats"] == {
        "likes": 1,
        "plays": 3,
        "updated_at": "2026-01-01T00:00:00Z",
    }
    assert (
        scalar(
            db,
            "SELECT count(*) FROM follows WHERE follower_id = :a AND followee_id = :b",
            a=victim,
            b=other,
        )
        == 0
    )
    with db.connect() as connection:
        positions = connection.execute(
            text(
                "SELECT position, track_id FROM playlist_tracks "
                "WHERE playlist_id = :p ORDER BY position"
            ),
            {"p": shared},
        ).all()
    assert [(p.position, p.track_id) for p in positions] == [(0, theirs_a), (1, theirs_b)]
    assert client.get(f"/playlists/{shared}/tracks", headers=bearer(app, other)).status_code == 200

    # A second run finds nothing to do.
    assert delete_now(migrated_database_url, storage, victim) == "gone"
    assert scalar(db, "SELECT like_count FROM track_stats WHERE track_id = :t", t=theirs_a) == 1
    # The address is free again (no strike, no ban), so a new account can use it.
    terms = client.get("/auth/terms").json()["version"]
    assert (
        client.post(
            "/auth/register",
            json={
                "email": email,
                "password": PASSWORD,
                "display_name": "Again",
                "terms_version": terms,
            },
        ).status_code
        == 202
    )
    assert scalar(db, "SELECT count(*) FROM users WHERE email = :e", e=email) == 1
    assert (
        scalar(
            db,
            "SELECT count(*) FROM banned_identities WHERE email_sha256 = :h",
            h=hashlib.sha256(email.lower().encode()).hexdigest(),
        )
        == 0
    )


def test_an_upheld_strike_survives_deletion_as_a_hashed_identity(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    user, email = make_account(db)
    track = make_track(db, user)
    set_row(db, "INSERT INTO strikes (user_id, kind) VALUES (:u, 'copyright')", u=user)
    headers = bearer(app, user)

    assert delete_request(client, headers).status_code == 202
    assert delete_now(migrated_database_url, storage_of(app), user) == "deleted"

    digest = hashlib.sha256(email.strip().lower().encode()).hexdigest()
    with db.connect() as connection:
        row = connection.execute(
            text("SELECT reason, strike_count FROM banned_identities WHERE email_sha256 = :h"),
            {"h": digest},
        ).one()
    assert (row.reason, row.strike_count) == ("copyright_strikes", 1)
    assert scalar(db, "SELECT count(*) FROM users WHERE id = :id", id=user) == 0
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :id", id=track) == 0
    # Nothing but the hash is kept (the other columns are the reason, a count and two times).
    assert (
        scalar(
            db,
            "SELECT count(*) FROM information_schema.columns "
            "WHERE table_name = 'banned_identities'",
        )
        == 5
    )

    # Registering with that address, in any letter case, creates nothing.
    terms = client.get("/auth/terms").json()["version"]
    for address in (email, email.upper()):
        refused = client.post(
            "/auth/register",
            json={
                "email": address,
                "password": PASSWORD,
                "display_name": "Back",
                "terms_version": terms,
            },
        )
        assert refused.status_code == 202  # the same answer as any registration
    assert scalar(db, "SELECT count(*) FROM users WHERE email = :e", e=email) == 0


def test_a_banned_account_can_delete_itself_and_stays_banned(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    user, email = make_account(db)
    set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=user)
    headers = bearer(app, user)
    assert client.get("/me", headers=headers).status_code == 401  # banned: no other access

    assert delete_request(client, headers).status_code == 202
    assert delete_now(migrated_database_url, storage_of(app), user) == "deleted"
    with db.connect() as connection:
        row = connection.execute(
            text("SELECT reason, strike_count FROM banned_identities WHERE email_sha256 = :h"),
            {"h": hashlib.sha256(email.lower().encode()).hexdigest()},
        ).one()
    assert (row.reason, row.strike_count) == ("ban", 0)


def test_an_account_without_a_password_must_set_one_first(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user = create_user(db)  # no password: as if it signed up with Google
    refused = delete_request(client, bearer(app, user))
    assert refused.status_code == 403
    assert refused.json()["type"] == PROBLEMS + "password-required"
    assert scalar(db, "SELECT status FROM users WHERE id = :id", id=user) == "active"


def test_the_job_never_deletes_an_account_that_was_not_scheduled(
    app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    user = create_user(db)
    track = make_track(db, user)
    put_object(storage, original_key(str(track)))

    assert delete_now(migrated_database_url, storage, user) == "not_scheduled"
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :id", id=track) == 1
    assert storage.head(original_key(str(track))) == 4
    assert delete_now(migrated_database_url, storage, uuid4()) == "gone"
    storage.delete_prefix(track_prefix(str(track)))


def test_a_lost_deletion_job_is_queued_again(
    db: Engine, migrated_database_url: str, app: FastAPI
) -> None:
    del app
    user = create_user(db)
    set_row(
        db,
        "UPDATE users SET status = 'deleted', "
        "updated_at = now() - interval '1 hour' WHERE id = :id",
        id=user,
    )

    async def requeue() -> int:
        engine = create_async_engine(migrated_database_url)
        try:
            async with async_sessionmaker[AsyncSession](engine)() as session:
                return await requeue_deletions(session)
        finally:
            await engine.dispose()

    assert run(requeue()) >= 1
    assert run(requeue()) == 0  # its job now waits, so a second pass adds nothing
    assert (
        scalar(
            db,
            "SELECT count(*) FROM procrastinate_jobs "
            "WHERE task_name = 'accounts.delete_account' AND args->>'user_id' = :id",
            id=str(user),
        )
        == 1
    )


def test_reported_content_is_kept_for_moderators_until_resolved_then_purged(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    victim, email = make_account(db)
    other, fan, admin = create_user(db), create_user(db), make_admin(db)
    admin_headers = bearer(app, admin)

    # Reported: a track with files, a comment on someone else's track, a playlist.
    # Not reported: another track with files, a comment (its report is resolved), a playlist.
    reported_track, plain_track = make_track(db, victim), make_track(db, victim)
    for track in (reported_track, plain_track):
        put_object(storage, original_key(str(track)))
        put_object(storage, stream_key(str(track)))
    theirs = make_track(db, other)
    reported_comment = make_comment(db, theirs, victim)
    plain_comment = make_comment(db, theirs, victim)
    reported_playlist, plain_playlist = make_playlist(db, victim), make_playlist(db, victim)
    for target_type, target in (
        ("track", reported_track),
        ("comment", reported_comment),
        ("playlist", reported_playlist),
    ):
        report_open(db, fan, target_type, target)
    set_row(
        db,
        "INSERT INTO reports (reporter_id, target_type, target_id, reason, status, resolved_at) "
        "VALUES (:r, 'comment', :c, 'abuse', 'resolved', now())",
        r=fan,
        c=plain_comment,
    )
    set_row(
        db,
        "INSERT INTO moderation_actions (moderator_id, target_type, target_id, action, note) "
        "VALUES (:m, 'track', :t, 'warn', 'be nice')",
        m=admin,
        t=reported_track,
    )
    kept = [reported_track, reported_comment, reported_playlist]

    assert delete_request(client, bearer(app, victim)).status_code == 202
    assert delete_now(migrated_database_url, storage, victim) == "deleted"

    # The user and everything unreported are gone, with their objects.
    assert scalar(db, "SELECT count(*) FROM users WHERE id = :id", id=victim) == 0
    assert {name: n for name, n in references_to(db, victim).items() if n} == {}
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :t", t=plain_track) == 0
    assert scalar(db, "SELECT count(*) FROM comments WHERE id = :c", c=plain_comment) == 0
    assert scalar(db, "SELECT count(*) FROM playlists WHERE id = :p", p=plain_playlist) == 0
    assert scalar(db, "SELECT count(*) FROM reports WHERE target_id = :c", c=plain_comment) == 0
    assert storage.head(original_key(str(plain_track))) is None
    assert storage.head(stream_key(str(plain_track))) is None

    # The reported ones stay, with the author replaced by a tombstone that is not the user.
    tomb = tombstone_of(db, email)
    assert tomb is not None
    assert tomb != victim
    assert scalar(db, "SELECT display_name FROM users WHERE id = :id", id=tomb) == "Deleted user"
    assert scalar(db, "SELECT owner_id FROM tracks WHERE id = :t", t=reported_track) == tomb
    assert scalar(db, "SELECT author_id FROM comments WHERE id = :c", c=reported_comment) == tomb
    assert scalar(db, "SELECT owner_id FROM playlists WHERE id = :p", p=reported_playlist) == tomb
    assert storage.head(original_key(str(reported_track))) == 4
    assert (
        scalar(
            db,
            "SELECT count(*) FROM reports WHERE status = 'open' AND target_id = ANY(:ids)",
            ids=kept,
        )
        == 3
    )
    assert (
        scalar(db, "SELECT count(*) FROM moderation_actions WHERE target_id = :t", t=reported_track)
        == 1
    )

    # Moderators see them in the queue (owner is the tombstone, never the user) ...
    queue = queue_targets(client, admin_headers)
    for target in kept:
        assert queue[target]["target_owner_id"] == str(tomb), target
    assert plain_track not in queue
    assert plain_comment not in queue
    # ... and nobody else sees the content.
    assert client.get(f"/tracks/{reported_track}", headers=bearer(app, other)).status_code == 404
    assert client.get(f"/tracks/{reported_track}").status_code == 404
    comments = client.get(f"/tracks/{theirs}/comments", headers=bearer(app, fan)).json()["items"]
    assert str(reported_comment) not in {c["id"] for c in comments}

    # The purge job leaves it alone while a report is open, or only some are resolved.
    purge_now(migrated_database_url, storage)
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :t", t=reported_track) == 1
    resolve_reports(db, reported_track)
    purge_now(migrated_database_url, storage)
    assert scalar(db, "SELECT count(*) FROM comments WHERE id = :c", c=reported_comment) == 1
    assert storage.head(original_key(str(reported_track))) == 4

    # Once every report is resolved, the next run removes it all, objects included.
    resolve_reports(db, reported_comment, reported_playlist)
    assert purge_now(migrated_database_url, storage) >= 1
    assert tombstone_of(db, email) is None
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :t", t=reported_track) == 0
    assert scalar(db, "SELECT count(*) FROM comments WHERE id = :c", c=reported_comment) == 0
    assert scalar(db, "SELECT count(*) FROM playlists WHERE id = :p", p=reported_playlist) == 0
    assert scalar(db, "SELECT count(*) FROM reports WHERE target_id = ANY(:ids)", ids=kept) == 0
    assert (
        scalar(db, "SELECT count(*) FROM moderation_actions WHERE target_id = :t", t=reported_track)
        == 0
    )
    assert storage.head(original_key(str(reported_track))) is None
    assert storage.head(stream_key(str(reported_track))) is None
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :t", t=theirs) == 1
    assert scalar(db, "SELECT count(*) FROM audit_log WHERE action = 'evidence.purged'") >= 1


def test_evidence_is_purged_after_90_days_even_with_an_open_report(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    victim, email = make_account(db)
    fan = create_user(db)
    track = make_track(db, victim)
    put_object(storage, original_key(str(track)))
    report_open(db, fan, "track", track)

    assert delete_request(client, bearer(app, victim)).status_code == 202
    assert delete_now(migrated_database_url, storage, victim) == "deleted"
    tomb = tombstone_of(db, email)
    assert tomb is not None

    set_row(db, "UPDATE users SET updated_at = now() - interval '89 days' WHERE id = :id", id=tomb)
    purge_now(migrated_database_url, storage)
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :t", t=track) == 1

    set_row(db, "UPDATE users SET updated_at = now() - interval '91 days' WHERE id = :id", id=tomb)
    assert purge_now(migrated_database_url, storage) >= 1
    assert tombstone_of(db, email) is None
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :t", t=track) == 0
    assert scalar(db, "SELECT count(*) FROM reports WHERE target_id = :t", t=track) == 0
    assert storage.head(original_key(str(track))) is None


def test_a_reported_comment_keeps_the_track_it_sits_on_and_its_replies(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    victim, email = make_account(db)
    fan = create_user(db)
    mine = make_track(db, victim)
    comment = make_comment(db, mine, victim)
    with db.begin() as connection:
        reply = connection.execute(
            text(
                "INSERT INTO comments (track_id, author_id, parent_id, body) "
                "VALUES (:t, :a, :p, 'Reply') RETURNING id"
            ),
            {"t": mine, "a": fan, "p": comment},
        ).scalar_one()
    report_open(db, fan, "comment", comment)

    assert delete_request(client, bearer(app, victim)).status_code == 202
    assert delete_now(migrated_database_url, storage, victim) == "deleted"

    # Deleting the track would cascade to the reported comment, so the track stays with it.
    tomb = tombstone_of(db, email)
    assert tomb is not None
    assert scalar(db, "SELECT owner_id FROM tracks WHERE id = :t", t=mine) == tomb
    assert scalar(db, "SELECT author_id FROM comments WHERE id = :c", c=comment) == tomb
    assert scalar(db, "SELECT count(*) FROM comments WHERE id = :c", c=reply) == 1

    resolve_reports(db, comment)
    purge_now(migrated_database_url, storage)
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :t", t=mine) == 0
    assert (
        scalar(db, "SELECT count(*) FROM comments WHERE id = ANY(:ids)", ids=[comment, reply]) == 0
    )


def test_a_reported_profile_is_kept_with_its_fields_until_resolved(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    victim, email = make_account(db)
    fan = create_user(db)
    admin_headers = bearer(app, make_admin(db))
    key = avatar_key(str(victim), "b" * 32)
    put_object(storage, key)
    set_row(
        db,
        "UPDATE users SET avatar_key = :k, bio = 'Offending bio', display_name = 'Offender' "
        "WHERE id = :id",
        id=victim,
        k=key,
    )
    report_open(db, fan, "user", victim)

    assert delete_request(client, bearer(app, victim)).status_code == 202
    assert delete_now(migrated_database_url, storage, victim) == "deleted"

    tomb = tombstone_of(db, email)
    assert tomb is not None
    with db.connect() as connection:
        row = connection.execute(
            text("SELECT display_name, bio, avatar_key, status FROM users WHERE id = :id"),
            {"id": tomb},
        ).one()
    assert tuple(row) == ("Offender", "Offending bio", key, "deleted")
    assert storage.head(key) == 4
    assert scalar(db, "SELECT count(*) FROM users WHERE id = :id", id=victim) == 0
    assert scalar(db, "SELECT count(*) FROM reports WHERE target_id = :t", t=tomb) == 1
    assert queue_targets(client, admin_headers)[tomb]["target_type"] == "user"

    resolve_reports(db, tomb)
    assert purge_now(migrated_database_url, storage) >= 1
    assert tombstone_of(db, email) is None
    assert storage.head(key) is None
    assert scalar(db, "SELECT count(*) FROM reports WHERE target_id = :t", t=tomb) == 0


def test_a_strike_upheld_on_kept_evidence_still_blocks_the_address(
    client: TestClient, app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    storage = storage_of(app)
    victim, email = make_account(db)
    fan = create_user(db)
    admin_headers = bearer(app, make_admin(db))
    track = make_track(db, victim)
    report_open(db, fan, "track", track)

    assert delete_request(client, bearer(app, victim)).status_code == 202
    assert delete_now(migrated_database_url, storage, victim) == "deleted"
    digest = hashlib.sha256(email.strip().lower().encode()).hexdigest()
    sql = "SELECT count(*) FROM banned_identities WHERE email_sha256 = :h"
    assert scalar(db, sql, h=digest) == 0

    upheld = client.post(
        f"/admin/moderation/{track}/actions",
        json={"target_type": "track", "action": "uphold_copyright_strike"},
        headers=admin_headers,
    )
    assert upheld.status_code == 200, upheld.text
    with db.connect() as connection:
        row = connection.execute(
            text("SELECT reason, strike_count FROM banned_identities WHERE email_sha256 = :h"),
            {"h": digest},
        ).one()
    assert (row.reason, row.strike_count) == ("copyright_strikes", 1)

    terms = client.get("/auth/terms").json()["version"]
    registered = client.post(
        "/auth/register",
        json={"email": email, "password": PASSWORD, "display_name": "Back", "terms_version": terms},
    )
    assert registered.status_code == 202  # the same answer as any registration
    assert scalar(db, "SELECT count(*) FROM users WHERE email = :e", e=email) == 0


def test_requesting_deletion_twice_queues_one_job(db: Engine, migrated_database_url: str) -> None:
    user = create_user(db)

    async def request() -> bool:
        engine = create_async_engine(migrated_database_url)
        try:
            async with async_sessionmaker[AsyncSession](engine)() as session:
                result = await request_deletion(session, user)
                await session.commit()
                return result.scheduled
        finally:
            await engine.dispose()

    assert run(request()) is True
    assert run(request()) is False
    assert (
        scalar(
            db,
            "SELECT count(*) FROM procrastinate_jobs "
            "WHERE task_name = 'accounts.delete_account' AND args->>'user_id' = :id",
            id=str(user),
        )
        == 1
    )


def test_erasure_waits_for_a_draft_discard_instead_of_deadlocking(
    app: FastAPI, db: Engine, migrated_database_url: str
) -> None:
    """A discard holds KEY SHARE on its owner, then locks the draft: erasure must queue first."""
    storage = storage_of(app)
    user = create_user(db)
    draft = make_track(db, user, status="draft")
    set_row(db, "UPDATE users SET status = 'deleted' WHERE id = :id", id=user)

    async def race() -> str:
        engine = create_async_engine(migrated_database_url)
        sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
        try:
            async with sessions() as discard, asyncio.timeout(20):
                me = (await discard.execute(text("SELECT pg_backend_pid()"))).scalar_one()
                await discard.execute(
                    text("SELECT id FROM users WHERE id = :id FOR KEY SHARE"), {"id": user}
                )
                erasure = asyncio.create_task(delete_account(sessions, storage, user))
                # pg_locks is read live; pg_stat_activity would be frozen for this transaction.
                waiting = text(
                    "SELECT EXISTS (SELECT 1 FROM pg_locks "
                    "WHERE NOT granted AND :me = ANY(pg_blocking_pids(pid)))"
                )
                while not (await discard.execute(waiting, {"me": me})).scalar_one():
                    assert not erasure.done(), "erasure must wait for the discard's owner lock"
                    await asyncio.sleep(0.01)
                # Before the fix erasure already held the draft here, and this failed.
                await discard.execute(
                    text("SELECT id FROM tracks WHERE id = :id FOR UPDATE NOWAIT"), {"id": draft}
                )
                await discard.commit()
                return await erasure
        finally:
            await engine.dispose()

    assert run(race()) == "deleted"
    assert scalar(db, "SELECT count(*) FROM users WHERE id = :id", id=user) == 0
    assert scalar(db, "SELECT count(*) FROM tracks WHERE id = :id", id=draft) == 0
