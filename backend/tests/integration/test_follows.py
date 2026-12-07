"""Follows, follower lists and the new-uploads feed against Postgres (#20, D-053)."""

from collections.abc import Iterator
from typing import Any
from uuid import UUID

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine

from tests.conftest import (
    bearer,
    block,
    create_user,
    make_client,
    make_settings,
    make_track,
    set_row,
)
from tests.database import needs_database
from watify.api import create_app

pytestmark = needs_database


@pytest.fixture
def api(migrated_database_url: str) -> Iterator[tuple[FastAPI, TestClient]]:
    app = create_app(make_settings(database_url=migrated_database_url))
    with make_client(app, raise_server_exceptions=False) as client:
        yield app, client


def publish_at(db: Engine, owner: UUID, minutes_ago: int) -> UUID:
    track = make_track(db, owner)
    set_row(
        db,
        "UPDATE tracks SET published_at = now() - make_interval(mins => :m) WHERE id = :id",
        m=minutes_ago,
        id=track,
    )
    return track


def ids(response: Any) -> list[str]:
    assert response.status_code == 200, response.text
    return [item["id"] for item in response.json()["items"]]


def test_follow_unfollow_and_lists(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    star, fan_a, fan_b = create_user(db), create_user(db), create_user(db)
    a, b = bearer(app, fan_a), bearer(app, fan_b)

    assert client.put(f"/users/{star}/follow", headers=a).status_code == 204
    assert client.put(f"/users/{star}/follow", headers=a).status_code == 204  # idempotent
    assert client.put(f"/users/{star}/follow", headers=b).status_code == 204

    # Newest follow first; the lists are readable signed out.
    assert ids(client.get(f"/users/{star}/followers")) == [str(fan_b), str(fan_a)]
    assert ids(client.get(f"/users/{fan_a}/following")) == [str(star)]
    assert ids(client.get(f"/users/{star}/following")) == []

    page = client.get(f"/users/{star}/followers?limit=1").json()
    assert [i["id"] for i in page["items"]] == [str(fan_b)]
    rest = client.get(f"/users/{star}/followers?limit=1&cursor={page['next_cursor']}").json()
    assert [i["id"] for i in rest["items"]] == [str(fan_a)]
    assert rest["next_cursor"] is None

    assert client.delete(f"/users/{star}/follow", headers=a).status_code == 204
    assert client.delete(f"/users/{star}/follow", headers=a).status_code == 204  # idempotent
    assert ids(client.get(f"/users/{star}/followers")) == [str(fan_b)]


def test_follow_rules(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    me, other = create_user(db), create_user(db)
    headers = bearer(app, me)

    assert client.put(f"/users/{me}/follow", headers=headers).status_code == 422
    assert client.put(f"/users/{UUID(int=1)}/follow", headers=headers).status_code == 404
    assert client.put(f"/users/{other}/follow").status_code == 401
    assert client.delete(f"/users/{other}/follow").status_code == 401
    assert client.get("/me/feed").status_code == 401
    assert client.get(f"/users/{UUID(int=1)}/followers").status_code == 404

    set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=other)
    assert client.put(f"/users/{other}/follow", headers=headers).status_code == 404


def test_blocks_hide_and_end_follows(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    me, friend, enemy = create_user(db), create_user(db), create_user(db)
    mine = bearer(app, me)
    for user in (friend, enemy):
        assert client.put(f"/users/{user}/follow", headers=mine).status_code == 204
        assert client.put(f"/users/{me}/follow", headers=bearer(app, user)).status_code == 204
    publish_at(db, enemy, 1)

    # The caller blocks: follows end both ways, the list and the feed lose the user.
    assert client.put(f"/users/{enemy}/block", headers=mine).status_code == 204
    assert ids(client.get(f"/users/{me}/following", headers=mine)) == [str(friend)]
    assert ids(client.get(f"/users/{me}/followers", headers=mine)) == [str(friend)]
    assert ids(client.get("/me/feed", headers=mine)) == []
    # Blocked either way, the profile is gone and cannot be followed.
    assert client.put(f"/users/{enemy}/follow", headers=mine).status_code == 404
    assert client.put(f"/users/{me}/follow", headers=bearer(app, enemy)).status_code == 404
    assert client.get(f"/users/{me}/followers", headers=bearer(app, enemy)).status_code == 404

    # A block row without the cleanup (older data) is still hidden by the reads.
    set_row(db, "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b)", a=me, b=enemy)
    set_row(db, "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b)", a=enemy, b=me)
    assert ids(client.get(f"/users/{me}/following", headers=mine)) == [str(friend)]
    assert ids(client.get(f"/users/{me}/followers", headers=mine)) == [str(friend)]
    assert ids(client.get("/me/feed", headers=mine)) == []

    # Someone else's list hides users who blocked or are blocked by the viewer.
    third = create_user(db)
    block(db, third, friend)
    assert friend not in ids(client.get(f"/users/{me}/followers", headers=bearer(app, third)))


def test_feed_newest_first_with_keyset(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    me, a, b, stranger = (create_user(db) for _ in range(4))
    mine = bearer(app, me)
    for user in (a, b):
        assert client.put(f"/users/{user}/follow", headers=mine).status_code == 204

    oldest = publish_at(db, a, 50)
    middle = publish_at(db, b, 30)
    newest = publish_at(db, a, 10)
    publish_at(db, stranger, 1)  # not followed
    make_track(db, a, status="ready")  # not published
    make_track(db, a, visibility="private")  # private
    removed = publish_at(db, b, 5)
    set_row(db, "UPDATE tracks SET status = 'removed' WHERE id = :id", id=removed)
    expected = [str(newest), str(middle), str(oldest)]

    assert ids(client.get("/me/feed", headers=mine)) == expected

    seen: list[str] = []
    cursor = ""
    for _ in range(5):
        body = client.get(f"/me/feed?limit=2{cursor}", headers=mine).json()
        seen += [item["id"] for item in body["items"]]
        if body["next_cursor"] is None:
            break
        cursor = f"&cursor={body['next_cursor']}"
    assert seen == expected

    # Unfollowing removes that user's tracks; a banned followee's tracks are hidden.
    assert client.delete(f"/users/{a}/follow", headers=mine).status_code == 204
    assert ids(client.get("/me/feed", headers=mine)) == [str(middle)]
    set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=b)
    assert ids(client.get("/me/feed", headers=mine)) == []


def test_profile_and_uploads(api: tuple[FastAPI, TestClient], db: Engine) -> None:
    app, client = api
    star, fan, other = create_user(db), create_user(db), create_user(db)
    older = publish_at(db, star, 30)
    newer = publish_at(db, star, 10)
    publish_at(db, other, 5)
    make_track(db, star, status="ready")  # not published
    make_track(db, star, visibility="private")
    assert client.put(f"/users/{star}/follow", headers=bearer(app, fan)).status_code == 204

    signed_out = client.get(f"/users/{star}")
    assert signed_out.status_code == 200, signed_out.text
    assert signed_out.json() == {
        "id": str(star),
        "display_name": "Test user",
        "followers": 1,
        "following": 0,
        "followed_by_me": False,
    }
    assert client.get(f"/users/{star}", headers=bearer(app, fan)).json()["followed_by_me"] is True
    assert (
        client.get(f"/users/{star}", headers=bearer(app, other)).json()["followed_by_me"] is False
    )

    assert ids(client.get(f"/users/{star}/tracks")) == [str(newer), str(older)]
    page = client.get(f"/users/{star}/tracks?limit=1").json()
    assert [i["id"] for i in page["items"]] == [str(newer)]
    rest = client.get(f"/users/{star}/tracks?limit=1&cursor={page['next_cursor']}").json()
    assert [i["id"] for i in rest["items"]] == [str(older)]

    assert client.get(f"/users/{UUID(int=1)}").status_code == 404
    assert client.get(f"/users/{UUID(int=1)}/tracks").status_code == 404
    block(db, fan, star)
    assert client.get(f"/users/{star}", headers=bearer(app, fan)).status_code == 404
    assert client.get(f"/users/{star}/tracks", headers=bearer(app, fan)).status_code == 404
