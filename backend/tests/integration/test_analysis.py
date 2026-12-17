"""Analysis as its own job after the track is ready (#11, #86, D-051).

`process_track` makes the track `ready` and queues `tracks.analyze_track` in the same
transaction; `analyze_track` stores the `track_analysis` row and the embedding row later,
whether the track was published meanwhile or not, and a failed analysis is retried and
recorded without ever touching the track's status. Fake processors and a fake analyzer
stand in for ffmpeg and Essentia; `test_analyzer_fixtures.py` runs the real analyzer and
`test_transcode.py` the whole pipeline with it.
"""

import asyncio
import json
from collections.abc import AsyncGenerator, Callable, Coroutine, Iterator
from contextlib import asynccontextmanager
from datetime import timedelta
from pathlib import Path
from typing import Any
from uuid import UUID

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import BACKEND_OPTIONS, bearer, create_user, make_client, make_settings
from tests.database import needs_database
from tests.fake_analyzer import EMBEDDING_DIMENSIONS, FakeAnalyzer, fake_result
from watify import queue
from watify.api import create_app
from watify.domain.tracks import ORIGINAL_DELETED, AnalysisStatus, TrackStatus
from watify.storage import Storage, original_key
from watify.tracks.analyze import (
    AnalysisRecord,
    TrackToAnalyse,
    analysis_record,
    analyze_track,
    record_analysis,
)
from watify.tracks.jobs import requeue_unanalysed
from watify.tracks.processing import Ready, TrackToProcess, process_track

pytestmark = needs_database

VERSION = "1"
ORIGINAL_LUFS = -11.25


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


@asynccontextmanager
async def sessions_for(url: str) -> AsyncGenerator[async_sessionmaker[AsyncSession]]:
    engine = create_async_engine(url)
    try:
        yield async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
    finally:
        await engine.dispose()


def uploaded_track(db: Engine, owner: UUID | None = None) -> UUID:
    """A track `uploaded`, with its `original` row, as `complete` leaves it."""
    owner = owner or create_user(db)
    with db.begin() as connection:
        track_id: UUID = connection.execute(
            text(
                "INSERT INTO tracks (owner_id, title, status) VALUES (:owner, 'Analysed', "
                "'uploaded') RETURNING id"
            ),
            {"owner": owner},
        ).scalar_one()
        connection.execute(
            text(
                "INSERT INTO track_files (track_id, kind, storage_key) "
                "VALUES (:id, 'original', :key)"
            ),
            {"id": track_id, "key": original_key(str(track_id))},
        )
    return track_id


class TranscodingProcessor:
    """Returns `Ready` as the transcoder does: files aside, the original's loudness."""

    async def process(self, track: TrackToProcess) -> Ready:
        del track
        return Ready(
            duration_ms=30_000, original_loudness_lufs=ORIGINAL_LUFS, stage_ms={"encode": 5}
        )


class FakeAnalyser:
    """Stands in for `OriginalAnalyser`: the fake analyzer's result, or `error` raised."""

    def __init__(self, analyzer: FakeAnalyzer | None = None) -> None:
        self.analyzer = analyzer or FakeAnalyzer()
        self.error: Exception | None = None
        self.seen: list[TrackToAnalyse] = []

    async def analyse(self, track: TrackToAnalyse) -> AnalysisRecord:
        self.seen.append(track)
        if self.error is not None:
            raise self.error
        return analysis_record(
            self.analyzer, Path("original"), track.original_loudness_lufs, {"download": 1}
        )


async def _process(url: str, track_id: UUID) -> TrackStatus | None:
    async with sessions_for(url) as sessions:
        return await process_track(
            sessions,
            Storage(make_settings()),
            TranscodingProcessor(),
            track_id,
            last_attempt=False,
        )


async def _analyse(
    url: str, track_id: UUID, analyser: FakeAnalyser, *, attempt: int = 0, last: bool = False
) -> AnalysisStatus | None:
    async with sessions_for(url) as sessions:
        return await analyze_track(
            sessions,
            analyser,
            track_id,
            model_version=VERSION,
            last_attempt=last,
            attempt=attempt,
        )


def ready_track(db: Engine, url: str, owner: UUID | None = None) -> UUID:
    track_id = uploaded_track(db, owner)
    assert run(_process(url, track_id)) is TrackStatus.READY
    return track_id


def one(db: Engine, sql: str, **params: object) -> Any:
    with db.connect() as connection:
        return connection.execute(text(sql), params).one()


def status_of(db: Engine, track_id: UUID) -> str:
    return one(db, "SELECT status FROM tracks WHERE id = :id", id=track_id).status


