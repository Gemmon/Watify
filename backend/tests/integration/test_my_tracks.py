"""The signed-in owner's uploads, including tracks that cannot appear on a profile."""

from datetime import UTC, datetime, timedelta

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine

from tests.conftest import bearer, create_user, make_settings, make_track, set_row
from tests.database import needs_database
from watify.api.pagination import encode_cursor
from watify.domain.tracks import TrackStatus
from watify.settings import Settings

pytestmark = needs_database


@pytest.fixture
def settings(migrated_database_url: str) -> Settings:
    return make_settings(database_url=migrated_database_url)


def test_lists_the_owners_retained_tracks_in_every_state(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner = create_user(db)
    other = create_user(db)
    headers = bearer(app, owner)
    reasons = {
        TrackStatus.REJECTED: "not_audio",
        TrackStatus.FAILED: "processing_error",
        TrackStatus.HELD_FOR_REVIEW: "duplicate",
    }
    ids = {
        status: make_track(db, owner, status=status, visibility="private") for status in TrackStatus
    }
    for status, reason in reasons.items():
        set_row(
            db,
            "UPDATE tracks SET status_reason = :reason WHERE id = :id",
            id=ids[status],
            reason=reason,
        )
    set_row(
        db,
        "INSERT INTO moderation_actions (target_type, target_id, action, note) "
        "VALUES ('track', :id, 'warn', 'Internal moderator note')",
        id=ids[TrackStatus.HELD_FOR_REVIEW],
    )
    deleted = make_track(db, owner, status="draft")
    set_row(db, "DELETE FROM tracks WHERE id = :id", id=deleted)
    unrelated = make_track(db, other)

    response = client.get("/me/tracks", headers=headers)
    assert response.status_code == 200, response.text
    items = response.json()["items"]
    assert {item["id"] for item in items} == {str(track_id) for track_id in ids.values()}
    assert str(deleted) not in response.text
    assert "Internal moderator note" not in response.text
    for status, reason in reasons.items():
        filtered = client.get("/me/tracks", headers=headers, params={"status": status})
        assert filtered.status_code == 200, filtered.text
        [item] = filtered.json()["items"]
        assert (item["id"], item["status"], item["status_reason"]) == (
            str(ids[status]),
            status.value,
            reason,
        )

    response = client.get("/me/tracks", headers=bearer(app, other))
    assert response.status_code == 200, response.text
    assert [item["id"] for item in response.json()["items"]] == [str(unrelated)]
    assert client.get("/me/tracks").status_code == 401


def test_keyset_orders_newest_first_and_breaks_ties_by_id(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner = create_user(db)
    headers = bearer(app, owner)
    older, *tied = [make_track(db, owner, status="ready") for _ in range(3)]
    now = datetime.now(UTC)
    for track_id in tied:
        set_row(db, "UPDATE tracks SET created_at = :at WHERE id = :id", id=track_id, at=now)
    set_row(
        db,
        "UPDATE tracks SET created_at = :at WHERE id = :id",
        id=older,
        at=now - timedelta(days=1),
    )
    make_track(db, owner, status="draft")

    cursor = None
    for index, expected in enumerate([*sorted(tied, reverse=True), older]):
        response = client.get(
            "/me/tracks",
            headers=headers,
            params={"limit": 1, "status": "ready", **({"cursor": cursor} if cursor else {})},
        )
        assert response.status_code == 200, response.text
        page = response.json()
        assert [item["id"] for item in page["items"]] == [str(expected)]
        cursor = page["next_cursor"]
        assert (cursor is None) == (index == 2)

    for invalid in ("garbage", encode_cursor((now.replace(tzinfo=None), older))):
        assert (
            client.get("/me/tracks", headers=headers, params={"cursor": invalid}).status_code == 400
        )
    assert (
        client.get("/me/tracks", headers=headers, params={"status": "deleted"}).status_code == 422
    )
