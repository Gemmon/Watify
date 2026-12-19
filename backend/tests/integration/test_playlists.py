"""Playlists through the API against Postgres (#19, D-052)."""

from collections.abc import Iterator
from typing import Any
from uuid import UUID

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text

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
def app(migrated_database_url: str) -> FastAPI:
    return create_app(make_settings(database_url=migrated_database_url))


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app, raise_server_exceptions=False) as test_client:
        yield test_client


def make(client: TestClient, headers: dict[str, str], **body: Any) -> dict[str, Any]:
    response = client.post("/playlists", json={"title": "Mix", **body}, headers=headers)
    assert response.status_code == 201, response.text
    created: dict[str, Any] = response.json()
    return created


def add(client: TestClient, headers: dict[str, str], playlist: str, track: UUID) -> Any:
    return client.post(
        f"/playlists/{playlist}/tracks", json={"track_id": str(track)}, headers=headers
    )


def stored(db: Engine, playlist: str) -> list[tuple[int, UUID]]:
    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT position, track_id FROM playlist_tracks "
                "WHERE playlist_id = :id ORDER BY position"
            ),
            {"id": playlist},
        )
        return [(row.position, row.track_id) for row in rows]


def listed(client: TestClient, headers: dict[str, str], playlist: str) -> list[UUID]:
    response = client.get(f"/playlists/{playlist}/tracks", headers=headers)
    assert response.status_code == 200, response.text
    return [UUID(item["track"]["id"]) for item in response.json()["items"]]