def analyze_jobs(db: Engine, track_id: UUID) -> list[str]:
    with db.connect() as connection:
        return sorted(
            connection.execute(
                text(
                    "SELECT status::text FROM procrastinate_jobs "
                    "WHERE task_name = 'tracks.analyze_track' AND args->>'track_id' = :id"
                ),
                {"id": str(track_id)},
            ).scalars()
        )


def counts(db: Engine, track_id: UUID) -> tuple[int, int, int]:
    row = one(
        db,
        "SELECT (SELECT count(*) FROM track_analysis WHERE track_id = :id) AS analysis, "
        "(SELECT count(*) FROM track_embeddings_discogs_effnet WHERE track_id = :id) "
        "AS embedding, "
        "(SELECT count(*) FROM track_analysis_failures WHERE track_id = :id) AS failures",
        id=track_id,
    )
    return row.analysis, row.embedding, row.failures


def original_row(db: Engine, track_id: UUID) -> Any:
    return one(
        db,
        "SELECT storage_key, loudness_lufs, delete_after FROM track_files "
        "WHERE track_id = :id AND kind = 'original'",
        id=track_id,
    )


def test_success_starts_the_originals_clock_once(db: Engine, migrated_database_url: str) -> None:
    track_id = ready_track(db, migrated_database_url)
    analyser = FakeAnalyser()
    before = one(db, "SELECT clock_timestamp() AS ts").ts
    assert run(_analyse(migrated_database_url, track_id, analyser)) is AnalysisStatus.DONE
    after = one(db, "SELECT clock_timestamp() AS ts").ts
    deadline = original_row(db, track_id).delete_after
    assert before + timedelta(hours=1) <= deadline <= after + timedelta(hours=1)
    assert run(_analyse(migrated_database_url, track_id, analyser)) is AnalysisStatus.DONE
    assert len(analyser.seen) == 1
    assert original_row(db, track_id).delete_after == deadline


@pytest.fixture
def api(migrated_database_url: str) -> Iterator[tuple[FastAPI, TestClient]]:
    app = create_app(make_settings(database_url=migrated_database_url))
    with make_client(app) as client:
        yield app, client


def as_owner(api: tuple[FastAPI, TestClient], owner: UUID) -> Callable[[UUID], dict[str, Any]]:
    app, client = api

    def get(track_id: UUID) -> dict[str, Any]:
        response = client.get(f"/tracks/{track_id}", headers=bearer(app, owner))
        assert response.status_code == 200, response.text
        body: dict[str, Any] = response.json()
        return body

    return get


def test_ready_comes_before_analysis_and_queues_the_analysis_job(
    db: Engine, migrated_database_url: str, api: tuple[FastAPI, TestClient]
) -> None:
    owner = create_user(db)
    get = as_owner(api, owner)
    track_id = ready_track(db, migrated_database_url, owner)

    # Ready and playable, with nothing analysed yet and the job waiting.
    assert analyze_jobs(db, track_id) == ["todo"]
    # Behind any upload that still has to become playable (D-081).
    queued = one(
        db,
        "SELECT priority FROM procrastinate_jobs WHERE task_name = 'tracks.analyze_track' "
        "AND args->>'track_id' = CAST(:id AS text)",
        id=track_id,
    )
    assert queued.priority == queue.BACKGROUND_PRIORITY
    assert counts(db, track_id) == (0, 0, 0)
    original = original_row(db, track_id)
    assert original.loudness_lufs == ORIGINAL_LUFS
    assert original.delete_after is None  # the analysis still needs the original
    track = get(track_id)
    assert (track["status"], track["analysis_status"], track["analysis"]) == (
        "ready",
        "pending",
        None,
    )

    # Published before the analysis ran.
    app, client = api
    published = client.post(f"/tracks/{track_id}/publish", headers=bearer(app, owner))
    assert published.status_code == 200, published.text
    assert published.json()["analysis_status"] == "pending"

    # Then the analysis lands: the track stays published, the results show up.
    analyser = FakeAnalyser()
    assert run(_analyse(migrated_database_url, track_id, analyser)) is AnalysisStatus.DONE
    assert status_of(db, track_id) == "published"
    assert counts(db, track_id) == (1, 1, 0)
    track = get(track_id)
    assert track["analysis_status"] == "done"
    assert track["analysis"]["bpm"] == 124.0
    assert track["analysis"]["top_genre"] == "Electronic"
    # The stored loudness is the whole original's, from the transcoder's pass 1.
    assert track["analysis"]["loudness_lufs"] == ORIGINAL_LUFS
    assert original_row(db, track_id).delete_after is not None
    # The search document picked up the genre and style.
    found = one(
        db,
        "SELECT search_document @@ to_tsquery('simple', 'techno') AS techno FROM tracks "
        "WHERE id = :id",
        id=track_id,
    )
    assert found.techno is True

    # Run again (a retry after the commit, a requeue): nothing is analysed twice.
    assert run(_analyse(migrated_database_url, track_id, analyser)) is AnalysisStatus.DONE
    assert len(analyser.seen) == 1


