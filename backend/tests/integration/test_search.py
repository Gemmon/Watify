"""Search against Postgres on seeded data (#22, D-020, D-049).

One scratch database for the module: migrated, then seeded with the seed's bulk tracks (varied
titles, tags, genres, BPMs, uploaders), so every test searches among hundreds of other tracks.
Tests add their own tracks under words no other title uses and look for them by id.
"""

import os
from collections.abc import Iterator
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Any
from uuid import UUID

import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text

from tests.conftest import bearer, block, create_user, make_client, make_settings, set_row
from tests.database import alembic_config, needs_database, scratch_database
from watify.api import create_app
from watify.seed import MODEL_VERSION, seed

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


def new_user(db: Engine, name: str, *, status: str = "active") -> UUID:
    user = create_user(db)
    set_row(
        db,
        "UPDATE users SET display_name = :name, status = :status WHERE id = :id",
        name=name,
        status=status,
        id=user,
    )
    return user


def add_track(
    db: Engine,
    owner: UUID,
    title: str,
    *,
    tags: tuple[str, ...] = (),
    status: str = "published",
    visibility: str = "public",
    genre: str | None = None,
    style: str | None = None,
    bpm: float | None = None,
    key: str | None = None,
    scale: str | None = None,
    override: dict[str, Any] | None = None,
    plays: int | None = None,
    published_at: datetime | None = None,
) -> UUID:
    """A track row with an analysis of the active version (when any analysis field is given),
    an override row, play count and search document, as the write paths would leave them."""
    with db.begin() as connection:
        track_id: UUID = connection.execute(
            text(
                "INSERT INTO tracks (owner_id, title, tags, status, visibility, published_at) "
                "VALUES (:owner, :title, :tags, :status, :visibility, :published_at) RETURNING id"
            ),
            {
                "owner": owner,
                "title": title,
                "tags": list(tags),
                "status": status,
                "visibility": visibility,
                "published_at": published_at or datetime.now(UTC),
            },
        ).scalar_one()
        if any(value is not None for value in (genre, style, bpm, key, scale)):
            connection.execute(
                text(
                    "INSERT INTO track_analysis (track_id, analyzer, model_id, model_version, "
                    "bpm, key, scale, top_genre, top_style) "
                    "VALUES (:track, 'test', 'test', :mv, :bpm, :key, :scale, :genre, :style)"
                ),
                {
                    "track": track_id,
                    "mv": MODEL_VERSION,
                    "bpm": bpm,
                    "key": key,
                    "scale": scale,
                    "genre": genre,
                    "style": style,
                },
            )
        if override:
            connection.execute(
                text(
                    "INSERT INTO track_overrides (track_id, genre, style, bpm) "
                    "VALUES (:track, :genre, :style, :bpm)"
                ),
                {"track": track_id} | {"genre": None, "style": None, "bpm": None} | override,
            )
        if plays is not None:
            connection.execute(
                text("INSERT INTO track_stats (track_id, play_count) VALUES (:track, :plays)"),
                {"track": track_id, "plays": plays},
            )
        connection.execute(
            text("SELECT refresh_search_document(CAST(:ids AS uuid[]), :mv)"),
            {"ids": [track_id], "mv": MODEL_VERSION},
        )
    return track_id


def search(world: World, viewer: UUID | None = None, /, **params: Any) -> dict[str, Any]:
    headers = bearer(world.app, viewer) if viewer else {}
    response = world.client.get("/search", params=params, headers=headers)
    assert response.status_code == 200, response.text
    body: dict[str, Any] = response.json()
    return body


def ids_of(body: dict[str, Any]) -> list[UUID]:
    return [UUID(item["id"]) for item in body["tracks"]["items"]]


