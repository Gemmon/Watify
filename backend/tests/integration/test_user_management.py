"""Administrator user management and the signed-in reports view (#116)."""

from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from threading import Barrier
from typing import Literal
from uuid import UUID, uuid4

import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine
from sqlalchemy.exc import IntegrityError
from structlog.testing import capture_logs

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
    set_row,
)
from tests.database import alembic_config, needs_database, scratch_database
from tests.integration.test_auth import (
    ANDROID,
    PASSWORD,
    WEB_URL,
    android_refresh,
    login,
    new_email,
    register,
    register_verified,
    token_from,
)
from tests.integration.test_moderation import act, report, rows
from watify.accounts.service import normalised_email_sha256
from watify.accounts.suspensions import lift_due_suspensions
from watify.admin import main as admin_cli
from watify.api import create_app

pytestmark = needs_database
DIRECTORY = "/admin/users"


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return create_app(make_settings(database_url=migrated_database_url, public_web_url=WEB_URL))


def registered_user(client: TestClient, db: Engine) -> tuple[str, UUID]:
    email = new_email()
    register_verified(client, email)
    user_id: UUID = rows(db, "SELECT id FROM users WHERE email = :email", email=email)[0].id
    return email, user_id


@pytest.mark.parametrize(
    ("method", "path", "body"),
    [
        ("GET", DIRECTORY, None),
        ("GET", DIRECTORY + "/{id}", None),
        ("PUT", DIRECTORY + "/{id}/role", {"role": "admin"}),
        ("POST", "/admin/moderation/{id}/actions", {"target_type": "user", "action": "warn"}),
    ],
)
def test_admin_routes_require_the_database_role(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    method: str,
    path: str,
    body: dict[str, str] | None,
) -> None:
    user = create_user(db)
    path = path.format(id=user)
    assert client.request(method, path, json=body).status_code == 401
    assert client.request(method, path, json=body, headers=bearer(app, user)).status_code == 403


def test_directory_search_paging_and_audit(app: FastAPI, client: TestClient, db: Engine) -> None:
    admin, first, second = make_admin(db), create_user(db), create_user(db)
    headers = bearer(app, admin)
    stem = f"audited-{uuid4().hex}"
    email = f"{stem}@privatemail.example"
    set_row(
        db,
        "UPDATE users SET email = :email, display_name = 'Fjord Viola' WHERE id = :id",
        id=first,
        email=email,
    )
    set_row(db, "UPDATE users SET display_name = 'Fjord Viola' WHERE id = :id", id=second)
    exact = client.get(DIRECTORY, params={"q": email.upper()}, headers=headers)
    assert exact.status_code == 200 and exact.headers["cache-control"] == "no-store"
    assert [item["id"] for item in exact.json()["items"]] == [str(first)]
    for query in (stem, "%@privatemail.example", f"{stem}%"):
        response = client.get(DIRECTORY, params={"q": query}, headers=headers)
        assert response.status_code == 200 and response.json()["items"] == []
    params = {"q": "Fjord Voila", "role": "user", "status": "active", "limit": 1}
    page = client.get(DIRECTORY, headers=headers, params=params).json()
    later = client.get(
        DIRECTORY, headers=headers, params={**params, "cursor": page["next_cursor"]}
    ).json()
    assert {page["items"][0]["id"], later["items"][0]["id"]} == {str(first), str(second)}
    assert client.get(DIRECTORY, headers=headers, params={"cursor": "broken"}).status_code == 400
    assert client.get(DIRECTORY, headers=headers, params={"role": "other"}).status_code == 422
    assert client.get(DIRECTORY, headers=headers, params={"status": "other"}).status_code == 422
    detail = client.get(f"{DIRECTORY}/{first}", headers=headers)
    assert detail.status_code == 200 and detail.json()["email"] == email
    audit = rows(
        db,
        "SELECT target_id, details FROM audit_log WHERE actor_id = :id "
        "AND action = 'admin.view_user' ORDER BY created_at, id",
        id=admin,
    )
    assert [(a.target_id, a.details) for a in audit] == [
        *((None, {"count": n}) for n in (1, 0, 0, 0, 1, 1)),
        (first, {}),
    ]