def test_the_analysis_stores_the_row_and_the_embedding(
    db: Engine, migrated_database_url: str
) -> None:
    track_id = ready_track(db, migrated_database_url)
    analyzer = FakeAnalyzer()
    assert (
        run(_analyse(migrated_database_url, track_id, FakeAnalyser(analyzer)))
        is AnalysisStatus.DONE
    )

    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT analyzer, model_id, model_version, bpm, bpm_confidence, octave_flag, "
                "key, scale, loudness_lufs, genres, top_genre, top_style, analysis_ms "
                "FROM track_analysis WHERE track_id = :id"
            ),
            {"id": track_id},
        ).all()
    embedding = one(
        db,
        "SELECT model_version, vector_dims(embedding) AS dims, embedding::text AS literal "
        "FROM track_embeddings_discogs_effnet WHERE track_id = :id",
        id=track_id,
    )
    assert status_of(db, track_id) == "ready"
    assert len(rows) == 1
    row = rows[0]
    assert (row.analyzer, row.model_id, row.model_version) == ("fake", "discogs-effnet-bs64-1", "1")
    assert row.bpm == 124.0 and row.octave_flag is False and row.analysis_ms == 1234
    assert (row.key, row.scale, row.loudness_lufs) == ("A", "minor", ORIGINAL_LUFS)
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


def test_a_failed_analysis_retries_without_touching_the_track(
    db: Engine, migrated_database_url: str, api: tuple[FastAPI, TestClient]
) -> None:
    owner = create_user(db)
    get = as_owner(api, owner)
    track_id = ready_track(db, migrated_database_url, owner)
    analyser = FakeAnalyser()
    analyser.error = RuntimeError("the model ran out of memory")

    # Attempts before the last raise for the queue to retry; nothing is recorded.
    for attempt in range(3):
        with pytest.raises(RuntimeError):
            run(_analyse(migrated_database_url, track_id, analyser, attempt=attempt))
        assert counts(db, track_id) == (0, 0, 0)
        assert status_of(db, track_id) == "ready"
        assert get(track_id)["analysis_status"] == "pending"

    # The last attempt records the failure; the track stays ready, and publishable.
    before = one(db, "SELECT clock_timestamp() AS ts").ts
    with pytest.raises(RuntimeError):
        run(_analyse(migrated_database_url, track_id, analyser, attempt=3, last=True))
    after = one(db, "SELECT clock_timestamp() AS ts").ts
    failure = one(
        db,
        "SELECT model_version, attempts, error FROM track_analysis_failures WHERE track_id = :id",
        id=track_id,
    )
    assert (failure.model_version, failure.attempts) == (VERSION, 4)
    assert failure.error == "RuntimeError: the model ran out of memory"
    assert status_of(db, track_id) == "ready"
    track = get(track_id)
    assert (track["status"], track["analysis_status"], track["analysis"]) == (
        "ready",
        "failed",
        None,
    )
    # The original's 7 days start, so an admin can still retry the job meanwhile.
    failed_deadline = original_row(db, track_id).delete_after
    assert before + timedelta(days=7) <= failed_deadline <= after + timedelta(days=7)
    with pytest.raises(RuntimeError):
        run(_analyse(migrated_database_url, track_id, analyser, attempt=3, last=True))
    assert original_row(db, track_id).delete_after == failed_deadline
    app, client = api
    published = client.post(f"/tracks/{track_id}/publish", headers=bearer(app, owner))
    assert published.status_code == 200
    assert published.json()["analysis_status"] == "failed"

    # An admin's retry succeeds: the failure goes, the results come.
    analyser.error = None
    before = one(db, "SELECT clock_timestamp() AS ts").ts
    assert run(_analyse(migrated_database_url, track_id, analyser)) is AnalysisStatus.DONE
    after = one(db, "SELECT clock_timestamp() AS ts").ts
    deadline = original_row(db, track_id).delete_after
    assert before + timedelta(hours=1) <= deadline <= after + timedelta(hours=1)
    assert deadline < failed_deadline
    assert counts(db, track_id) == (1, 1, 0)
    assert get(track_id)["analysis_status"] == "done"
    assert status_of(db, track_id) == "published"


