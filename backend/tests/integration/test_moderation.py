"""Reports, blocks, the moderation queue and admin actions through the API (#26, D-029).

Comments and playlists have no API yet (#19, #21), so their rows are arranged in the
database; reporting and moderating them still goes through the real endpoints.
"""

from collections.abc import Iterator
from datetime import datetime
from typing import Any
from uuid import UUID, uuid4

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text

from tests.conftest import (
    bearer,
    block,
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
from tests.integration.test_visibility import seen
from watify.api import create_app
from watify.storage import Storage
from watify.visibility import comment_visible, playlist_visible

pytestmark = needs_database

PROBLEMS = "https://watify.app/problems/"


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return create_app(make_settings(database_url=migrated_database_url, **s3_settings()))


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def report(
    client: TestClient,
    headers: dict[str, str],
    target_type: str,
    target_id: UUID | str,
    reason: str = "abuse",
    **extra: Any,
) -> Any:
    return client.post(
        "/reports",
        json={"target_type": target_type, "target_id": str(target_id), "reason": reason, **extra},
        headers=headers,
    )


def act(
    client: TestClient,
    headers: dict[str, str],
    target_type: str,
    target_id: UUID | str,
    action: str,
    **extra: Any,
) -> Any:
    return client.post(
        f"/admin/moderation/{target_id}/actions",
        json={"target_type": target_type, "action": action, **extra},
        headers=headers,
    )


def queue(client: TestClient, headers: dict[str, str], state: str = "open") -> list[dict[str, Any]]:
    """Every queue item, read page by page (other tests share the database)."""
    items: list[dict[str, Any]] = []
    cursor: str | None = None
    while True:
        params: dict[str, Any] = {"state": state, "limit": 50}
        if cursor:
            params["cursor"] = cursor
        response = client.get("/admin/moderation", params=params, headers=headers)
        assert response.status_code == 200, response.text
        page = response.json()
        items += page["items"]
        cursor = page["next_cursor"]
        if cursor is None:
            return items


def rows(db: Engine, sql: str, **params: object) -> list[Any]:
    with db.connect() as connection:
        return list(connection.execute(text(sql), params))


def track_state(db: Engine, track: UUID) -> tuple[str, str | None]:
    row = rows(db, "SELECT status, status_reason FROM tracks WHERE id = :id", id=track)[0]
    return row.status, row.status_reason


# --- reports ------------------------------------------------------------------------------


def test_reports_on_tracks_comments_playlists_and_users(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, reporter = create_user(db), create_user(db)
    headers = bearer(app, reporter)
    track = make_track(db, owner)
    comment = make_comment(db, track, owner)
    playlist = make_playlist(db, owner)

    for target_type, target_id, reason in [
        ("track", track, "copyright"),
        ("comment", comment, "abuse"),
        ("playlist", playlist, "spam"),
        ("user", owner, "other"),
    ]:
        response = report(client, headers, target_type, target_id, reason, details="  why  ")
        assert response.status_code == 201, response.text
        body = response.json()
        assert body["target_type"] == target_type
        assert body["target_id"] == str(target_id)
        assert body["reason"] == reason
        assert body["details"] == "why"
        assert body["status"] == "open"
        stored = rows(
            db,
            "SELECT reporter_id, status FROM reports WHERE id = :id",
            id=body["id"],
        )[0]
        assert stored.reporter_id == reporter and stored.status == "open"


def test_a_repeated_report_returns_the_open_one(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, reporter, other = create_user(db), create_user(db), create_user(db)
    track = make_track(db, owner)
    first = report(client, bearer(app, reporter), "track", track)
    again = report(client, bearer(app, reporter), "track", track, "spam")
    assert first.status_code == 201 and again.status_code == 200
    assert again.json()["id"] == first.json()["id"]
    assert again.json()["reason"] == "abuse"
    # Another reporter files their own.
    third = report(client, bearer(app, other), "track", track)
    assert third.status_code == 201 and third.json()["id"] != first.json()["id"]
    count = rows(db, "SELECT count(*) AS n FROM reports WHERE target_id = :id", id=track)[0].n
    assert count == 2


def test_report_validation_and_visibility(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner, reporter, blocked = create_user(db), create_user(db), create_user(db)
    headers = bearer(app, reporter)
    track = make_track(db, owner)

    assert report(client, {}, "track", track).status_code == 401
    assert report(client, headers, "track", track, "nonsense").status_code == 422
    assert report(client, headers, "album", track).status_code == 422
    assert report(client, headers, "track", track, details="x" * 2001).status_code == 422
    # Your own content.
    own = report(client, bearer(app, owner), "track", track)
    assert own.status_code == 422
    assert report(client, headers, "user", reporter).status_code == 422
    # Unknown, unpublished, private and removed things are not reportable: 404.
    assert report(client, headers, "track", uuid4()).status_code == 404
    assert report(client, headers, "user", uuid4()).status_code == 404
    assert report(client, headers, "comment", uuid4()).status_code == 404
    assert report(client, headers, "playlist", uuid4()).status_code == 404
    draft = make_track(db, owner, status="draft")
    assert report(client, headers, "track", draft).status_code == 404
    private_playlist = make_playlist(db, owner, visibility="private")
    assert report(client, headers, "playlist", private_playlist).status_code == 404
    comment = make_comment(db, track, owner)
    set_row(db, "UPDATE comments SET removed_at = now() WHERE id = :id", id=comment)
    assert report(client, headers, "comment", comment).status_code == 404
    # A block hides the target, so it cannot be reported either.
    block(db, blocked, owner)
    assert report(client, bearer(app, blocked), "track", track).status_code == 404
    assert report(client, bearer(app, blocked), "user", owner).status_code == 404


# --- blocks -------------------------------------------------------------------------------


def test_block_and_unblock(app: FastAPI, client: TestClient, db: Engine) -> None:
    me, first, second = create_user(db), create_user(db), create_user(db)
    headers = bearer(app, me)

    assert client.put(f"/users/{first}/block").status_code == 401
    assert client.put(f"/users/{me}/block", headers=headers).status_code == 422
    assert client.put(f"/users/{uuid4()}/block", headers=headers).status_code == 404

    set_row(db, "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b)", a=me, b=first)
    set_row(db, "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b)", a=first, b=me)
    assert client.put(f"/users/{first}/block", headers=headers).status_code == 204
    # Blocking again changes nothing.
    assert client.put(f"/users/{first}/block", headers=headers).status_code == 204
    assert client.put(f"/users/{second}/block", headers=headers).status_code == 204
    assert rows(db, "SELECT count(*) AS n FROM blocks WHERE blocker_id = :id", id=me)[0].n == 2
    # Follows between the two end, in both directions.
    follows = rows(
        db, "SELECT count(*) AS n FROM follows WHERE follower_id IN (:a, :b)", a=me, b=first
    )
    assert follows[0].n == 0

    # Newest first, in pages.
    page = client.get("/me/blocks", params={"limit": 1}, headers=headers).json()
    assert [item["user_id"] for item in page["items"]] == [str(second)]
    assert page["items"][0]["display_name"] == "Test user"
    nxt = client.get(
        "/me/blocks", params={"limit": 1, "cursor": page["next_cursor"]}, headers=headers
    ).json()
    assert [item["user_id"] for item in nxt["items"]] == [str(first)]
    assert nxt["next_cursor"] is None
    assert client.get("/me/blocks").status_code == 401

    assert client.delete(f"/users/{first}/block", headers=headers).status_code == 204
    assert client.delete(f"/users/{first}/block", headers=headers).status_code == 204
    left = client.get("/me/blocks", headers=headers).json()["items"]
    assert [item["user_id"] for item in left] == [str(second)]


def test_a_block_hides_tracks_both_ways_through_the_track_endpoint(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, viewer = create_user(db), create_user(db)
    track = make_track(db, owner)
    path = f"/tracks/{track}"
    assert client.get(path, headers=bearer(app, viewer)).status_code == 200

    assert client.put(f"/users/{owner}/block", headers=bearer(app, viewer)).status_code == 204
    assert client.get(path, headers=bearer(app, viewer)).status_code == 404
    assert client.get(path, headers=bearer(app, owner)).status_code == 200
    assert client.get(path).status_code == 200
    client.delete(f"/users/{owner}/block", headers=bearer(app, viewer))

    # The other direction: the owner blocks the viewer.
    assert client.put(f"/users/{viewer}/block", headers=bearer(app, owner)).status_code == 204
    assert client.get(path, headers=bearer(app, viewer)).status_code == 404
    assert client.get(path, headers=bearer(app, owner)).status_code == 200


# --- access -------------------------------------------------------------------------------


def test_the_admin_endpoints_need_the_admin_role(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    user, admin, owner = create_user(db), make_admin(db), create_user(db)
    track = make_track(db, owner)
    assert client.get("/admin/moderation").status_code == 401
    assert client.get("/admin/moderation", headers=bearer(app, user)).status_code == 403
    assert act(client, {}, "track", track, "remove").status_code == 401
    assert act(client, bearer(app, user), "track", track, "remove").status_code == 403
    assert track_state(db, track)[0] == "published"
    assert client.get("/admin/moderation", headers=bearer(app, admin)).status_code == 200
    # A caller cannot use the role endpoint to bootstrap its own admin role.
    role_path = f"/admin/users/{user}/role"
    promote = {"role": "admin"}
    assert client.put(role_path, json=promote).status_code == 401
    assert client.put(role_path, json=promote, headers=bearer(app, user)).status_code == 403
    (account,) = rows(db, "SELECT role FROM users WHERE id = :id", id=user)
    assert account.role == "user"


# --- the queue ----------------------------------------------------------------------------


def test_the_queue_lists_reports_and_held_tracks_and_moves_them_when_resolved(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin = bearer(app, make_admin(db))
    owner, reporter = create_user(db), create_user(db)
    held = make_track(db, owner, status="held_for_review")
    set_row(db, "UPDATE tracks SET status_reason = 'duplicate' WHERE id = :id", id=held)
    reported = make_track(db, owner)
    made = report(client, bearer(app, reporter), "track", reported, "copyright", details="mine")
    report_id = made.json()["id"]

    items = {item["id"]: item for item in queue(client, admin)}
    assert items[str(held)]["kind"] == "held_track"
    assert items[str(held)]["target_type"] == "track"
    assert items[str(held)]["target_id"] == str(held)
    assert items[str(held)]["target_state"] == "held_for_review"
    assert items[str(held)]["hold_reason"] == "duplicate"
    assert items[str(held)]["target_owner_id"] == str(owner)
    item = items[report_id]
    assert item["kind"] == "report"
    assert item["target_id"] == str(reported)
    assert item["target_label"] == "A track"
    assert item["target_state"] == "published"
    assert item["target_owner_id"] == str(owner)
    assert item["reason"] == "copyright" and item["details"] == "mine"
    assert item["reporter_id"] == str(reporter)

    # Oldest first, and a cursor walks the pages without repeating an item.
    first = client.get("/admin/moderation", params={"limit": 1}, headers=admin).json()
    assert len(first["items"]) == 1
    second = client.get(
        "/admin/moderation", params={"limit": 1, "cursor": first["next_cursor"]}, headers=admin
    ).json()
    assert second["items"][0]["id"] != first["items"][0]["id"]
    stamps = [datetime.fromisoformat(i["created_at"]) for i in queue(client, admin)]
    assert stamps == sorted(stamps)

    # Acting resolves the report and moves it to the resolved view; the held track stays
    # until its status changes.
    done = act(client, admin, "track", reported, "warn", report_id=report_id)
    assert done.status_code == 200 and done.json()["resolved_reports"] == 1
    assert report_id not in {i["id"] for i in queue(client, admin)}
    assert str(held) in {i["id"] for i in queue(client, admin)}
    resolved = {i["id"] for i in queue(client, admin, "resolved")}
    assert report_id in resolved and str(held) not in resolved
    assert act(client, admin, "track", held, "restore").status_code == 200
    assert str(held) not in {i["id"] for i in queue(client, admin)}
    assert client.get("/admin/moderation", params={"state": "x"}, headers=admin).status_code == 422
    assert client.get("/admin/moderation", params={"cursor": "!"}, headers=admin).status_code == 400


# --- remove and restore -------------------------------------------------------------------


def test_admin_removes_and_restores_a_track(app: FastAPI, client: TestClient, db: Engine) -> None:
    moderator = make_admin(db)
    admin = bearer(app, moderator)
    owner, other, reporter = create_user(db), create_user(db), create_user(db)
    track = make_track(db, owner)
    path = f"/tracks/{track}"
    report_id = report(client, bearer(app, reporter), "track", track).json()["id"]

    removed = act(client, admin, "track", track, "remove", note="spam upload", report_id=report_id)
    assert removed.status_code == 200, removed.text
    assert removed.json()["resolved_reports"] == 1
    assert track_state(db, track) == ("removed", "removed_by_moderator")
    # Hidden from everyone but the owner, who sees why.
    assert client.get(path, headers=bearer(app, other)).status_code == 404
    assert client.get(path).status_code == 404
    mine = client.get(path, headers=bearer(app, owner)).json()
    assert mine["status"] == "removed" and mine["status_reason"] == "removed_by_moderator"
    # Removing it twice is a conflict, and nothing is logged for the failed attempt.
    before = rows(
        db, "SELECT count(*) AS n FROM moderation_actions WHERE target_id = :id", id=track
    )
    again = act(client, admin, "track", track, "remove")
    assert again.status_code == 409
    assert again.json()["type"] == PROBLEMS + "illegal-transition"
    after = rows(db, "SELECT count(*) AS n FROM moderation_actions WHERE target_id = :id", id=track)
    assert after[0].n == before[0].n == 1

    action = rows(
        db,
        "SELECT moderator_id, report_id, action, note FROM moderation_actions "
        "WHERE target_id = :id",
        id=track,
    )[0]
    assert (action.moderator_id, str(action.report_id)) == (moderator, report_id)
    assert (action.action, action.note) == ("remove", "spam upload")
    audit = rows(
        db,
        "SELECT actor_id, action, target_type, details FROM audit_log WHERE target_id = :id",
        id=track,
    )[0]
    assert audit.actor_id == moderator and audit.action == "moderation.remove"
    assert audit.target_type == "track" and audit.details["note"] == "spam upload"
    assert audit.details["resolved_reports"] == 1
    assert (
        rows(db, "SELECT status FROM reports WHERE id = :id", id=report_id)[0].status == "resolved"
    )

    restored = act(client, admin, "track", track, "restore")
    assert restored.status_code == 200
    assert track_state(db, track) == ("published", None)
    assert client.get(path, headers=bearer(app, other)).status_code == 200
    assert act(client, admin, "track", track, "restore").status_code == 409


def test_restore_returns_held_and_never_published_tracks_to_ready(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin = bearer(app, make_admin(db))
    owner = create_user(db)
    held = make_track(db, owner, status="held_for_review")
    # Not published by the restore, whatever the uploader asked for (D-082).
    set_row(db, "UPDATE tracks SET publish_when_ready = true WHERE id = :id", id=held)
    assert act(client, admin, "track", held, "restore").status_code == 200
    assert track_state(db, held)[0] == "ready"

    ready = make_track(db, owner, status="ready")
    set_row(db, "UPDATE tracks SET published_at = NULL WHERE id = :id", id=ready)
    assert act(client, admin, "track", ready, "remove").status_code == 200
    assert act(client, admin, "track", ready, "restore").status_code == 200
    assert track_state(db, ready)[0] == "ready"

    held_removed = make_track(db, owner, status="held_for_review")
    assert act(client, admin, "track", held_removed, "remove").status_code == 200
    assert track_state(db, held_removed)[0] == "removed"
    # Tracks the state machine cannot move are conflicts.
    for status in ("draft", "uploaded", "processing", "rejected", "failed"):
        stuck = make_track(db, owner, status=status)
        assert act(client, admin, "track", stuck, "remove").status_code == 409, status
        assert track_state(db, stuck)[0] == status


def test_admin_removes_and_restores_a_comment(app: FastAPI, client: TestClient, db: Engine) -> None:
    admin = bearer(app, make_admin(db))
    owner, author, other, reporter = (create_user(db) for _ in range(4))
    track = make_track(db, owner)
    comment = make_comment(db, track, author)
    report_id = report(client, bearer(app, reporter), "comment", comment).json()["id"]

    removed = act(client, admin, "comment", comment, "remove", report_id=report_id)
    assert removed.status_code == 200 and removed.json()["resolved_reports"] == 1
    assert rows(db, "SELECT removed_at FROM comments WHERE id = :id", id=comment)[0].removed_at
    assert not seen(db, comment_visible, "comments", comment, other)
    assert seen(db, comment_visible, "comments", comment, author)
    assert act(client, admin, "comment", comment, "remove").status_code == 409

    assert act(client, admin, "comment", comment, "restore").status_code == 200
    assert (
        rows(db, "SELECT removed_at FROM comments WHERE id = :id", id=comment)[0].removed_at is None
    )
    assert seen(db, comment_visible, "comments", comment, other)
    assert act(client, admin, "comment", comment, "restore").status_code == 409
    log = rows(
        db,
        "SELECT action FROM audit_log WHERE target_id = :id ORDER BY id",
        id=comment,
    )
    assert [r.action for r in log] == ["moderation.remove", "moderation.restore"]
    assert act(client, admin, "comment", uuid4(), "remove").status_code == 404


def test_admin_removes_and_restores_a_playlist(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    moderator = make_admin(db)
    admin = bearer(app, moderator)
    owner, other, reporter = create_user(db), create_user(db), create_user(db)
    playlist = make_playlist(db, owner)
    report_id = report(client, bearer(app, reporter), "playlist", playlist).json()["id"]

    removed = act(client, admin, "playlist", playlist, "remove", report_id=report_id)
    assert removed.status_code == 200 and removed.json()["resolved_reports"] == 1
    row = rows(db, "SELECT removed_at, removed_by FROM playlists WHERE id = :id", id=playlist)[0]
    assert row.removed_at is not None and row.removed_by == moderator
    assert not seen(db, playlist_visible, "playlists", playlist, other)
    assert seen(db, playlist_visible, "playlists", playlist, owner)
    assert act(client, admin, "playlist", playlist, "remove").status_code == 409

    assert act(client, admin, "playlist", playlist, "restore").status_code == 200
    row = rows(db, "SELECT removed_at, removed_by FROM playlists WHERE id = :id", id=playlist)[0]
    assert row.removed_at is None and row.removed_by is None
    assert seen(db, playlist_visible, "playlists", playlist, other)
    assert act(client, admin, "playlist", playlist, "restore").status_code == 409
    assert act(client, admin, "playlist", uuid4(), "restore").status_code == 404


def test_actions_must_fit_the_target(app: FastAPI, client: TestClient, db: Engine) -> None:
    admin = bearer(app, make_admin(db))
    owner = create_user(db)
    track = make_track(db, owner)
    comment = make_comment(db, track, owner)
    for target_type, target_id, action in [
        ("user", owner, "remove"),
        ("track", track, "ban"),
        ("track", track, "clear_profile"),
        ("comment", comment, "uphold_copyright_strike"),
        ("playlist", uuid4(), "uphold_copyright_strike"),
    ]:
        response = act(client, admin, target_type, target_id, action)
        assert response.status_code == 422, (target_type, action)
    assert act(client, admin, "user", uuid4(), "warn").status_code == 404
    assert act(client, admin, "track", track, "dance").status_code == 422
    wrong_report = report(client, bearer(app, create_user(db)), "user", owner).json()["id"]
    assert act(client, admin, "track", track, "warn", report_id=wrong_report).status_code == 422
    assert track_state(db, track)[0] == "published"


# --- profiles, warnings, bans -------------------------------------------------------------


def test_admin_clears_a_profiles_bio_and_avatar(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    moderator = make_admin(db)
    admin = bearer(app, moderator)
    user, reporter = create_user(db), create_user(db)
    storage: Storage = app.state.storage
    storage.ensure_bucket()
    key = f"avatars/{user}.webp"
    response = httpx.put(
        storage.presign_put(key, "image/webp", expires=60),
        content=b"RIFF0000WEBP",
        headers={"Content-Type": "image/webp"},
    )
    assert response.status_code == 200
    set_row(
        db, "UPDATE users SET bio = 'something bad', avatar_key = :k WHERE id = :id", k=key, id=user
    )
    report_id = report(client, bearer(app, reporter), "user", user).json()["id"]
    assert storage.head(key) is not None

    cleared = act(
        client, admin, "user", user, "clear_profile", note="offensive", report_id=report_id
    )
    assert cleared.status_code == 200, cleared.text
    assert cleared.json()["resolved_reports"] == 1
    row = rows(
        db,
        "SELECT bio, avatar_key, profile_cleared_at, display_name FROM users WHERE id = :id",
        id=user,
    )[0]
    assert row.bio is None and row.avatar_key is None and row.profile_cleared_at is not None
    assert row.display_name == "Test user"
    assert storage.head(key) is None
    audit = rows(
        db, "SELECT actor_id, action, details FROM audit_log WHERE target_id = :id", id=user
    )[0]
    assert audit.actor_id == moderator and audit.action == "moderation.clear_profile"
    assert audit.details["note"] == "offensive"
    # Clearing an empty profile works too.
    assert act(client, admin, "user", user, "clear_profile").status_code == 200


def test_warn_is_recorded_and_changes_nothing(app: FastAPI, client: TestClient, db: Engine) -> None:
    moderator = make_admin(db)
    admin = bearer(app, moderator)
    owner = create_user(db)
    track = make_track(db, owner)
    comment = make_comment(db, track, owner)
    for target_type, target_id in [("track", track), ("comment", comment), ("user", owner)]:
        assert act(client, admin, target_type, target_id, "warn", note="careful").status_code == 200
        logged = rows(
            db,
            "SELECT m.action, m.note, a.action AS audited FROM moderation_actions m "
            "JOIN audit_log a ON a.target_id = m.target_id WHERE m.target_id = :id",
            id=target_id,
        )
        assert [(r.action, r.note, r.audited) for r in logged] == [
            ("warn", "careful", "moderation.warn")
        ]
    assert track_state(db, track)[0] == "published"


def test_ban_blocks_the_account_and_restore_lifts_it(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    moderator = make_admin(db)
    admin = bearer(app, moderator)
    user, other = create_user(db), create_user(db)
    track = make_track(db, user)
    set_row(
        db,
        "INSERT INTO refresh_tokens (user_id, token_hash, family_id, expires_at) "
        "VALUES (:u, :h, :f, now() + interval '1 day')",
        u=user,
        h=b"x" * 32,
        f=uuid4(),
    )

    banned = act(client, admin, "user", user, "ban", note="harassment")
    assert banned.status_code == 200, banned.text
    assert rows(db, "SELECT status FROM users WHERE id = :id", id=user)[0].status == "banned"
    live = rows(
        db,
        "SELECT count(*) AS n FROM refresh_tokens WHERE user_id = :id AND revoked_at IS NULL",
        id=user,
    )
    assert live[0].n == 0
    # The access token stops working, and the account's tracks disappear for others.
    assert client.get("/me/blocks", headers=bearer(app, user)).status_code == 401
    assert client.get(f"/tracks/{track}", headers=bearer(app, other)).status_code == 404
    assert act(client, admin, "user", user, "ban").status_code == 409

    assert act(client, admin, "user", user, "restore").status_code == 200
    assert client.get("/me/blocks", headers=bearer(app, user)).status_code == 200
    assert client.get(f"/tracks/{track}", headers=bearer(app, other)).status_code == 200
    assert act(client, admin, "user", user, "restore").status_code == 409

    # Administrators cannot be banned, not even by themselves.
    assert act(client, admin, "user", moderator, "ban").status_code == 422
    other_admin = make_admin(db)
    assert act(client, admin, "user", other_admin, "ban").status_code == 422


# --- strikes ------------------------------------------------------------------------------


def test_the_third_upheld_copyright_strike_bans_uploads(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin = bearer(app, make_admin(db))
    uploader = create_user(db)
    headers = bearer(app, uploader)
    tracks = [make_track(db, uploader) for _ in range(2)]
    tracks.append(make_track(db, uploader, status="draft"))

    for number, track in enumerate(tracks, start=1):
        # The third track is a draft, which nobody can report: the strike needs no report.
        extra: dict[str, str] = {}
        if number < 3:
            reported = report(client, bearer(app, create_user(db)), "track", track, "copyright")
            extra["report_id"] = reported.json()["id"]
        struck = act(client, admin, "track", track, "uphold_copyright_strike", **extra)
        assert struck.status_code == 200, struck.text
        body = struck.json()
        assert body["strike_count"] == number
        assert body["upload_banned"] is (number == 3)
        assert body["resolved_reports"] == (1 if extra else 0)
        banned = rows(db, "SELECT upload_banned FROM users WHERE id = :id", id=uploader)[0]
        assert banned.upload_banned is (number == 3)
        if number < 3:
            # Not banned yet: uploads still start.
            created = client.post(
                "/tracks", json={"title": "More", "content_type": "audio/mpeg"}, headers=headers
            )
            assert created.status_code == 201, created.text

    # The upheld strikes took the live tracks down; the draft had nothing to take down.
    assert [track_state(db, t)[0] for t in tracks] == ["removed", "removed", "draft"]
    strikes = rows(
        db,
        "SELECT s.kind, m.action FROM strikes s JOIN moderation_actions m "
        "ON m.id = s.moderation_action_id WHERE s.user_id = :id",
        id=uploader,
    )
    assert len(strikes) == 3
    assert {(s.kind, s.action) for s in strikes} == {("copyright", "uphold_copyright_strike")}
    audit = rows(
        db,
        "SELECT details FROM audit_log WHERE target_id = :id "
        "AND action = 'moderation.uphold_copyright_strike'",
        id=tracks[2],
    )[0]
    assert audit.details["strike_count"] == 3 and audit.details["upload_banned"] is True

    # Every step of an upload is refused with a problem the client can recognise.
    refused = client.post(
        "/tracks", json={"title": "Again", "content_type": "audio/mpeg"}, headers=headers
    )
    assert refused.status_code == 403
    assert refused.json()["type"] == PROBLEMS + "upload-banned"
    ready = make_track(db, uploader, status="ready")
    for method, path in [
        ("post", f"/tracks/{tracks[2]}/complete"),
        ("post", f"/tracks/{ready}/publish"),
    ]:
        response = getattr(client, method)(path, headers=headers)
        assert response.status_code == 403, path
        assert response.json()["type"] == PROBLEMS + "upload-banned"
    assert track_state(db, ready)[0] == "ready"
    # The account itself still works.
    assert client.get("/me/blocks", headers=headers).status_code == 200


def test_a_strike_is_upheld_once_per_track(app: FastAPI, client: TestClient, db: Engine) -> None:
    admin = bearer(app, make_admin(db))
    uploader = create_user(db)
    track = make_track(db, uploader)
    assert act(client, admin, "track", track, "uphold_copyright_strike").status_code == 200
    again = act(client, admin, "track", track, "uphold_copyright_strike")
    assert again.status_code == 409
    count = rows(db, "SELECT count(*) AS n FROM strikes WHERE user_id = :id", id=uploader)[0].n
    assert count == 1
    # Restoring the track does not undo the strike.
    assert act(client, admin, "track", track, "restore").status_code == 200
    count = rows(db, "SELECT count(*) AS n FROM strikes WHERE user_id = :id", id=uploader)[0].n
    assert count == 1