def test_directory_email_search_ignores_similar_display_names(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, similar = create_user(db), create_user(db)
    headers = bearer(app, make_admin(db))
    email = f"author-{uuid4().hex[:12]}@example.com"
    similar_name = email.replace("@", " ")
    set_row(db, "UPDATE users SET email = :email WHERE id = :id", email=email, id=owner)
    set_row(
        db, "UPDATE users SET display_name = :name WHERE id = :id", name=similar_name, id=similar
    )

    exact = client.get(DIRECTORY, params={"q": email}, headers=headers)
    assert exact.status_code == 200
    assert [item["id"] for item in exact.json()["items"]] == [str(owner)]

    by_name = client.get(DIRECTORY, params={"q": similar_name}, headers=headers)
    assert by_name.status_code == 200
    assert [item["id"] for item in by_name.json()["items"]] == [str(similar)]

    set_row(db, "UPDATE users SET status = 'deleted' WHERE id = :id", id=owner)
    deleted = client.get(DIRECTORY, params={"q": email}, headers=headers)
    assert deleted.status_code == 200 and deleted.json()["items"] == []


def test_actions_on_unreported_user_and_detail(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin, owner, reader = make_admin(db), create_user(db), create_user(db)
    headers = bearer(app, admin)
    track = make_track(db, owner)
    playlist = make_playlist(db, owner)
    comment = make_comment(db, track, owner)
    set_row(db, "UPDATE users SET bio = 'old bio' WHERE id = :id", id=owner)
    for action in ("warn", "clear_profile", "ban", "restore"):
        response = act(client, headers, "user", owner, action)
        assert response.status_code == 200, response.text
        assert response.json()["resolved_reports"] == 0

    for kind, target in [
        ("track", track),
        ("comment", comment),
        ("playlist", playlist),
        ("user", owner),
    ]:
        assert report(client, bearer(app, reader), kind, target).status_code == 201
    assert act(client, headers, "track", track, "warn").status_code == 200
    response = client.get(f"{DIRECTORY}/{owner}", headers=headers)
    assert response.status_code == 200, response.text
    user = response.json()
    assert user["bio"] is None and user["status"] == "active"
    assert user["track_counts"] == {"published": 1}
    assert [a["action"] for a in user["history"]["items"]] == [
        "warn",
        "restore",
        "ban",
        "clear_profile",
        "warn",
    ]
    assert {r["target_type"]: r["status"] for r in user["reports"]["items"]} == {
        "track": "resolved",
        "comment": "open",
        "playlist": "open",
        "user": "open",
    }
    assert (
        client.get(
            f"{DIRECTORY}/{owner}", headers=headers, params={"reports_cursor": "broken"}
        ).status_code
        == 400
    )


def test_suspend_notice_expiry_and_session_revocation(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin = make_admin(db)
    email, user = registered_user(client, db)
    signed_in = login(client, email, ANDROID)
    assert signed_in.status_code == 200
    refresh = signed_in.json()["refresh_token"]
    reason = "<b>Seven days</b>"
    staff = bearer(app, admin)
    response = act(
        client,
        staff,
        "user",
        user,
        "suspend",
        days=7,
        reason_for_user=f"  {reason}  ",
        note="for staff",
    )
    assert response.status_code == 201, response.text
    assert client.get("/me", headers=bearer(app, user)).status_code == 401
    assert android_refresh(client, refresh).status_code == 401
    wrong = client.post("/auth/login", json={"email": email, "password": "incorrect"})
    assert wrong.status_code == 401 and "reason" not in wrong.json()

    banned = login(client, email)
    assert banned.status_code == 403
    notice = banned.json()
    assert notice["type"].endswith("/account-banned") and notice["reason"] == reason
    assert email not in banned.text and "for staff" not in banned.text
    (saved,) = rows(db, "SELECT banned_until, updated_at FROM users WHERE id = :id", id=user)
    assert datetime.fromisoformat(notice["banned_until"]) == saved.banned_until
    assert (saved.banned_until - saved.updated_at).days == 7
    (audit,) = rows(db, "SELECT details FROM audit_log WHERE target_id = :id", id=user)
    assert "reason_for_user" not in audit.details and reason not in str(audit.details)

    expire(db, user)
    assert login(client, email).status_code == 200
    assert android_refresh(client, refresh).status_code == 401
    assert client.get("/me", headers=bearer(app, user)).status_code == 200
    assert_restored_once(db, user)
    exported = client.get("/me/export", headers=bearer(app, user)).json()
    assert exported["profile"]["banned_until"] is None
    assert [a["reason_for_user"] for a in exported["account_actions"]] == [reason]
    assert set(exported["account_actions"][0]) == {"action", "created_at", "reason_for_user"}


def expire(db: Engine, user: UUID) -> None:
    set_row(
        db, "UPDATE users SET banned_until = now() - interval '1 minute' WHERE id = :id", id=user
    )


def assert_restored_once(db: Engine, user: UUID) -> None:
    (account,) = rows(db, "SELECT status, banned_until FROM users WHERE id = :id", id=user)
    assert (account.status, account.banned_until) == ("active", None)
    (action,) = rows(
        db, "SELECT * FROM moderation_actions WHERE target_id = :id AND action = 'restore'", id=user
    )
    assert action.moderator_id is None and action.note == "Suspension expired"


@pytest.mark.parametrize("entry", ["request", "refresh", "forgot", "reset", "confirm_email", "job"])
def test_other_expiry_checks(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    entry: Literal["request", "refresh", "forgot", "reset", "confirm_email", "job"],
) -> None:
    email, user = registered_user(client, db)
    staff = bearer(app, make_admin(db))
    token = login(client, email, ANDROID).json()["refresh_token"]
    with capture_logs() as logs:
        assert client.post("/auth/password/forgot", json={"email": email}).status_code == 202
    reset = token_from(logs, "reset-password")
    email_confirmation = None
    if entry == "confirm_email":
        with capture_logs() as logs:
            assert (
                client.post(
                    "/me/email",
                    json={"password": PASSWORD, "new_email": new_email()},
                    headers=bearer(app, user),
                ).status_code
                == 202
            )
        email_confirmation = token_from(logs, "confirm-email-change")
    assert act(client, staff, "user", user, "suspend", days=1).status_code == 201
    expire(db, user)
    match entry:
        case "request":
            assert client.get("/me", headers=bearer(app, user)).status_code == 200
        case "refresh":
            assert android_refresh(client, token).status_code == 401
        case "forgot":
            with capture_logs() as logs:
                assert (
                    client.post("/auth/password/forgot", json={"email": email}).status_code == 202
                )
            assert token_from(logs, "reset-password")
        case "reset":
            assert (
                client.post(
                    "/auth/password/reset",
                    json={"token": reset, "password": "Another password 49!"},
                ).status_code
                == 204
            )
        case "confirm_email":
            assert (
                client.post("/auth/email/confirm", json={"token": email_confirmation}).status_code
                == 204
            )
        case "job":

            async def sweep() -> None:
                async with app.state.sessionmaker() as session:
                    assert await lift_due_suspensions(session) >= 1
                    assert await lift_due_suspensions(session) == 0

            assert client.portal is not None
            client.portal.call(sweep)
    assert_restored_once(db, user)


def test_bans_stay_permanent_and_admins_cannot_be_suspended(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin, other = make_admin(db), make_admin(db)
    email, user = registered_user(client, db)
    staff = bearer(app, admin)
    for administrator in (admin, other):
        assert act(client, staff, "user", administrator, "suspend", days=7).status_code == 422
        assert act(client, staff, "user", administrator, "ban").status_code == 422
    for extra in ({}, {"days": 0}, {"days": 366}, {"days": 7, "reason_for_user": "x" * 501}):
        assert act(client, staff, "user", user, "suspend", **extra).status_code == 422
    assert act(client, staff, "user", user, "suspend", days=7).status_code == 201
    assert act(client, staff, "user", user, "restore").status_code == 200
    assert (
        act(client, staff, "user", user, "suspend", days=7, reason_for_user="old").status_code
        == 201
    )
    # Expiry is due, but a ban that acquires the row first must win.
    expire(db, user)
    assert act(client, staff, "user", user, "ban", reason_for_user="permanent").status_code == 200
    assert act(client, staff, "user", user, "suspend", days=1).status_code == 409
    banned = login(client, email)
    assert banned.status_code == 403
    assert banned.json()["banned_until"] is None and banned.json()["reason"] == "permanent"


def test_role_changes_are_immediate_and_mutual_demotion_is_serialized(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin, user = make_admin(db), create_user(db)
    staff, promoted = bearer(app, admin), bearer(app, user)
    assert (
        client.put(f"{DIRECTORY}/{user}/role", json={"role": "admin"}, headers=staff).status_code
        == 200
    )
    assert client.get(DIRECTORY, headers=promoted).status_code == 200
    assert (
        client.put(f"{DIRECTORY}/{admin}/role", json={"role": "user"}, headers=staff).status_code
        == 409
    )

    barrier = Barrier(2)

    def demote(target: UUID, headers: dict[str, str]) -> int:
        barrier.wait(timeout=10)
        return client.put(
            f"{DIRECTORY}/{target}/role", json={"role": "user"}, headers=headers
        ).status_code

    with ThreadPoolExecutor(max_workers=2) as pool:
        a = pool.submit(demote, user, staff)
        b = pool.submit(demote, admin, promoted)
        assert sorted([a.result(timeout=30), b.result(timeout=30)]) == [200, 403]
    assert sorted(client.get(DIRECTORY, headers=h).status_code for h in (staff, promoted)) == [
        200,
        403,
    ]
    events = rows(
        db,
        "SELECT action FROM audit_log WHERE actor_id IN (:admin, :user) "
        "AND action IN ('admin.promote', 'admin.demote') ORDER BY created_at, id",
        admin=admin,
        user=user,
    )
    assert [event.action for event in events] == ["admin.promote", "admin.demote"]


@pytest.mark.parametrize(
    "hide", ["removed", "private", "blocked", "reverse_block", "banned", "deleted_owner", "deleted"]
)
def test_my_reports_hide_labels_when_visibility_changes(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    hide: Literal[
        "removed", "private", "blocked", "reverse_block", "banned", "deleted_owner", "deleted"
    ],
) -> None:
    admin, owner, reader = make_admin(db), create_user(db), create_user(db)
    staff, viewer = bearer(app, admin), bearer(app, reader)
    track = make_track(db, owner)
    comment = make_comment(db, track, owner)
    secret_text = "reported comment " + "x" * 100
    set_row(db, "UPDATE comments SET body = :body WHERE id = :id", id=comment, body=secret_text)
    sent = report(client, viewer, "comment", comment, details="reporter details")
    assert sent.status_code == 201
    assert client.get("/me/reports").status_code == 401
    assert client.get("/me/reports", headers=staff).json()["items"] == []
    before = client.get("/me/reports", headers=viewer).json()["items"][0]
    assert before["target_label"] == secret_text[:80]
    assert before["state"] == "open" and before["outcome"] is None
    match hide:
        case "removed":
            assert (
                act(client, staff, "comment", comment, "remove", note="staff only").status_code
                == 200
            )
        case "private":
            set_row(db, "UPDATE tracks SET visibility = 'private' WHERE id = :id", id=track)
        case "blocked":
            block(db, reader, owner)
        case "reverse_block":
            block(db, owner, reader)
        case "banned":
            assert act(client, staff, "user", owner, "ban").status_code == 200
        case "deleted_owner":
            set_row(db, "UPDATE users SET status = 'deleted' WHERE id = :id", id=owner)
        case "deleted":
            set_row(db, "DELETE FROM comments WHERE id = :id", id=comment)
    response = client.get("/me/reports", headers=viewer)
    assert response.status_code == 200, response.text
    (item,) = response.json()["items"]
    assert item["target_label"] is None and item["id"] == sent.json()["id"]
    assert set(item) == {"id", "target_type", "target_label", "submitted_at", "state", "outcome"}
    if hide == "removed":
        assert (item["state"], item["outcome"]) == ("resolved", "action_taken")


def test_report_paging_and_no_action(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner, reader = create_user(db), create_user(db)
    viewer = bearer(app, reader)
    first = report(client, viewer, "track", make_track(db, owner)).json()["id"]
    second = report(client, viewer, "playlist", make_playlist(db, owner)).json()["id"]
    set_row(
        db, "UPDATE reports SET status = 'resolved', resolved_at = now() WHERE id = :id", id=first
    )
    path = "/me/reports"
    a = client.get(path, headers=viewer, params={"limit": 1}).json()
    b = client.get(path, headers=viewer, params={"limit": 1, "cursor": a["next_cursor"]}).json()
    assert a["items"][0]["id"] == second
    assert (b["items"][0]["id"], b["items"][0]["outcome"]) == (first, "no_action")
    assert b["next_cursor"] is None
    assert client.get(path, headers=viewer, params={"cursor": "broken"}).status_code == 400
    assert client.get(path, headers=viewer, params={"limit": 0}).status_code == 422


def test_unblocking_from_settings_api(app: FastAPI, client: TestClient, db: Engine) -> None:
    blocker, blocked = create_user(db), create_user(db)
    headers = bearer(app, blocker)
    assert client.put(f"/users/{blocked}/block", headers=headers).status_code == 204
    (entry,) = client.get("/me/blocks", headers=headers).json()["items"]
    assert entry["user_id"] == str(blocked) and entry["blocked_at"] and entry["avatar_url"] is None
    assert client.delete(f"/users/{blocked}/block", headers=headers).status_code == 204
    assert client.get("/me/blocks", headers=headers).json()["items"] == []


def test_deleting_a_suspended_user_erases_the_notice_and_blocks_sign_up_until_the_end(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    email, user = registered_user(client, db)
    staff = bearer(app, make_admin(db))
    response = act(client, staff, "user", user, "suspend", days=7, reason_for_user="private notice")
    assert response.status_code == 201
    deletion = client.request(
        "DELETE", "/me", json={"password": PASSWORD}, headers=bearer(app, user)
    )
    assert deletion.status_code == 202, deletion.text
    (account,) = rows(db, "SELECT status, banned_until FROM users WHERE id = :id", id=user)
    assert (account.status, account.banned_until) == ("deleted", None)
    (action,) = rows(
        db, "SELECT reason_for_user FROM moderation_actions WHERE target_id = :id", id=user
    )
    assert action.reason_for_user is None
    sha = normalised_email_sha256(email)
    (identity,) = rows(
        db, "SELECT reason, expires_at FROM banned_identities WHERE email_sha256 = :sha", sha=sha
    )
    assert identity.reason == "suspension" and identity.expires_at is not None

    # The account row is gone once the job ran; the address cannot sign up before the end.
    set_row(db, "DELETE FROM users WHERE id = :id", id=user)
    assert register(client, email).status_code == 202  # the same answer as any registration
    assert not rows(db, "SELECT 1 FROM users WHERE email = :email", email=email)

    # After the end it can, and the daily job forgets the hash.
    set_row(
        db,
        "UPDATE banned_identities SET expires_at = now() - interval '1 second' "
        "WHERE email_sha256 = :sha",
        sha=sha,
    )

    async def sweep() -> None:
        async with app.state.sessionmaker() as session:
            await lift_due_suspensions(session)

    assert client.portal is not None
    client.portal.call(sweep)
    assert not rows(db, "SELECT 1 FROM banned_identities WHERE email_sha256 = :sha", sha=sha)
    assert register(client, email).status_code == 202
    assert rows(db, "SELECT 1 FROM users WHERE email = :email", email=email)


def test_a_strike_or_a_ban_outlasts_a_suspension_hash(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    sha = normalised_email_sha256(new_email())
    set_row(
        db,
        "INSERT INTO banned_identities (email_sha256, reason, expires_at) "
        "VALUES (:sha, 'suspension', now() + interval '7 days')",
        sha=sha,
    )
    with pytest.raises(IntegrityError):
        # A suspension's row always ends; any other reason never does.
        set_row(
            db,
            "INSERT INTO banned_identities (email_sha256, reason) VALUES (:sha, 'suspension')",
            sha=normalised_email_sha256(new_email()),
        )
    tombstone = create_user(db)
    set_row(
        db,
        "UPDATE users SET email = :email, status = 'deleted' WHERE id = :id",
        email=sha + "@deleted.invalid",
        id=tombstone,
    )
    staff = bearer(app, make_admin(db))
    track = make_track(db, tombstone)
    assert act(client, staff, "track", track, "uphold_copyright_strike").status_code == 200
    (identity,) = rows(
        db, "SELECT reason, expires_at FROM banned_identities WHERE email_sha256 = :sha", sha=sha
    )
    assert (identity.reason, identity.expires_at) == ("copyright_strikes", None)


def test_approving_reported_content_tells_the_reporter_no_action(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, reader = create_user(db), create_user(db)
    viewer, staff = bearer(app, reader), bearer(app, make_admin(db))
    track = make_track(db, owner)
    sent = report(client, viewer, "track", track)
    assert sent.status_code == 201
    set_row(db, "UPDATE tracks SET status = 'held_for_review' WHERE id = :id", id=track)
    assert act(client, staff, "track", track, "restore").status_code == 200
    (item,) = client.get("/me/reports", headers=viewer).json()["items"]
    assert (item["state"], item["outcome"]) == ("resolved", "no_action")
    with pytest.raises(IntegrityError):
        set_row(db, "UPDATE reports SET outcome = 'dismissed' WHERE id = :id", id=sent.json()["id"])


def test_rolling_back_0015_restores_suspended_accounts() -> None:
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        db = create_engine(url)
        try:
            suspended, banned = create_user(db), create_user(db)
            set_row(
                db,
                "UPDATE users SET status = 'banned', banned_until = now() + interval '7 days' "
                "WHERE id = :id",
                id=suspended,
            )
            set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=banned)
            set_row(
                db,
                "INSERT INTO banned_identities (email_sha256, reason, expires_at) "
                "VALUES (:sha, 'suspension', now() + interval '7 days')",
                sha=normalised_email_sha256(new_email()),
            )
            command.downgrade(alembic_config(url), "0014")
            states = {
                row.id: row.status
                for row in rows(
                    db, "SELECT id, status FROM users WHERE id IN (:a, :b)", a=suspended, b=banned
                )
            }
            assert states == {suspended: "active", banned: "banned"}
            assert not rows(db, "SELECT 1 FROM banned_identities")
        finally:
            db.dispose()


def test_last_active_admin_excludes_deleted_and_banned_admins(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        db = create_engine(url)
        app = create_app(make_settings(database_url=url, public_web_url=WEB_URL))
        try:
            with make_client(app) as client:
                email, admin = registered_user(client, db)
                assert not rows(db, "SELECT id FROM users WHERE role = 'admin'")
                role_path = f"{DIRECTORY}/{admin}/role"
                promote = {"role": "admin"}
                assert client.put(role_path, json=promote).status_code == 401
                assert (
                    client.put(role_path, json=promote, headers=bearer(app, admin)).status_code
                    == 403
                )
                assert not rows(db, "SELECT id FROM users WHERE role = 'admin'")
                monkeypatch.setenv("DATABASE_URL", url)
                assert admin_cli(["promote", email]) == 0
                (first_admin,) = rows(db, "SELECT id FROM users WHERE role = 'admin'")
                assert first_admin.id == admin
                banned, deleted, replacement = make_admin(db), make_admin(db), create_user(db)
                set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=banned)
                set_row(db, "UPDATE users SET status = 'deleted' WHERE id = :id", id=deleted)
                headers = bearer(app, admin)
                assert (
                    client.put(
                        f"{DIRECTORY}/{admin}/role", json={"role": "user"}, headers=headers
                    ).status_code
                    == 409
                )
                assert (
                    client.request(
                        "DELETE", "/me", json={"password": PASSWORD}, headers=headers
                    ).status_code
                    == 409
                )
                assert (
                    client.put(
                        f"{DIRECTORY}/{replacement}/role", json={"role": "admin"}, headers=headers
                    ).status_code
                    == 200
                )
                assert (
                    client.request(
                        "DELETE", "/me", json={"password": PASSWORD}, headers=headers
                    ).status_code
                    == 202
                )
                assert client.get(DIRECTORY, headers=bearer(app, replacement)).status_code == 200
        finally:
            db.dispose()


def test_expiry_requests_racing_a_new_ban_leave_a_permanent_ban(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    admin, user = make_admin(db), create_user(db)
    staff, viewer = bearer(app, admin), bearer(app, user)
    assert act(client, staff, "user", user, "suspend", days=1).status_code == 201
    expire(db, user)
    barrier = Barrier(3)

    def visit() -> int:
        barrier.wait(timeout=10)
        return client.get("/me", headers=viewer).status_code

    def ban() -> int:
        barrier.wait(timeout=10)
        return int(act(client, staff, "user", user, "ban").status_code)

    with ThreadPoolExecutor(max_workers=3) as pool:
        a, b = pool.submit(visit), pool.submit(visit)
        new_ban = pool.submit(ban)
        assert a.result(timeout=30) in (200, 401)
        assert b.result(timeout=30) in (200, 401)
        assert new_ban.result(timeout=30) == 200
    (account,) = rows(db, "SELECT status, banned_until FROM users WHERE id = :id", id=user)
    assert (account.status, account.banned_until) == ("banned", None)
    automatic = rows(
        db,
        "SELECT id FROM moderation_actions WHERE target_id = :id AND action = 'restore'",
        id=user,
    )
    assert len(automatic) <= 1