def all_ids(world: World, viewer: UUID | None = None, /, **params: Any) -> list[UUID]:
    """Every track of a search, following the cursor to the end."""
    found: list[UUID] = []
    cursor: str | None = None
    for _ in range(200):
        page_params = {**params, "limit": 100} | ({"cursor": cursor} if cursor else {})
        body = search(world, viewer, **page_params)
        found += ids_of(body)
        cursor = body["tracks"]["next_cursor"]
        if cursor is None:
            return found
    raise AssertionError("the cursor never ended")


def first_page(world: World, viewer: UUID | None = None, /, **params: Any) -> set[UUID]:
    return set(ids_of(search(world, viewer, limit=100, **params)))


def user_names(body: dict[str, Any]) -> list[str]:
    return [user["display_name"] for user in body["users"]]


# --- finding things -----------------------------------------------------------------------


def test_finds_tracks_by_title_artist_and_tag(world: World) -> None:
    db = world.db
    plain = new_user(db, "Plain Owner")
    by_title = add_track(db, plain, "Quixotic Sunrise")
    by_tag = add_track(db, plain, "Untitled", tags=("wobblecore", "late"))
    by_genre = add_track(db, plain, "Another One", genre="Zydeco", style="Cajun")
    band = new_user(db, "Zanzibar Quartet")
    by_artist = add_track(db, band, "Plain Title")

    assert by_title in first_page(world, q="quixotic")
    assert by_title in first_page(world, q="Quixotic Sunrise")
    assert by_tag in first_page(world, q="wobblecore")
    assert by_genre in first_page(world, q="zydeco")
    assert by_genre in first_page(world, q="cajun")
    body = search(world, q="zanzibar", limit=100)
    assert by_artist in ids_of(body)
    assert "Zanzibar Quartet" in user_names(body)
    assert by_title not in ids_of(body)


def test_search_documents_use_the_effective_genre(world: World) -> None:
    owner = new_user(world.db, "Genre Owner")
    track = add_track(
        world.db, owner, "Untitled Two", genre="Bluegrass", override={"genre": "Polka"}
    )
    assert track in first_page(world, q="polka")
    assert track not in first_page(world, q="bluegrass")


def test_typos_still_find_the_track(world: World) -> None:
    db = world.db
    owner = new_user(db, "Typo Owner")
    band = new_user(db, "Gregorian Chanters")
    by_title = add_track(db, owner, "Quixotic Dawn")
    by_artist = add_track(db, band, "Evening Prayer")
    with db.connect() as connection:
        techno = connection.execute(
            text("SELECT id FROM tracks WHERE title = 'Seed Techno 128'")
        ).scalar_one()

    assert techno in first_page(world, q="tehcno")
    assert by_title in first_page(world, q="quixtoic")
    assert by_title in first_page(world, q="quixotc dawn")
    assert by_artist in first_page(world, q="gregoran")
    assert "Gregorian Chanters" in user_names(search(world, q="gregoran"))


def test_accents_do_not_matter(world: World) -> None:
    db = world.db
    owner = new_user(db, "Björkesque Ensemble")
    track = add_track(db, owner, "Café Zzyzx")
    assert track in first_page(world, q="cafe zzyzx")
    assert track in first_page(world, q="CAFÉ")
    assert track in first_page(world, q="bjorkesque")
    assert track in first_page(world, q="bjorkesqe")  # an accent and a typo
    assert "Björkesque Ensemble" in user_names(search(world, q="bjorkesque"))


def test_exact_matches_rank_before_typo_matches(world: World) -> None:
    owner = new_user(world.db, "Rank Owner")
    typo = add_track(world.db, owner, "Exactwrod Beta")
    exact = add_track(world.db, owner, "Exactword Alpha")
    body = search(world, q="exactword", limit=100)
    ids = ids_of(body)
    assert exact in ids
    assert typo in ids
    assert ids.index(exact) < ids.index(typo)


