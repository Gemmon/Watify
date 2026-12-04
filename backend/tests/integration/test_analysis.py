"""`process_track` stores the analysis (#11): a `track_analysis` row and an embedding row.

A fake processor returns `Ready` with a fake analyzer's result, so this runs without
Essentia; `test_analyzer_fixtures.py` runs the real analyzer and `test_transcode.py` the
whole pipeline with it.
"""

import asyncio
import json
from collections.abc import Coroutine
from typing import Any
from uuid import UUID

from sqlalchemy import Engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import BACKEND_OPTIONS, create_user, make_settings
from tests.database import needs_database
from tests.fake_analyzer import EMBEDDING_DIMENSIONS, FakeAnalyzer, fake_result
from watify.domain.tracks import TrackStatus
from watify.storage import Storage
from watify.tracks.processing import (
    AnalysisRecord,
    Ready,
    TrackToProcess,
    process_track,
    record_analysis,
)

pytestmark = needs_database


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


def uploaded_track(db: Engine) -> UUID:
    owner = create_user(db)
    with db.begin() as connection:
        return connection.execute(
            text(
                "INSERT INTO tracks (owner_id, title, status) VALUES (:owner, 'Analysed', "
                "'uploaded') RETURNING id"
            ),
            {"owner": owner},
        ).scalar_one()


class AnalysingProcessor:
    """Returns `Ready` with what a (fake) analyzer found, as the transcoder does."""

    def __init__(self, analyzer: FakeAnalyzer) -> None:
        self.analyzer = analyzer

    async def process(self, track: TrackToProcess) -> Ready:
        del track
        analyzer = self.analyzer
        return Ready(
            duration_ms=30_000,
            analysis=AnalysisRecord(
                analyzer.name, analyzer.model_id, analyzer.model_version, analyzer.result
            ),
        )


async def _process(url: str, track_id: UUID, analyzer: FakeAnalyzer) -> TrackStatus | None:
    engine = create_async_engine(url)
    try:
        sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
        storage = Storage(make_settings())
        processor = AnalysingProcessor(analyzer)
        return await process_track(sessions, storage, processor, track_id, last_attempt=False)
    finally:
        await engine.dispose()


async def _record_twice(url: str, track_id: UUID) -> None:
    """A retried job writes the same (track, analyzer, version) again: one row, the new values."""
    engine = create_async_engine(url)
    try:
        async with async_sessionmaker[AsyncSession](engine)() as session:
            for bpm in (100.0, 101.5):
                record = AnalysisRecord("fake", "discogs-effnet-bs64-1", "1", fake_result(bpm))
                await record_analysis(session, track_id, record)
            await session.commit()
    finally:
        await engine.dispose()


def test_process_track_stores_the_analysis_and_the_embedding(
    db: Engine, migrated_database_url: str
) -> None:
    track_id = uploaded_track(db)
    analyzer = FakeAnalyzer()

    assert run(_process(migrated_database_url, track_id, analyzer)) is TrackStatus.READY

    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT analyzer, model_id, model_version, bpm, bpm_confidence, octave_flag, "
                "key, scale, loudness_lufs, genres, top_genre, top_style, analysis_ms "
                "FROM track_analysis WHERE track_id = :id"
            ),
            {"id": track_id},
        ).all()
        embedding = connection.execute(
            text(
                "SELECT model_version, vector_dims(embedding) AS dims, "
                "embedding::text AS literal FROM track_embeddings_discogs_effnet "
                "WHERE track_id = :id"
            ),
            {"id": track_id},
        ).one()
        status = connection.execute(
            text("SELECT status FROM tracks WHERE id = :id"), {"id": track_id}
        ).scalar_one()
    assert status == "ready"
    assert len(rows) == 1
    row = rows[0]
    assert (row.analyzer, row.model_id, row.model_version) == ("fake", "discogs-effnet-bs64-1", "1")
    assert row.bpm == 124.0 and row.octave_flag is False and row.analysis_ms == 1234
    assert (row.key, row.scale, row.loudness_lufs) == ("A", "minor", -9.5)
    assert (row.top_genre, row.top_style) == ("Electronic", "Techno")
    assert row.genres == [
        {"genre": "Electronic", "style": "Techno", "score": 0.81},
        {"genre": "Electronic", "style": "Minimal", "score": 0.42},
        {"genre": "Electronic", "style": "Tech House", "score": 0.2},
    ]
    assert embedding.model_version == "1"
    assert embedding.dims == EMBEDDING_DIMENSIONS
    stored = json.loads(embedding.literal)
    expected = list(analyzer.result.embedding or [])
    assert max(abs(a - b) for a, b in zip(stored, expected, strict=True)) < 1e-3  # halfvec


def test_a_retry_overwrites_the_analysis_row(db: Engine, migrated_database_url: str) -> None:
    track_id = uploaded_track(db)
    run(_record_twice(migrated_database_url, track_id))
    with db.connect() as connection:
        bpms = connection.execute(
            text("SELECT bpm FROM track_analysis WHERE track_id = :id"), {"id": track_id}
        ).scalars()
        embeddings = connection.execute(
            text("SELECT count(*) FROM track_embeddings_discogs_effnet WHERE track_id = :id"),
            {"id": track_id},
        ).scalar_one()
    assert list(bpms) == [101.5]
    assert embeddings == 1


def test_a_result_without_an_embedding_stores_only_the_row(
    db: Engine, migrated_database_url: str
) -> None:
    track_id = uploaded_track(db)
    analyzer = FakeAnalyzer(result=fake_result(embedding=False))
    assert run(_process(migrated_database_url, track_id, analyzer)) is TrackStatus.READY
    with db.connect() as connection:
        counts = connection.execute(
            text(
                "SELECT (SELECT count(*) FROM track_analysis WHERE track_id = :id) AS analysis, "
                "(SELECT count(*) FROM track_embeddings_discogs_effnet WHERE track_id = :id) "
                "AS embedding"
            ),
            {"id": track_id},
        ).one()
    assert (counts.analysis, counts.embedding) == (1, 0)
