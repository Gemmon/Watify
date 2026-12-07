"""Comments through the API against Postgres (#21, D-009, D-029, D-054)."""

from collections.abc import Iterator
from typing import Any
from uuid import UUID, uuid4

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
    make_settings,
    make_track,
    set_row,
)
from tests.database import needs_database
from watify.api import create_app

pytestmark = needs_database

PROBLEMS = "https://watify.app/problems/"


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    return create_app(
        make_settings(
            database_url=migrated_database_url, comment_blocked_words=["badword", "two words"]
        )
    )


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def post(
    client: TestClient,
    headers: dict[str, str],
    track: UUID,
    body: str = "Nice track",
    parent: UUID | str | None = None,
) -> Any:
    payload: dict[str, Any] = {"body": body}
    if parent is not None:
        payload["parent_id"] = str(parent)
    return client.post(f"/tracks/{track}/comments", json=payload, headers=headers)


def listing(client: TestClient, track: UUID, headers: dict[str, str] | None = None) -> Any:
    return client.get(f"/tracks/{track}/comments", headers=headers or {})


def bodies(response: Any) -> list[str]:
    return [item["body"] for item in response.json()["items"]]


def edit(client: TestClient, headers: dict[str, str], comment: str, body: str) -> Any:
    return client.patch(f"/comments/{comment}", json={"body": body}, headers=headers)


def accept_terms(db: Engine, user: UUID) -> None:
    # Imported here: importing watify.accounts.service before watify.api is circular.
    from watify.accounts.service import CURRENT_TERMS_SQL

    set_row(
        db,
        "INSERT INTO terms_acceptances (user_id, terms_version) "
        f"VALUES (:id, ({CURRENT_TERMS_SQL}))",
        id=user,
    )