def test_no_query_lists_the_newest_tracks(world: World) -> None:
    owner = new_user(world.db, "Newest Owner")
    newest = add_track(
        world.db, owner, "Newest Of All", published_at=datetime.now(UTC) + timedelta(days=1)
    )
    body = search(world)
    assert ids_of(body)[0] == newest
    assert body["users"] == []


# --- filters ------------------------------------------------------------------------------


def test_filters_are_exact_on_the_effective_genre_style_bpm_and_key(world: World) -> None:
    db = world.db
    owner = new_user(db, "Filter Owner")
    techno = add_track(
        db, owner, "Fizzbuzz A", genre="Electronic", style="Techno", bpm=128, key="A", scale="minor"
    )
    overridden = add_track(
        db, owner, "Fizzbuzz B", genre="Electronic", bpm=128, override={"genre": "Jazz", "bpm": 90}
    )
    unanalysed = add_track(db, owner, "Fizzbuzz C")
    near_name = add_track(db, owner, "Fizzbuzz D", genre="Electronica", bpm=100)
    everything = {techno, overridden, unanalysed, near_name}

    def found(**filters: Any) -> set[UUID]:
        return first_page(world, q="fizzbuzz", **filters)

    assert found() >= everything
    assert found(genre="Electronic") == {techno}
    assert found(genre="electronic") == {techno}
    assert found(genre="Electro") == set()
    assert found(genre="Jazz") == {overridden}
    assert found(style="techno") == {techno}
    assert found(genre="Electronic", style="Jazz") == set()
    assert found(bpm_min=100, bpm_max=130) == {techno, near_name}
    assert found(bpm_min=128, bpm_max=128) == {techno}
    assert found(bpm_min=129) == set()
    assert found(bpm_max=89) == set()
    assert found(bpm_min=90, bpm_max=90) == {overridden}
    assert found(key="A minor") == {techno}
    assert found(key="a") == {techno}
    assert found(key="A major") == set()
    assert found(genre="Electronic", bpm_min=129) == set()


def test_key_filter_matches_enharmonic_spellings(world: World) -> None:
    owner = new_user(world.db, "Key Owner")
    track = add_track(world.db, owner, "Keytoken", key="Db", scale="minor", bpm=100)
    for key in ("Db", "C#", "c# minor", "Db minor"):
        assert track in first_page(world, q="keytoken", key=key), key
    for key in ("D", "C# major", "Db major"):
        assert track not in first_page(world, q="keytoken", key=key), key


ORACLES = {
    "genre": (
        {"genre": "Jazz", "bpm_min": 100, "bpm_max": 120},
        "lower(coalesce(o.genre, a.top_genre)) = 'jazz' "
        "AND coalesce(o.bpm, a.bpm) BETWEEN 100 AND 120",
    ),
    "style": (
        {"genre": "electronic", "style": "TECHNO"},
        "lower(coalesce(o.genre, a.top_genre)) = 'electronic' "
        "AND lower(coalesce(o.style, a.top_style)) = 'techno'",
    ),
    "fast": ({"bpm_min": 170}, "coalesce(o.bpm, a.bpm) >= 170"),
    "key": ({"key": "F#"}, "lower(a.key) IN ('f#', 'gb')"),
}


@pytest.mark.parametrize("name", list(ORACLES))
@pytest.mark.parametrize("sort", ["new", "popular", "relevance"])
def test_filters_return_exactly_the_rows_a_plain_query_selects(
    world: World, name: str, sort: str
) -> None:
    """The filter-only list (every page) equals the same predicate written by hand."""
    params, predicate = ORACLES[name]
    with world.db.connect() as connection:
        expected = set(
            connection.execute(
                text(
                    "SELECT t.id FROM tracks t JOIN users u ON u.id = t.owner_id "
                    "LEFT JOIN track_overrides o ON o.track_id = t.id "
                    "LEFT JOIN track_analysis a ON a.track_id = t.id AND a.model_version = :mv "
                    "WHERE t.status = 'published' AND t.visibility = 'public' "
                    f"AND u.status = 'active' AND {predicate}"
                ),
                {"mv": MODEL_VERSION},
            ).scalars()
        )
    assert expected, "the seed should have rows for this filter"
    found = all_ids(world, sort=sort, **params)
    assert len(found) == len(set(found))
    assert set(found) == expected