def test_a_deleted_original_fails_at_once_and_unprocessed_tracks_are_skipped(
    db: Engine, migrated_database_url: str
) -> None:
    gone = ready_track(db, migrated_database_url)
    with db.begin() as connection:
        connection.execute(
            text(
                "UPDATE track_files SET storage_key = NULL, object_deleted_at = now() "
                "WHERE track_id = :id AND kind = 'original'"
            ),
            {"id": gone},
        )
    analyser = FakeAnalyser()
    assert run(_analyse(migrated_database_url, gone, analyser)) is AnalysisStatus.FAILED
    assert analyser.seen == []
    error = one(db, "SELECT error FROM track_analysis_failures WHERE track_id = :id", id=gone)
    assert error.error == ORIGINAL_DELETED

    uploaded = uploaded_track(db)
    assert run(_analyse(migrated_database_url, uploaded, analyser)) is None
    assert analyser.seen == []
    assert counts(db, uploaded) == (0, 0, 0)


def test_tracks_whose_analysis_job_was_lost_get_a_new_one(
    db: Engine, migrated_database_url: str
) -> None:
    lost = ready_track(db, migrated_database_url)
    failed = ready_track(db, migrated_database_url)
    analysed = ready_track(db, migrated_database_url)
    with db.begin() as connection:
        # As if the jobs were lost, finished or failed; the tracks became ready an hour ago.
        connection.execute(
            text(
                "UPDATE procrastinate_jobs SET status = 'succeeded' "
                "WHERE task_name = 'tracks.analyze_track' AND args->>'track_id' = ANY(:ids)"
            ),
            {"ids": [str(lost), str(failed), str(analysed)]},
        )
        connection.execute(
            text("UPDATE tracks SET updated_at = now() - interval '1 hour' WHERE id = ANY(:ids)"),
            {"ids": [lost, failed, analysed]},
        )
        connection.execute(
            text(
                "INSERT INTO track_analysis_failures (track_id, model_version, attempts) "
                "VALUES (:id, :version, 4)"
            ),
            {"id": failed, "version": VERSION},
        )
    record = AnalysisRecord("fake", "discogs-effnet-bs64-1", VERSION, fake_result())
    run(_record(migrated_database_url, analysed, record))

    async def requeue() -> int:
        async with sessions_for(migrated_database_url) as sessions, sessions() as session:
            return await requeue_unanalysed(session, VERSION)

    assert run(requeue()) >= 1
    assert analyze_jobs(db, lost) == ["succeeded", "todo"]
    assert analyze_jobs(db, failed) == ["succeeded"]
    assert analyze_jobs(db, analysed) == ["succeeded"]
    # A waiting job is enough: nothing more is added.
    run(requeue())
    assert analyze_jobs(db, lost) == ["succeeded", "todo"]


async def _record(url: str, track_id: UUID, *records: AnalysisRecord) -> None:
    async with sessions_for(url) as sessions, sessions() as session:
        for record in records:
            await record_analysis(session, track_id, record)
        await session.commit()


def test_a_retry_overwrites_the_analysis_row(db: Engine, migrated_database_url: str) -> None:
    """A retried job writes the same (track, analyzer, version) again: one row, the new values."""
    track_id = uploaded_track(db)
    run(
        _record(
            migrated_database_url,
            track_id,
            *(
                AnalysisRecord("fake", "discogs-effnet-bs64-1", VERSION, fake_result(bpm))
                for bpm in (100.0, 101.5)
            ),
        )
    )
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
    track_id = ready_track(db, migrated_database_url)
    analyser = FakeAnalyser(FakeAnalyzer(result=fake_result(embedding=False)))
    assert run(_analyse(migrated_database_url, track_id, analyser)) is AnalysisStatus.DONE
    assert counts(db, track_id) == (1, 0, 0)


def test_an_existing_backfill_result_can_start_the_originals_clock(
    db: Engine, migrated_database_url: str
) -> None:
    track_id = ready_track(db, migrated_database_url)
    record = AnalysisRecord("fake", "discogs-effnet-bs64-1", VERSION, fake_result())
    run(_record(migrated_database_url, track_id, record))
    assert original_row(db, track_id).delete_after is None

    analyser = FakeAnalyser()
    assert run(_analyse(migrated_database_url, track_id, analyser)) is AnalysisStatus.DONE
    assert analyser.seen == []
    assert original_row(db, track_id).delete_after is not None
