"""Genre and BPM browse and uploader corrections against Postgres (#23, D-055).

One scratch database for the module, migrated and seeded with bulk tracks; each test adds its
own tracks under a fresh uploader and finds them by id, so the seed's rows do not disturb it.
"""

import os
from collections.abc import Iterator
from dataclasses import dataclass
from typing import Any
from uuid import UUID

import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text

from tests.conftest import bearer, make_client, make_settings
from tests.database import alembic_config, needs_database, scratch_database
from tests.integration.test_search import add_track, new_user
from watify.analysis.base import TOP_LEVEL_GENRES
from watify.api import create_app
from watify.seed import BULK_GENRES, seed

pytestmark = needs_database

BULK_TRACKS = 300


@dataclass(frozen=True)
class World:
    db: Engine
    app: FastAPI
    client: TestClient


@pytest.fixture(scope="module")
def world() -> Iterator[World]:
    if "TEST_DATABASE_URL" not in os.environ:
        pytest.skip("needs TEST_DATABASE_URL (Postgres + pgvector)")
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        engine = create_engine(url)
        with engine.begin() as connection:
            seed(connection, extra_tracks=BULK_TRACKS)
        app = create_app(make_settings(database_url=url))
        with make_client(app, raise_server_exceptions=False) as client:
            yield World(engine, app, client)
        engine.dispose()


def put(world: World, owner: UUID, track: UUID, body: dict[str, Any]) -> Any:
    return world.client.put(
        f"/tracks/{track}/overrides", json=body, headers=bearer(world.app, owner)
    )


def browse_ids(world: World, **params: Any) -> list[UUID]:
    found: list[UUID] = []
    cursor = None
    while True:
        query = params | ({"cursor": cursor} if cursor else {}) | {"limit": 100}
        response = world.client.get("/tracks", params=query)
        assert response.status_code == 200, response.text
        body = response.json()
        found += [UUID(item["id"]) for item in body["items"]]
        cursor = body["next_cursor"]
        if cursor is None:
            return found


def test_genres_lists_the_15_genres_with_counts_matching_the_data(world: World) -> None:
    world.app.state.genres_cache = None
    body = world.client.get("/genres").json()
    assert [g["genre"] for g in body["genres"]] == list(TOP_LEVEL_GENRES)
    with world.db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT a.top_genre AS genre, a.top_style AS style, count(*) AS n "
                "FROM tracks t JOIN track_analysis a ON a.track_id = t.id "
                "WHERE t.status = 'published' AND t.visibility = 'public' GROUP BY 1, 2"
            )
        ).all()
    expected: dict[str, int] = {}
    styles: dict[tuple[str, str], int] = {}
    for row in rows:
        expected[row.genre] = expected.get(row.genre, 0) + row.n
        if row.style is not None:
            styles[(row.genre, row.style)] = row.n
    for entry in body["genres"]:
        assert entry["track_count"] == expected.get(entry["genre"], 0)
        assert {s["style"]: s["track_count"] for s in entry["styles"]} == {
            style: n for (genre, style), n in styles.items() if genre == entry["genre"]
        }
    assert set(BULK_GENRES) <= {g for g, n in expected.items() if n}


def test_tracks_filter_by_genre_style_and_bpm_range(world: World) -> None:
    owner = new_user(world.db, "Browse Filter")
    inside = add_track(world.db, owner, "Browse A", genre="Jazz", style="Bebop", bpm=100.0)
    add_track(world.db, owner, "Browse B", genre="Jazz", style="Fusion", bpm=100.0)
    add_track(world.db, owner, "Browse C", genre="Jazz", style="Bebop", bpm=150.0)
    add_track(world.db, owner, "Browse D", genre="Rock", style="Bebop", bpm=100.0)
    add_track(world.db, owner, "Browse E", genre="Jazz", style="Bebop", bpm=100.0, status="draft")
    found = browse_ids(world, genre="jazz", style="BEBOP", bpm_min=90, bpm_max=110)
    assert inside in found
    mine = {t for t in found if world.client.get(f"/tracks/{t}").json()["owner_id"] == str(owner)}
    assert mine == {inside}


def test_tracks_sorted_popular_and_bad_ranges(world: World) -> None:
    owner = new_user(world.db, "Browse Popular")
    low = add_track(world.db, owner, "Pop low", genre="Reggae", style="Dub", bpm=70, plays=1)
    high = add_track(world.db, owner, "Pop high", genre="Reggae", style="Dub", bpm=70, plays=10**6)
    ids = browse_ids(world, genre="Reggae", style="Dub", bpm_min=70, bpm_max=70, sort="popular")
    assert ids.index(high) < ids.index(low)
    assert world.client.get("/tracks", params={"bpm_min": 100, "bpm_max": 90}).status_code == 422
    assert world.client.get("/tracks", params={"sort": "relevance"}).status_code == 422