# --- who may be found ---------------------------------------------------------------------


@dataclass(frozen=True)
class Hidden:
    viewer: UUID
    fine_owner: UUID
    fine: UUID
    blocked: set[UUID]  # tracks of users the viewer blocked or who blocked the viewer
    hidden: set[UUID]  # tracks nobody finds


@pytest.fixture(scope="module")
def hidden(world: World) -> Hidden:
    db = world.db
    viewer = create_user(db)
    fine_owner = new_user(db, "Hiddenword Fine")
    blocked_owner = new_user(db, "Hiddenword Blocked")
    blocker_owner = new_user(db, "Hiddenword Blocker")
    banned_owner = new_user(db, "Hiddenword Banned", status="banned")
    block(db, viewer, blocked_owner)
    block(db, blocker_owner, viewer)

    def track(owner: UUID, title: str, **kwargs: Any) -> UUID:
        return add_track(db, owner, f"Hiddenword {title}", genre="Quietgenre", **kwargs)

    return Hidden(
        viewer=viewer,
        fine_owner=fine_owner,
        fine=track(fine_owner, "fine"),
        blocked={track(blocked_owner, "of blocked"), track(blocker_owner, "of blocker")},
        hidden={
            track(fine_owner, "removed", status="removed"),
            track(fine_owner, "draft", status="draft"),
            track(fine_owner, "held", status="held_for_review"),
            track(fine_owner, "rejected", status="rejected"),
            track(fine_owner, "private", visibility="private"),
            track(banned_owner, "banned owner"),
        },
    )


@pytest.mark.parametrize("sort", ["relevance", "new", "popular"])
@pytest.mark.parametrize("query", ["hiddenword", "hiddenwrod"])
def test_blocked_and_unpublished_tracks_never_appear(
    world: World, hidden: Hidden, sort: str, query: str
) -> None:
    for filters in ({"q": query}, {"genre": "Quietgenre"}, {"q": query, "genre": "quietgenre"}):
        anonymous = first_page(world, sort=sort, **filters)
        assert {hidden.fine} | hidden.blocked <= anonymous
        assert not hidden.hidden & anonymous
        signed_in = first_page(world, hidden.viewer, sort=sort, **filters)
        assert hidden.fine in signed_in
        assert not (hidden.hidden | hidden.blocked) & signed_in
        # Owners do not find their own drafts or removed tracks either: search is discovery.
        assert not hidden.hidden & first_page(world, hidden.fine_owner, sort=sort, **filters)


@pytest.mark.parametrize("query", ["hiddenword", "hiddenwrod"])
def test_blocked_and_banned_users_are_not_listed(world: World, hidden: Hidden, query: str) -> None:
    assert user_names(search(world, hidden.viewer, q=query)) == ["Hiddenword Fine"]
    assert set(user_names(search(world, q=query))) == {
        "Hiddenword Fine",
        "Hiddenword Blocked",
        "Hiddenword Blocker",
    }


def test_a_track_removed_after_indexing_disappears(world: World) -> None:
    owner = new_user(world.db, "Removal Owner")
    track = add_track(world.db, owner, "Vanishingword Song")
    assert track in first_page(world, q="vanishingword")
    set_row(world.db, "UPDATE tracks SET status = 'removed' WHERE id = :id", id=track)
    assert track not in first_page(world, q="vanishingword")
    set_row(world.db, "UPDATE tracks SET status = 'published' WHERE id = :id", id=track)
    set_row(world.db, "UPDATE users SET status = 'deleted' WHERE id = :id", id=owner)
    assert track not in first_page(world, q="vanishingword")