def test_create_rename_delete(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner, other = create_user(db), create_user(db)
    headers = bearer(app, owner)
    playlist = make(client, headers)
    assert playlist["title"] == "Mix"
    assert playlist["visibility"] == "public"
    assert playlist["owner_id"] == str(owner)
    assert playlist["track_count"] == 0

    renamed = client.patch(
        f"/playlists/{playlist['id']}",
        json={"title": "  Night  ", "visibility": "private"},
        headers=headers,
    )
    assert renamed.status_code == 200, renamed.text
    assert renamed.json()["title"] == "Night"
    assert renamed.json()["visibility"] == "private"
    # A partial update keeps the other field.
    only_title = client.patch(
        f"/playlists/{playlist['id']}", json={"title": "Day"}, headers=headers
    )
    assert only_title.json()["visibility"] == "private"

    for bad in ({"title": ""}, {"title": "   "}, {"title": "x" * 101}, {"visibility": "secret"}):
        assert (
            client.patch(f"/playlists/{playlist['id']}", json=bad, headers=headers).status_code
            == 422
        )
    assert client.post("/playlists", json={"title": ""}, headers=headers).status_code == 422

    # Someone else's playlist is 404 for changes, never 403.
    other_headers = bearer(app, other)
    assert (
        client.patch(
            f"/playlists/{playlist['id']}", json={"title": "Mine"}, headers=other_headers
        ).status_code
        == 404
    )
    assert client.delete(f"/playlists/{playlist['id']}", headers=other_headers).status_code == 404

    track = make_track(db, owner)
    assert add(client, headers, playlist["id"], track).status_code == 201
    assert client.delete(f"/playlists/{playlist['id']}", headers=headers).status_code == 204
    assert client.get(f"/playlists/{playlist['id']}", headers=headers).status_code == 404
    assert stored(db, playlist["id"]) == []
    assert client.delete(f"/playlists/{playlist['id']}", headers=headers).status_code == 404


def test_signed_out_and_terms(app: FastAPI, client: TestClient, db: Engine) -> None:
    assert client.post("/playlists", json={"title": "Mix"}).status_code == 401
    assert client.get("/me/playlists").status_code == 401
    no_terms = create_user(db, accept_terms=False)
    response = client.post("/playlists", json={"title": "Mix"}, headers=bearer(app, no_terms))
    assert response.status_code == 403
    assert response.json()["type"].endswith("terms-not-accepted")
    assert client.get("/me/playlists", headers=bearer(app, no_terms)).status_code == 200


def test_add_remove_and_reorder_keep_positions_contiguous(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner = create_user(db)
    headers = bearer(app, owner)
    playlist = make(client, headers)["id"]
    tracks = [make_track(db, owner) for _ in range(5)]
    for index, track in enumerate(tracks):
        response = add(client, headers, playlist, track)
        assert response.status_code == 201
        assert response.json() == {"position": index}
    # The same track may repeat.
    assert add(client, headers, playlist, tracks[0]).json() == {"position": 5}
    assert client.get(f"/playlists/{playlist}", headers=headers).json()["track_count"] == 6
    assert client.delete(f"/playlists/{playlist}/tracks/5", headers=headers).status_code == 204

    def order() -> list[UUID]:
        rows = stored(db, playlist)
        assert [position for position, _ in rows] == list(range(len(rows)))
        return [track for _, track in rows]

    assert order() == tracks

    def reorder(from_: int, to: int) -> int:
        return client.post(
            f"/playlists/{playlist}/reorder", json={"from": from_, "to": to}, headers=headers
        ).status_code

    assert reorder(0, 3) == 204
    assert order() == [tracks[1], tracks[2], tracks[3], tracks[0], tracks[4]]
    assert reorder(4, 1) == 204
    assert order() == [tracks[1], tracks[4], tracks[2], tracks[3], tracks[0]]
    assert reorder(2, 2) == 204
    assert order() == [tracks[1], tracks[4], tracks[2], tracks[3], tracks[0]]
    assert reorder(0, 5) == 422
    assert reorder(5, 0) == 422
    assert (
        client.post(
            f"/playlists/{playlist}/reorder", json={"from": -1, "to": 0}, headers=headers
        ).status_code
        == 422
    )
    assert order() == [tracks[1], tracks[4], tracks[2], tracks[3], tracks[0]]

    assert listed(client, headers, playlist) == order()

    # Removing the middle entry closes the gap; a position past the end is 404.
    assert client.delete(f"/playlists/{playlist}/tracks/2", headers=headers).status_code == 204
    assert order() == [tracks[1], tracks[4], tracks[3], tracks[0]]
    assert client.delete(f"/playlists/{playlist}/tracks/4", headers=headers).status_code == 404
    assert client.delete(f"/playlists/{playlist}/tracks/0", headers=headers).status_code == 204
    assert order() == [tracks[4], tracks[3], tracks[0]]
    assert client.delete(f"/playlists/{playlist}/tracks/2", headers=headers).status_code == 204
    assert order() == [tracks[4], tracks[3]]


def test_listing_pages_by_position(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner = create_user(db)
    headers = bearer(app, owner)
    playlist = make(client, headers)["id"]
    tracks = [make_track(db, owner) for _ in range(5)]
    for track in tracks:
        add(client, headers, playlist, track)
    first = client.get(f"/playlists/{playlist}/tracks", params={"limit": 2}, headers=headers).json()
    second = client.get(
        f"/playlists/{playlist}/tracks",
        params={"limit": 2, "cursor": first["next_cursor"]},
        headers=headers,
    ).json()
    last = client.get(
        f"/playlists/{playlist}/tracks",
        params={"limit": 2, "cursor": second["next_cursor"]},
        headers=headers,
    ).json()
    seen = [UUID(i["track"]["id"]) for page in (first, second, last) for i in page["items"]]
    assert seen == tracks
    assert [i["position"] for i in last["items"]] == [4]
    assert last["next_cursor"] is None
    bad = client.get(f"/playlists/{playlist}/tracks", params={"cursor": "nope"}, headers=headers)
    assert bad.status_code == 400


def test_adding_needs_a_track_the_owner_may_see(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, other = create_user(db), create_user(db)
    headers = bearer(app, owner)
    playlist = make(client, headers)["id"]
    own_private = make_track(db, owner, visibility="private")
    assert add(client, headers, playlist, own_private).status_code == 201
    assert (
        add(client, headers, playlist, make_track(db, other, visibility="private")).status_code
        == 404
    )
    assert add(client, headers, playlist, make_track(db, other, status="ready")).status_code == 404
    blocked = make_track(db, other)
    block(db, other, owner)
    assert add(client, headers, playlist, blocked).status_code == 404
    assert (
        client.post(
            f"/playlists/{playlist}/tracks", json={"track_id": "nope"}, headers=headers
        ).status_code
        == 422
    )
    # Someone else's playlist: 404 and nothing stored.
    foreign = add(client, bearer(app, other), playlist, make_track(db, other))
    assert foreign.status_code == 404
    assert len(stored(db, playlist)) == 1


def test_a_track_that_becomes_hidden_leaves_the_listing_not_the_positions(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, artist = create_user(db), create_user(db)
    headers = bearer(app, owner)
    playlist = make(client, headers)["id"]
    first, hidden, last = make_track(db, artist), make_track(db, artist), make_track(db, artist)
    for track in (first, hidden, last):
        add(client, headers, playlist, track)
    set_row(db, "UPDATE tracks SET visibility = 'private' WHERE id = :id", id=hidden)
    assert listed(client, headers, playlist) == [first, last]
    assert [p for p, _ in stored(db, playlist)] == [0, 1, 2]


def ids(response: Any) -> list[str]:
    return [item["id"] for item in response.json()["items"]]


def test_public_and_private_visibility(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner, viewer = create_user(db), create_user(db)
    owner_headers, viewer_headers = bearer(app, owner), bearer(app, viewer)
    public = make(client, owner_headers, title="Open")["id"]
    private = make(client, owner_headers, title="Closed", visibility="private")["id"]
    track = make_track(db, owner)
    add(client, owner_headers, public, track)
    add(client, owner_headers, private, track)

    for headers in ({}, viewer_headers):
        assert client.get(f"/playlists/{public}", headers=headers).status_code == 200
        assert listed(client, headers, public) == [track]
        assert client.get(f"/playlists/{private}", headers=headers).status_code == 404
        assert client.get(f"/playlists/{private}/tracks", headers=headers).status_code == 404
    assert client.get(f"/playlists/{private}", headers=owner_headers).status_code == 200

    assert ids(client.get(f"/users/{owner}/playlists", headers=viewer_headers)) == [public]
    assert ids(client.get(f"/users/{owner}/playlists")) == [public]
    assert ids(client.get("/me/playlists", headers=owner_headers)) == [private, public]
    assert ids(client.get(f"/users/{owner}/playlists", headers=owner_headers)) == [private, public]

    # Made private again, it disappears for the viewer.
    client.patch(f"/playlists/{public}", json={"visibility": "private"}, headers=owner_headers)
    assert client.get(f"/playlists/{public}", headers=viewer_headers).status_code == 404

    page = client.get("/me/playlists", params={"limit": 1}, headers=owner_headers).json()
    assert len(page["items"]) == 1 and page["next_cursor"]
    rest = client.get(
        "/me/playlists", params={"limit": 1, "cursor": page["next_cursor"]}, headers=owner_headers
    ).json()
    assert len(rest["items"]) == 1 and rest["next_cursor"] is None


def test_blocked_users_do_not_see_each_others_playlists(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, blocker, blocked = create_user(db), create_user(db), create_user(db)
    playlist = make(client, bearer(app, owner))["id"]
    block(db, blocker, owner)
    block(db, owner, blocked)
    for user in (blocker, blocked):
        headers = bearer(app, user)
        assert client.get(f"/playlists/{playlist}", headers=headers).status_code == 404
        assert client.get(f"/playlists/{playlist}/tracks", headers=headers).status_code == 404
        listing = client.get(f"/users/{owner}/playlists", headers=headers)
        assert listing.json()["items"] == []
    # Both directions: the blocker's own playlist is hidden from the owner too.
    theirs = make(client, bearer(app, blocker))["id"]
    assert client.get(f"/playlists/{theirs}", headers=bearer(app, owner)).status_code == 404


def test_a_removed_playlist_is_hidden_and_frozen(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, viewer = create_user(db), create_user(db)
    headers = bearer(app, owner)
    playlist = make(client, headers)["id"]
    set_row(db, "UPDATE playlists SET removed_at = now() WHERE id = :id", id=playlist)
    assert client.get(f"/playlists/{playlist}", headers=bearer(app, viewer)).status_code == 404
    seen = client.get(f"/playlists/{playlist}", headers=headers)
    assert seen.status_code == 200 and seen.json()["removed"] is True
    track = make_track(db, owner)
    assert add(client, headers, playlist, track).status_code == 403
    assert (
        client.patch(f"/playlists/{playlist}", json={"title": "x"}, headers=headers).status_code
        == 403
    )
    assert client.delete(f"/playlists/{playlist}", headers=headers).status_code == 403


def test_public_playlists_can_be_reported(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner, reporter = create_user(db), create_user(db)
    public = make(client, bearer(app, owner))["id"]
    private = make(client, bearer(app, owner), visibility="private")["id"]
    for playlist, expected in ((public, 201), (private, 404)):
        response = client.post(
            "/reports",
            json={"target_type": "playlist", "target_id": playlist, "reason": "spam"},
            headers=bearer(app, reporter),
        )
        assert response.status_code == expected, response.text


def test_a_playlist_holds_at_most_500_tracks(app: FastAPI, client: TestClient, db: Engine) -> None:
    owner = create_user(db)
    headers = bearer(app, owner)
    playlist = make(client, headers)["id"]
    track = make_track(db, owner)
    with db.begin() as connection:
        connection.execute(
            text(
                "INSERT INTO playlist_tracks (playlist_id, position, track_id) "
                "SELECT :p, g, :t FROM generate_series(0, 499) g"
            ),
            {"p": playlist, "t": track},
        )
    assert add(client, headers, playlist, track).status_code == 409


def test_an_unlisted_playlist_opens_by_link_and_is_listed_nowhere(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, viewer, blocked = create_user(db), create_user(db), create_user(db)
    owner_headers = bearer(app, owner)
    playlist = make(client, owner_headers, title="Link only", visibility="unlisted")
    assert playlist["visibility"] == "unlisted"
    track = make_track(db, owner)
    add(client, owner_headers, playlist["id"], track)

    # Anyone with the link opens it, signed in or not.
    for headers in ({}, bearer(app, viewer)):
        seen = client.get(f"/playlists/{playlist['id']}", headers=headers)
        assert seen.status_code == 200 and seen.json()["visibility"] == "unlisted"
        assert listed(client, headers, playlist["id"]) == [track]
        # Not on the owner's profile.
        assert ids(client.get(f"/users/{owner}/playlists", headers=headers)) == []
    assert ids(client.get("/me/playlists", headers=owner_headers)) == [playlist["id"]]
    assert ids(client.get(f"/users/{owner}/playlists", headers=owner_headers)) == [playlist["id"]]

    # Blocks still hide it, and it can be reported like a public one.
    block(db, owner, blocked)
    assert (
        client.get(f"/playlists/{playlist['id']}", headers=bearer(app, blocked)).status_code == 404
    )
    report = client.post(
        "/reports",
        json={"target_type": "playlist", "target_id": playlist["id"], "reason": "spam"},
        headers=bearer(app, viewer),
    )
    assert report.status_code == 201, report.text

    # Made private, the link stops working; tracks still refuse `unlisted`.
    client.patch(
        f"/playlists/{playlist['id']}", json={"visibility": "private"}, headers=owner_headers
    )
    assert (
        client.get(f"/playlists/{playlist['id']}", headers=bearer(app, viewer)).status_code == 404
    )
    assert (
        client.post(
            "/tracks",
            json={"title": "x", "content_type": "audio/wav", "visibility": "unlisted"},
            headers=owner_headers,
        ).status_code
        == 422
    )


def give_cover(db: Engine, track: UUID) -> None:
    for variant in ("512", "256"):
        set_row(
            db,
            "INSERT INTO track_files (track_id, kind, variant, storage_key) "
            "VALUES (:id, 'cover', :variant, :key)",
            id=track,
            variant=variant,
            key=f"covers/{track}/{variant}.webp",
        )


def test_the_cover_is_the_first_three_tracks_the_caller_may_see(
    app: FastAPI, client: TestClient, db: Engine
) -> None:
    owner, artist, listener = create_user(db), create_user(db), create_user(db)
    headers = bearer(app, owner)
    created = make(client, headers)
    playlist = created["id"]
    assert created["covers"] == []
    empty = make(client, headers)["id"]
    # The first is the owner's private track: on the cover for them, for nobody else.
    private = make_track(db, owner, visibility="private")
    shared = [make_track(db, artist) for _ in range(3)]
    for track in (private, shared[0], shared[1]):
        give_cover(db, track)
    for track in (private, *shared):
        assert add(client, headers, playlist, track).status_code == 201

    def on_cover(url: str, viewer: dict[str, str] | None) -> list[str]:
        body = client.get(url, headers=viewer).json()
        items = body.get("items", [body])
        found = next(item for item in items if item["id"] == playlist)
        return [cover["track_id"] for cover in found["covers"]]

    for_owner = [str(track) for track in (private, *shared[:2])]
    for_others = [str(track) for track in shared]
    assert on_cover(f"/playlists/{playlist}", headers) == for_owner
    assert on_cover("/me/playlists", headers) == for_owner
    for viewer in (bearer(app, listener), None):
        assert on_cover(f"/playlists/{playlist}", viewer) == for_others
        assert on_cover(f"/users/{owner}/playlists", viewer) == for_others
        assert str(private) not in client.get(f"/playlists/{playlist}", headers=viewer).text

    covers = client.get(f"/playlists/{playlist}").json()["covers"]
    assert f"covers/{shared[0]}/512.webp" in covers[0]["cover_512_url"]
    assert f"covers/{shared[0]}/256.webp" in covers[0]["cover_256_url"]
    assert covers[0]["cover_version"]
    # A track without a picture keeps its place, so the client draws its generated art.
    assert covers[2] == {
        "track_id": str(shared[2]),
        "cover_512_url": None,
        "cover_256_url": None,
        "cover_version": None,
    }
    assert client.get(f"/playlists/{empty}").json()["covers"] == []

    # The cover follows the order, also in the answer to a rename.
    moved = client.post(
        f"/playlists/{playlist}/reorder", json={"from": 3, "to": 0}, headers=headers
    )
    assert moved.status_code == 204
    renamed = client.patch(f"/playlists/{playlist}", json={"title": "Day"}, headers=headers)
    assert [cover["track_id"] for cover in renamed.json()["covers"]] == [
        str(shared[2]),
        str(private),
        str(shared[0]),
    ]

    # Someone who blocked the artist sees none of the artist's tracks on it.
    block(db, listener, artist)
    assert on_cover(f"/playlists/{playlist}", bearer(app, listener)) == []