def test_override_is_shown_instead_of_the_analysis(world: World) -> None:
    owner = new_user(world.db, "Browse Override")
    track = add_track(world.db, owner, "Wrongly tagged", genre="Rock", style="Punk", bpm=170.0)
    response = put(world, owner, track, {"genre": "jazz", "bpm": 85})
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["overrides"] == {"genre": "Jazz", "style": None, "bpm": 85.0, "no_style": False}
    assert body["effective"] == {"genre": "Jazz", "style": "Punk", "bpm": 85.0}
    assert body["analysis"]["top_genre"] == "Rock"
    assert body["analysis"]["bpm"] == 170.0
    assert track in browse_ids(world, genre="Jazz", bpm_min=85, bpm_max=85)
    assert track not in browse_ids(world, genre="Rock", bpm_min=170, bpm_max=170)
    search = world.client.get("/search", params={"q": "wrongly jazz"}).json()
    assert str(track) in [item["id"] for item in search["tracks"]["items"]]


def test_double_half_and_clear(world: World) -> None:
    owner = new_user(world.db, "Browse Octave")
    track = add_track(world.db, owner, "Octave", genre="Electronic", style="House", bpm=64.0)
    assert put(world, owner, track, {"bpm_action": "double"}).json()["effective"]["bpm"] == 128.0
    assert put(world, owner, track, {"bpm_action": "double"}).json()["effective"]["bpm"] == 256.0
    assert put(world, owner, track, {"bpm_action": "half"}).json()["effective"]["bpm"] == 128.0
    again = put(world, owner, track, {"bpm_action": "half"}).json()
    assert again["effective"]["bpm"] == 64.0
    assert again["analysis"]["bpm"] == 64.0
    assert put(world, owner, track, {"bpm": 100, "bpm_action": "half"}).status_code == 422
    assert put(world, owner, track, {"bpm_action": "double", "bpm": None}).status_code == 200
    cleared = put(world, owner, track, {"bpm": None, "genre": None}).json()
    assert cleared["overrides"] is None
    assert cleared["effective"]["bpm"] == 64.0


def test_double_without_a_bpm_and_out_of_range_are_422(world: World) -> None:
    owner = new_user(world.db, "Browse Range")
    bare = add_track(world.db, owner, "No analysis yet")
    assert put(world, owner, bare, {"bpm_action": "double"}).status_code == 422
    fast = add_track(world.db, owner, "Too fast", genre="Electronic", bpm=300.0)
    assert put(world, owner, fast, {"bpm_action": "double"}).status_code == 422
    assert put(world, owner, fast, {"bpm": 0}).status_code == 422
    assert put(world, owner, fast, {"bpm": 401}).status_code == 422
    assert put(world, owner, fast, {"genre": "Polka"}).status_code == 422
    assert put(world, owner, fast, {"style": "   "}).status_code == 422


def test_only_the_owner_corrects(world: World) -> None:
    owner = new_user(world.db, "Browse Owner")
    other = new_user(world.db, "Browse Other")
    track = add_track(world.db, owner, "Mine", genre="Pop", bpm=120.0)
    assert put(world, other, track, {"genre": "Jazz"}).status_code == 404
    assert world.client.put(f"/tracks/{track}/overrides", json={}).status_code == 401
    delete = world.client.delete(f"/tracks/{track}/overrides", headers=bearer(world.app, other))
    assert delete.status_code == 404
    assert put(world, owner, track, {"genre": "Jazz"}).status_code == 200
    delete = world.client.delete(f"/tracks/{track}/overrides", headers=bearer(world.app, owner))
    assert delete.status_code == 204
    assert world.client.get(f"/tracks/{track}").json()["overrides"] is None


def test_correction_clears_the_genres_cache(world: World) -> None:
    owner = new_user(world.db, "Browse Cache")
    track = add_track(world.db, owner, "Cached", genre="Latin", style="Salsa", bpm=100.0)

    def latin() -> int:
        genres = world.client.get("/genres").json()["genres"]
        return int(next(g for g in genres if g["genre"] == "Latin")["track_count"])

    world.app.state.genres_cache = None
    before = latin()
    assert put(world, owner, track, {"genre": "Blues"}).status_code == 200
    assert latin() == before - 1


def style_count(world: World, genre: str, style: str) -> int:
    world.app.state.genres_cache = None
    genres = world.client.get("/genres").json()["genres"]
    styles = next(g for g in genres if g["genre"] == genre)["styles"]
    return int(next((s["track_count"] for s in styles if s["style"] == style), 0))