def test_post_needs_an_account_and_accepted_terms(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    track = make_track(db, create_user(db))
    assert client.post(f"/tracks/{track}/comments", json={"body": "Hi"}).status_code == 401

    newcomer = create_user(db, accept_terms=False)
    refused = post(client, bearer(app, newcomer), track)
    assert refused.status_code == 403
    assert refused.json()["type"] == PROBLEMS + "terms-not-accepted"
    assert listing(client, track).json()["items"] == []

    accept_terms(db, newcomer)
    created = post(client, bearer(app, newcomer), track, "  First!  ")
    assert created.status_code == 201
    body = created.json()
    assert body["body"] == "First!"
    assert body["author_id"] == str(newcomer)
    assert body["parent_id"] is None
    assert body["removed"] is False


def test_reading_is_public_and_follows_track_visibility(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    owner, fan = create_user(db), create_user(db)
    track = make_track(db, owner)
    assert post(client, bearer(app, fan), track).status_code == 201

    anonymous = listing(client, track)
    assert anonymous.status_code == 200
    assert anonymous.json()["items"][0]["author_display_name"] == "Test user"

    private = make_track(db, owner, visibility="private")
    assert listing(client, private).status_code == 404
    assert listing(client, private, bearer(app, owner)).status_code == 200
    assert post(client, bearer(app, fan), private).status_code == 404
    assert listing(client, uuid4()).status_code == 404


def test_replies_go_one_level_deep(client: TestClient, app: FastAPI, db: Engine) -> None:
    owner, fan, other = create_user(db), create_user(db), create_user(db)
    track, elsewhere = make_track(db, owner), make_track(db, owner)
    top = post(client, bearer(app, fan), track, "Top").json()["id"]
    reply = post(client, bearer(app, other), track, "Reply", top)
    assert reply.status_code == 201
    assert reply.json()["parent_id"] == top

    assert post(client, bearer(app, fan), track, "Deeper", reply.json()["id"]).status_code == 422
    assert post(client, bearer(app, fan), elsewhere, "Wrong track", top).status_code == 422
    assert post(client, bearer(app, fan), track, "Ghost", uuid4()).status_code == 404

    page = listing(client, track).json()
    assert [c["body"] for c in page["items"]] == ["Top"]
    assert [r["body"] for r in page["items"][0]["replies"]] == ["Reply"]


def test_list_is_paged_oldest_first(client: TestClient, app: FastAPI, db: Engine) -> None:
    owner, fan = create_user(db), create_user(db)
    track = make_track(db, owner)
    created = [post(client, bearer(app, fan), track, f"Comment {i}").json()["id"] for i in range(5)]
    post(client, bearer(app, owner), track, "Reply", created[0])

    first = client.get(f"/tracks/{track}/comments", params={"limit": 2})
    assert [c["id"] for c in first.json()["items"]] == created[:2]
    assert len(first.json()["items"][0]["replies"]) == 1
    cursor = first.json()["next_cursor"]
    second = client.get(f"/tracks/{track}/comments", params={"limit": 3, "cursor": cursor})
    assert [c["id"] for c in second.json()["items"]] == created[2:]
    assert second.json()["next_cursor"] is None
    assert client.get(f"/tracks/{track}/comments", params={"cursor": "nope"}).status_code == 400


def test_author_edits_own_comment_only(client: TestClient, app: FastAPI, db: Engine) -> None:
    owner, fan, other = create_user(db), create_user(db), create_user(db)
    track = make_track(db, owner)
    comment = post(client, bearer(app, fan), track, "Typo").json()["id"]

    edited = edit(client, bearer(app, fan), comment, "Fixed")
    assert edited.status_code == 200
    assert edited.json()["body"] == "Fixed"
    assert edited.json()["edited_at"] is not None

    assert edit(client, bearer(app, other), comment, "Mine").status_code == 403
    assert edit(client, bearer(app, owner), comment, "Mine").status_code == 403
    assert client.patch(f"/comments/{comment}", json={"body": "Anon"}).status_code == 401
    assert edit(client, bearer(app, fan), str(uuid4()), "Ghost").status_code == 404
    assert edit(client, bearer(app, fan), comment, "badword").status_code == 422
    assert bodies(listing(client, track)) == ["Fixed"]

    set_row(db, "UPDATE comments SET removed_at = now() WHERE id = :id", id=comment)
    assert edit(client, bearer(app, fan), comment, "Again").status_code == 409


def test_edit_needs_current_terms(client: TestClient, app: FastAPI, db: Engine) -> None:
    track = make_track(db, create_user(db))
    fan = create_user(db)
    comment = post(client, bearer(app, fan), track).json()["id"]
    set_row(db, "DELETE FROM terms_acceptances WHERE user_id = :id", id=fan)
    refused = edit(client, bearer(app, fan), comment, "New")
    assert refused.status_code == 403
    assert refused.json()["type"] == PROBLEMS + "terms-not-accepted"


def row(db: Engine, comment: str) -> Any:
    with db.begin() as connection:
        return connection.execute(
            text("SELECT deleted_at, deleted_by, removed_at FROM comments WHERE id = :id"),
            {"id": comment},
        ).one()


def test_author_and_track_owner_delete_others_cannot(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    owner, fan, other = create_user(db), create_user(db), create_user(db)
    track = make_track(db, owner)
    mine = post(client, bearer(app, fan), track, "Mine").json()["id"]
    theirs = post(client, bearer(app, fan), track, "Theirs").json()["id"]
    reply = post(client, bearer(app, other), track, "Reply", theirs).json()["id"]

    assert client.delete(f"/comments/{mine}", headers=bearer(app, other)).status_code == 403
    assert client.delete(f"/comments/{mine}").status_code == 401
    assert client.delete(f"/comments/{mine}", headers=bearer(app, fan)).status_code == 204
    # Deleting again is fine for the author, and a stranger learns nothing.
    assert client.delete(f"/comments/{mine}", headers=bearer(app, fan)).status_code == 204
    assert client.delete(f"/comments/{mine}", headers=bearer(app, other)).status_code == 404
    assert row(db, mine).deleted_by == fan
    assert client.delete(f"/comments/{uuid4()}", headers=bearer(app, fan)).status_code == 404

    # The track's owner deletes someone else's comment; the replies under it are hidden too.
    assert client.delete(f"/comments/{theirs}", headers=bearer(app, owner)).status_code == 204
    assert row(db, theirs).deleted_by == owner
    for headers in ({}, bearer(app, fan), bearer(app, other), bearer(app, owner)):
        assert listing(client, track, headers).json()["items"] == []
    assert row(db, reply).deleted_at is None  # soft: the reply row stays, hidden with its parent
    assert edit(client, bearer(app, other), reply, "Still here?").status_code == 404


def test_deleted_comment_cannot_be_edited_or_replied_to(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    owner, fan = create_user(db), create_user(db)
    track = make_track(db, owner)
    comment = post(client, bearer(app, fan), track, "Oops").json()["id"]
    assert client.delete(f"/comments/{comment}", headers=bearer(app, fan)).status_code == 204
    assert edit(client, bearer(app, fan), comment, "Undo").status_code == 404
    assert post(client, bearer(app, owner), track, "Reply", comment).status_code == 404


def test_deleting_keeps_reports_open_and_moderators_can_still_read_it(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    owner, fan, reporter = create_user(db), create_user(db), create_user(db)
    admin = make_admin(db)
    track = make_track(db, owner)
    comment = post(client, bearer(app, fan), track, "Rude words").json()["id"]
    filed = client.post(
        "/reports",
        json={"target_type": "comment", "target_id": comment, "reason": "abuse"},
        headers=bearer(app, reporter),
    )
    assert filed.status_code == 201
    assert client.delete(f"/comments/{comment}", headers=bearer(app, owner)).status_code == 204
    with db.begin() as connection:
        status = connection.execute(
            text("SELECT status FROM reports WHERE id = :id"), {"id": filed.json()["id"]}
        ).scalar_one()
    assert status == "open"

    # A new report on the deleted comment finds nothing, but the earlier one is in the
    # queue with the text.
    late = client.post(
        "/reports",
        json={"target_type": "comment", "target_id": comment, "reason": "spam"},
        headers=bearer(app, create_user(db)),
    )
    assert late.status_code == 404
    items: list[dict[str, Any]] = []
    params: dict[str, Any] = {"limit": 100}
    while True:  # other tests share the database, so read page by page
        page = client.get("/admin/moderation", params=params, headers=bearer(app, admin))
        assert page.status_code == 200
        items += page.json()["items"]
        if page.json()["next_cursor"] is None:
            break
        params["cursor"] = page.json()["next_cursor"]
    queued = [item for item in items if item["target_id"] == comment]
    assert [item["target_label"] for item in queued] == ["Rude words"]

    # A moderator's removal and restore leave the user's deletion alone.
    url = f"/admin/moderation/{comment}/actions"
    removal = {"target_type": "comment", "action": "remove"}
    assert client.post(url, json=removal, headers=bearer(app, admin)).status_code == 200
    restore = {"target_type": "comment", "action": "restore"}
    assert client.post(url, json=restore, headers=bearer(app, admin)).status_code == 200
    state = row(db, comment)
    assert state.removed_at is None and state.deleted_at is not None
    assert listing(client, track, bearer(app, fan)).json()["items"] == []


def test_word_filter_rejects_whole_words_only(client: TestClient, app: FastAPI, db: Engine) -> None:
    track = make_track(db, create_user(db))
    headers = bearer(app, create_user(db))
    for body in ("This is a BADWORD!", "so Two   words it is", "Bad-word? no, BADWORD."):
        refused = post(client, headers, track, body)
        assert refused.status_code == 422, body
    assert post(client, headers, track, "badwords are fine, so is two or words").status_code == 201
    assert bodies(listing(client, track)) == ["badwords are fine, so is two or words"]


def test_body_limits(client: TestClient, app: FastAPI, db: Engine) -> None:
    track = make_track(db, create_user(db))
    headers = bearer(app, create_user(db))
    assert post(client, headers, track, "   ").status_code == 422
    assert post(client, headers, track, "x" * 2001).status_code == 422
    assert post(client, headers, track, "x" * 2000).status_code == 201


def test_rate_limit_answers_429_with_retry_after(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    track = make_track(db, create_user(db))
    headers = bearer(app, create_user(db))
    for i in range(10):
        assert post(client, headers, track, f"Comment {i}").status_code == 201
    limited = post(client, headers, track, "One too many")
    assert limited.status_code == 429
    assert int(limited.headers["retry-after"]) >= 1
    # The limit is per user.
    assert post(client, bearer(app, create_user(db)), track).status_code == 201


def test_comments_of_blocked_users_are_hidden_both_ways(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    owner, reader, troll = create_user(db), create_user(db), create_user(db)
    track = make_track(db, owner)
    top = post(client, bearer(app, owner), track, "Top").json()["id"]
    post(client, bearer(app, troll), track, "Boo reply", top)
    post(client, bearer(app, troll), track, "Boo")
    post(client, bearer(app, reader), track, "Reader")

    before = listing(client, track, bearer(app, reader)).json()["items"]
    assert [c["body"] for c in before] == ["Top", "Boo", "Reader"]
    assert len(before[0]["replies"]) == 1

    block(db, reader, troll)
    after = listing(client, track, bearer(app, reader)).json()["items"]
    assert [c["body"] for c in after] == ["Top", "Reader"]
    assert after[0]["replies"] == []
    # The blocked user does not see the blocker's comments either.
    assert bodies(listing(client, track, bearer(app, troll))) == ["Top", "Boo"]
    # Everyone else still sees everything.
    assert bodies(listing(client, track)) == ["Top", "Boo", "Reader"]


def test_blocked_user_cannot_reply_to_a_blocker(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    owner, troll = create_user(db), create_user(db)
    track = make_track(db, owner)
    top = post(client, bearer(app, owner), track, "Top").json()["id"]
    block(db, owner, troll)
    assert post(client, bearer(app, troll), track, "Hi", top).status_code == 404


def test_reported_comment_reaches_the_queue_and_moderator_removal_hides_it(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    owner, fan, reporter = create_user(db), create_user(db), create_user(db)
    admin = make_admin(db)
    track = make_track(db, owner)
    comment = post(client, bearer(app, fan), track, "Spam spam").json()["id"]
    report = client.post(
        "/reports",
        json={"target_type": "comment", "target_id": comment, "reason": "spam"},
        headers=bearer(app, reporter),
    )
    assert report.status_code == 201

    queued: list[str] = []
    params: dict[str, Any] = {"limit": 100}
    while True:  # other tests share the database, so read page by page
        page = client.get("/admin/moderation", params=params, headers=bearer(app, admin))
        assert page.status_code == 200
        queued += [item["target_id"] for item in page.json()["items"]]
        if page.json()["next_cursor"] is None:
            break
        params["cursor"] = page.json()["next_cursor"]
    assert comment in queued

    acted = client.post(
        f"/admin/moderation/{comment}/actions",
        json={"target_type": "comment", "action": "remove", "report_id": report.json()["id"]},
        headers=bearer(app, admin),
    )
    assert acted.status_code == 200, acted.text
    assert listing(client, track).json()["items"] == []
    # Its author still reads the status.
    mine = listing(client, track, bearer(app, fan)).json()["items"]
    assert [c["removed"] for c in mine] == [True]