def test_a_track_waiting_for_its_analysis_is_found_by_text_only(world: World) -> None:
    """Published before its analysis (D-051): its title finds it, no genre, style, BPM or
    key filter does; once the analysis lands and the document is refreshed, they do."""
    db = world.db
    owner = new_user(db, "Pending Owner")
    track = add_track(db, owner, "Pendingword Groove")
    filters: list[dict[str, Any]] = [
        {"genre": "Electronic"},
        {"style": "Techno"},
        {"bpm_min": 1, "bpm_max": 400},
        {"key": "A"},
    ]
    assert track in first_page(world, q="pendingword")
    assert track not in first_page(world, q="techno")
    for params in filters:
        assert track not in first_page(world, q="pendingword", **params), params

    with db.begin() as connection:
        connection.execute(
            text(
                "INSERT INTO track_analysis (track_id, analyzer, model_id, model_version, bpm, "
                "key, scale, top_genre, top_style) VALUES (:track, 'test', 'test', :mv, 126, "
                "'A', 'minor', 'Electronic', 'Techno')"
            ),
            {"track": track, "mv": MODEL_VERSION},
        )
        connection.execute(
            text("SELECT refresh_search_document(CAST(:ids AS uuid[]), :mv)"),
            {"ids": [track], "mv": MODEL_VERSION},
        )
    assert track in first_page(world, q="pendingword techno")
    for params in filters:
        assert track in first_page(world, q="pendingword", **params), params


# --- order and pages ----------------------------------------------------------------------


def test_sorts_and_keyset_pages_are_total(world: World) -> None:
    owner = new_user(world.db, "Pager Owner")
    now = datetime.now(UTC)
    plays: dict[UUID, int] = {}
    published: dict[UUID, datetime] = {}
    for i in range(12):
        track = add_track(
            world.db,
            owner,
            f"Pagetoken {i}",
            plays=(i * 3) % 7,  # ties on purpose
            published_at=now - timedelta(hours=i),
        )
        plays[track] = (i * 3) % 7
        published[track] = now - timedelta(hours=i)
    created = set(plays)

    for sort in ("relevance", "new", "popular"):
        collected: list[UUID] = []
        cursor: str | None = None
        for _ in range(20):
            body = search(
                world, q="pagetoken", sort=sort, limit=5, **({"cursor": cursor} if cursor else {})
            )
            collected += ids_of(body)
            cursor = body["tracks"]["next_cursor"]
            if cursor is None:
                break
        assert len(collected) == len(set(collected)), sort
        ours = [track for track in collected if track in created]
        assert set(ours) == created, sort
        if sort == "new":
            assert ours == sorted(created, key=lambda t: published[t], reverse=True)
        if sort == "popular":
            assert ours == sorted(created, key=lambda t: (plays[t], t), reverse=True)


def test_users_come_with_the_first_page_only(world: World) -> None:
    owner = new_user(world.db, "Paginating Pianists")
    for i in range(3):
        add_track(world.db, owner, f"Etude {i}")
    first = search(world, q="paginating pianists", limit=1)
    assert "Paginating Pianists" in user_names(first)
    assert first["tracks"]["next_cursor"] is not None
    second = search(world, q="paginating pianists", limit=1, cursor=first["tracks"]["next_cursor"])
    assert second["users"] == []


def test_bad_cursors_are_400(world: World) -> None:
    first = search(world, q="midnight", sort="new", limit=1)
    cursor = first["tracks"]["next_cursor"]
    assert cursor
    for params in (
        {"cursor": "not-a-cursor", "sort": "new"},
        {"cursor": cursor, "sort": "popular"},
        {"cursor": cursor, "sort": "relevance", "q": "midnight"},
    ):
        response = world.client.get("/search", params=params)
        assert response.status_code == 400, params
        assert response.headers["content-type"].startswith("application/problem+json")
