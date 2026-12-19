"""tracks.search_document: refresh_search_document() and the reindex task (D-020)."""

import asyncio
import uuid
from collections.abc import Coroutine
from typing import Any

from sqlalchemy import Connection, create_engine, text
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from tests.conftest import BACKEND_OPTIONS
from tests.database import needs_database
from watify.search_index import reindex_all_tracks, reindex_owner_tracks

ACTIVE = "2"

MATCHES = text(
    "SELECT EXISTS (SELECT 1 FROM tracks WHERE id = :track"
    " AND search_document @@ plainto_tsquery('simple', immutable_unaccent(:query)))"
)


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


def matches(connection: Connection, track: uuid.UUID, query: str) -> bool:
    return bool(connection.execute(MATCHES, {"track": track, "query": query}).scalar_one())


def create_track(connection: Connection, display_name: str) -> tuple[uuid.UUID, uuid.UUID]:
    owner = connection.execute(
        text("INSERT INTO users (email, display_name) VALUES (:email, :name) RETURNING id"),
        {"email": f"{uuid.uuid4().hex}@example.test", "name": display_name},
    ).scalar_one()
    track = connection.execute(
        text(
            "INSERT INTO tracks (owner_id, title, tags)"
            " VALUES (:owner, 'Café del Mar', ARRAY['balearic', 'Sunset']) RETURNING id"
        ),
        {"owner": owner},
    ).scalar_one()
    connection.execute(
        text(
            "INSERT INTO track_analysis"
            " (track_id, analyzer, model_id, model_version, top_genre, top_style)"
            " VALUES (:track, 'essentia', 'discogs-effnet-bs64', '1', 'Rock', 'Punk'),"
            " (:track, 'essentia', 'discogs-effnet-bs64', :active, 'Electronic', 'Ambient')"
        ),
        {"track": track, "active": ACTIVE},
    )
    return owner, track


@needs_database
def test_refresh_indexes_title_uploader_tags_and_effective_genre(
    migrated_database_url: str,
) -> None:
    engine = create_engine(migrated_database_url)
    try:
        with engine.begin() as connection:
            _, track = create_track(connection, "Zoë Łukasik")
            assert not matches(connection, track, "cafe")

            refreshed = connection.execute(
                text("SELECT refresh_search_document(ARRAY[CAST(:track AS uuid)], :active)"),
                {"track": track, "active": ACTIVE},
            ).scalar_one()

            assert refreshed == 1
            for query in ("cafe", "CAFÉ", "zoe", "lukasik", "balearic", "sunset", "ambient"):
                assert matches(connection, track, query), query
            # Only the active analysis counts.
            assert not matches(connection, track, "punk")

            connection.execute(
                text("INSERT INTO track_overrides (track_id, style) VALUES (:track, 'Downtempo')"),
                {"track": track},
            )
            connection.execute(
                text("SELECT refresh_search_document(ARRAY[CAST(:track AS uuid)], :active)"),
                {"track": track, "active": ACTIVE},
            )

            # The uploader's override wins over the analysis, field by field.
            assert matches(connection, track, "downtempo")
            assert not matches(connection, track, "ambient")
            assert matches(connection, track, "electronic")

            # "No style" (#166): neither the corrected nor the analysed style is indexed.
            connection.execute(
                text(
                    "UPDATE track_overrides SET style = NULL, style_cleared = true"
                    " WHERE track_id = :track"
                ),
                {"track": track},
            )
            connection.execute(
                text("SELECT refresh_search_document(ARRAY[CAST(:track AS uuid)], :active)"),
                {"track": track, "active": ACTIVE},
            )
            assert not matches(connection, track, "downtempo")
            assert not matches(connection, track, "ambient")
            assert matches(connection, track, "electronic")
    finally:
        engine.dispose()


@needs_database
def test_reindex_tasks_pick_up_display_names_and_analyzer_switches(
    migrated_database_url: str,
) -> None:
    engine = create_engine(migrated_database_url)
    with engine.begin() as connection:
        owner, track = create_track(connection, "Old Name")
        connection.execute(
            text("UPDATE users SET display_name = 'Nova' WHERE id = :owner"), {"owner": owner}
        )

    async def reindex() -> tuple[int, int]:
        async_engine = create_async_engine(migrated_database_url)
        try:
            sessions = async_sessionmaker(async_engine)
            async with sessions() as session:
                by_owner = await reindex_owner_tracks(session, owner, ACTIVE)
            async with sessions() as session:
                everything = await reindex_all_tracks(session, "1", batch_size=1)
            return by_owner, everything
        finally:
            await async_engine.dispose()

    try:
        by_owner, everything = run(reindex())

        assert by_owner == 1
        assert everything >= 1
        with engine.connect() as connection:
            assert matches(connection, track, "nova")
            # After the switch to model version "1", that version's labels are indexed.
            assert matches(connection, track, "punk")
            assert not matches(connection, track, "ambient")
    finally:
        engine.dispose()