def test_no_style_hides_the_analysed_style(world: World) -> None:
    owner = new_user(world.db, "Browse No Style")
    track = add_track(world.db, owner, "Not K-pop", genre="Pop", style="NoStyle K-pop", bpm=110.0)
    assert track in browse_ids(world, genre="Pop", style="NoStyle K-pop")
    before = style_count(world, "Pop", "NoStyle K-pop")

    response = put(world, owner, track, {"no_style": True})
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["overrides"] == {"genre": None, "style": None, "bpm": None, "no_style": True}
    assert body["effective"] == {"genre": "Pop", "style": None, "bpm": 110.0}
    assert body["analysis"]["top_style"] == "NoStyle K-pop"
    assert world.client.get(f"/tracks/{track}").json()["effective"]["style"] is None
    assert track not in browse_ids(world, genre="Pop", style="NoStyle K-pop")
    assert track in browse_ids(world, genre="Pop", bpm_min=110, bpm_max=110)
    assert style_count(world, "Pop", "NoStyle K-pop") == before - 1
    search = world.client.get("/search", params={"q": "Not K-pop", "style": "NoStyle K-pop"})
    assert str(track) not in [item["id"] for item in search.json()["tracks"]["items"]]

    # Other fields leave it as it is; a style string or null takes it back.
    kept = put(world, owner, track, {"bpm": 120}).json()
    assert kept["overrides"]["no_style"] is True
    assert kept["effective"]["style"] is None
    house = put(world, owner, track, {"style": "House"}).json()
    assert house["overrides"]["no_style"] is False
    assert house["effective"]["style"] == "House"
    assert put(world, owner, track, {"no_style": True}).json()["effective"]["style"] is None
    back = put(world, owner, track, {"style": None, "bpm": None}).json()
    assert back["overrides"] is None
    assert back["effective"]["style"] == "NoStyle K-pop"
    assert put(world, owner, track, {"no_style": True}).json()["effective"]["style"] is None
    assert put(world, owner, track, {"no_style": False}).json()["overrides"] is None


def test_no_style_with_a_style_or_by_another_user_is_refused(world: World) -> None:
    owner = new_user(world.db, "Browse No Style Owner")
    other = new_user(world.db, "Browse No Style Other")
    track = add_track(world.db, owner, "Styled", genre="Pop", style="NoStyle Ballad", bpm=90.0)
    assert put(world, owner, track, {"no_style": True, "style": "House"}).status_code == 422
    assert put(world, other, track, {"no_style": True}).status_code == 404
    assert world.client.get(f"/tracks/{track}").json()["overrides"] is None
    assert put(world, owner, track, {"no_style": True, "style": None}).status_code == 200
    delete = world.client.delete(f"/tracks/{track}/overrides", headers=bearer(world.app, owner))
    assert delete.status_code == 204
    after = world.client.get(f"/tracks/{track}").json()
    assert after["overrides"] is None
    assert after["effective"]["style"] == "NoStyle Ballad"
    assert track in browse_ids(world, genre="Pop", style="NoStyle Ballad")


def test_bpm_buckets_count_the_effective_bpm(world: World) -> None:
    owner = new_user(world.db, "Browse Buckets")
    add_track(world.db, owner, "B1", genre="Funk / Soul", style="Bucket Style", bpm=79.9)
    add_track(world.db, owner, "B2", genre="Funk / Soul", style="Bucket Style", bpm=80.0)
    add_track(world.db, owner, "B3", genre="Funk / Soul", style="Bucket Style", bpm=99.9)
    add_track(world.db, owner, "B4", genre="Funk / Soul", style="Bucket Style", bpm=100.0)
    add_track(world.db, owner, "B5", genre="Funk / Soul", style="Bucket Style", bpm=200.0)
    moved = add_track(world.db, owner, "B6", genre="Funk / Soul", style="Bucket Style", bpm=90.0)
    put(world, owner, moved, {"bpm": 130})
    body = world.client.get(
        "/bpm-buckets", params={"genre": "Funk / Soul", "style": "Bucket Style"}
    )
    counts = {b["label"]: b["track_count"] for b in body.json()["buckets"]}
    assert counts == {
        "Under 80": 1,
        "80-99": 2,
        "100-119": 1,
        "120-139": 1,
        "140-159": 0,
        "160+": 1,
    }
    for bucket in body.json()["buckets"]:
        params: dict[str, Any] = {"genre": "Funk / Soul", "style": "Bucket Style"}
        params |= {k: bucket[k] for k in ("bpm_min", "bpm_max") if bucket[k] is not None}
        assert len(browse_ids(world, **params)) == bucket["track_count"]
