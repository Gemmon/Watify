"""Analysing a ready track: its own queued job, after the track became playable (D-051).

`process_track` queues `tracks.analyze_track` (payload `{"track_id": "<uuid>"}`,
idempotency key the track id) in the transaction that makes the track `ready`; the
periodic `tracks.requeue_unanalysed` job queues it again for a track whose job was lost.
`analyze_track` here:

1. reads the track, its original and the stored pass-1 loudness. Nothing to do when the
   track is gone or has no stream (`ANALYSABLE`). A row of the active analyzer version
   skips analysis and starts the original's clock if a backfill left it unset.
   An original that is already deleted cannot be analysed: the failure is recorded at once.
2. `TrackAnalyser.analyse` downloads the original and runs the active `Analyzer`
   (`watify.analysis`) on it, with no database transaction open.
3. writes, in one transaction: the `track_analysis` row and the embedding row (upserted,
   so a retry overwrites), clears an earlier failure of this version, starts the
   original's one-hour clock (D-090), then refreshes the search
   document with the effective genre and style (D-020).

An exception is retried by the queue with its own backoff (`ANALYZE_RETRIES`); on the last
attempt a `track_analysis_failures` row is written and the original's 7 days start, so
an admin can retry the job meanwhile. The track's status never changes here: a failed
analysis neither blocks nor unpublishes a track.
"""

import asyncio
import json
import math
import tempfile
import time
from collections.abc import Sequence
from dataclasses import dataclass, replace
from datetime import timedelta
from pathlib import Path
from typing import Final, Protocol
from uuid import UUID

import structlog
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from watify.analysis.base import AnalysisResult, Analyzer
from watify.domain.tracks import ANALYSABLE, ORIGINAL_DELETED, AnalysisStatus, TrackStatus
from watify.search_index import refresh_search_documents
from watify.storage import Storage
from watify.tracks.processing import ms_since

logger = structlog.stdlib.get_logger("watify.tracks")

# Retries of `tracks.analyze_track` and the first delay: 30, 60, 120 s (±20 %), under the
# worker's stay-up horizon, so a worker about to exit waits for them.
ANALYZE_RETRIES: Final = 3
ANALYZE_RETRY_BASE_SECONDS: Final = 30.0
KEEP_SUCCESSFUL_ORIGINAL_FOR: Final = timedelta(hours=1)
KEEP_FAILED_ORIGINAL_FOR: Final = timedelta(days=7)
ERROR_CHARS: Final = 500


@dataclass(frozen=True)
class AnalysisRecord:
    """An analyzer's result with the analyzer that produced it (D-005: every row says which)."""

    analyzer: str
    model_id: str
    model_version: str
    result: AnalysisResult
    # Milliseconds per stage around the analyzer (download), logged by `analyze_track`.
    stage_ms: dict[str, int] | None = None


@dataclass(frozen=True)
class TrackToAnalyse:
    track_id: UUID
    original_key: str
    # The whole original's pass-1 loudness the transcoder stored; None when not measured.
    original_loudness_lufs: float | None


class TrackAnalyser(Protocol):
    async def analyse(self, track: TrackToAnalyse) -> AnalysisRecord:
        """Analyse the original; raise to have the job retried."""
        ...


class OriginalAnalyser:
    """The worker's `TrackAnalyser`: downloads the original, runs the active analyzer."""

    def __init__(self, storage: Storage, analyzer: Analyzer) -> None:
        self.storage = storage
        self.analyzer = analyzer

    async def analyse(self, track: TrackToAnalyse) -> AnalysisRecord:
        return await asyncio.to_thread(self.analyse_sync, track)

    def analyse_sync(self, track: TrackToAnalyse) -> AnalysisRecord:
        with tempfile.TemporaryDirectory(prefix="watify-analysis-") as tmp:
            original = Path(tmp) / "original"
            started = time.perf_counter()
            if not self.storage.download_file(track.original_key, original):
                raise FileNotFoundError(f"the original of track {track.track_id} is missing")
            download_ms = ms_since(started)
            return analysis_record(
                self.analyzer, original, track.original_loudness_lufs, {"download": download_ms}
            )


def analysis_record(
    analyzer: Analyzer,
    original: Path,
    loudness_lufs: float | None,
    stage_ms: dict[str, int] | None = None,
) -> AnalysisRecord:
    """Run the analyzer; the stored loudness is the whole original's pass 1 (D-045) when
    the transcoder measured one, else the analyzer's own estimate."""
    result = analyzer.analyze(original)
    if loudness_lufs is not None and math.isfinite(loudness_lufs):
        result = replace(result, loudness_lufs=loudness_lufs)
    return AnalysisRecord(
        analyzer=analyzer.name,
        model_id=analyzer.model_id,
        model_version=analyzer.model_version,
        result=result,
        stage_ms=stage_ms,
    )


_TRACK = text(
    "SELECT t.status, f.storage_key, f.object_deleted_at, f.delete_after, f.loudness_lufs, "
    "EXISTS (SELECT 1 FROM track_analysis a WHERE a.track_id = t.id "
    "AND a.model_version = :version) AS analysed "
    "FROM tracks t LEFT JOIN track_files f ON f.track_id = t.id AND f.kind = 'original' "
    "WHERE t.id = :id"
)
# A successful retry can shorten the deadline; every earlier deadline still holds.
_SUCCESSFUL_ORIGINAL_CLOCK = text(
    "UPDATE track_files SET delete_after = least(delete_after, statement_timestamp() + :keep) "
    "WHERE track_id = :id AND kind = 'original' AND storage_key IS NOT NULL "
    "AND object_deleted_at IS NULL"
)
_FAILED_ORIGINAL_CLOCK = text(
    "UPDATE track_files SET delete_after = coalesce(delete_after, statement_timestamp() + :keep) "
    "WHERE track_id = :id AND kind = 'original' AND storage_key IS NOT NULL "
    "AND object_deleted_at IS NULL"
)
_RECORD_FAILURE = text(
    "INSERT INTO track_analysis_failures (track_id, model_version, attempts, error) "
    "VALUES (:id, :version, :attempts, :error) "
    "ON CONFLICT (track_id, model_version) DO UPDATE SET attempts = excluded.attempts, "
    "error = excluded.error, failed_at = now()"
)
CLEAR_FAILURE = text(
    "DELETE FROM track_analysis_failures WHERE track_id = :id AND model_version = :version"
)


async def analyze_track(
    sessions: async_sessionmaker[AsyncSession],
    analyser: TrackAnalyser,
    track_id: UUID,
    *,
    model_version: str,
    last_attempt: bool,
    attempt: int = 0,
) -> AnalysisStatus | None:
    """Analyse one track; returns its analysis status after (None: deleted or no stream)."""
    started = time.perf_counter()
    key = str(track_id)
    log = logger.bind(track_id=key, model_version=model_version, attempt=attempt)
    async with sessions() as session:
        row = (await session.execute(_TRACK, {"id": track_id, "version": model_version})).first()
        if row is None:
            return None
        if row.analysed:
            if row.delete_after is None:
                await start_successful_original_clock(session, track_id)
                await session.commit()
            return AnalysisStatus.DONE
        if TrackStatus(row.status) not in ANALYSABLE:
            log.info("track not analysed: it has no stream", status=row.status)
            return None
        if row.storage_key is None or row.object_deleted_at is not None:
            await record_failure(session, track_id, model_version, attempt, ORIGINAL_DELETED)
            await session.commit()
            log.warning("track analysis failed", error=ORIGINAL_DELETED, total_ms=ms_since(started))
            return AnalysisStatus.FAILED
        job = TrackToAnalyse(track_id, row.storage_key, row.loudness_lufs)

    try:
        record = await analyser.analyse(job)
    except Exception as error:
        log.warning(
            "track analysis attempt failed",
            last_attempt=last_attempt,
            total_ms=ms_since(started),
            exc_info=True,
        )
        if last_attempt:
            async with sessions() as session:
                if await still_there(session, track_id):
                    message = f"{type(error).__name__}: {error}"[:ERROR_CHARS]
                    await record_failure(session, track_id, model_version, attempt, message)
                    await session.commit()
            log.error("track analysis failed", error=type(error).__name__)
        raise

    analysed_ms = ms_since(started)
    async with sessions() as session:
        if not await still_there(session, track_id):
            return None
        await record_analysis(session, track_id, record)
        await session.execute(CLEAR_FAILURE, {"id": track_id, "version": model_version})
        await start_successful_original_clock(session, track_id)
        await refresh_search_documents(session, [track_id], model_version)
        await session.commit()
    result = record.result
    # One line per finished job with every stage, to time the worker where it runs (D-051).
    log.info(
        "track analysis stored",
        analyzer=record.analyzer,
        bpm=result.bpm,
        top_genre=result.top_genre,
        stage_ms={**(record.stage_ms or {}), "analyze": result.analysis_ms},
        analyzer_stage_ms=result.stage_ms,
        store_ms=ms_since(started) - analysed_ms,
        total_ms=ms_since(started),
    )
    return AnalysisStatus.DONE


async def still_there(session: AsyncSession, track_id: UUID) -> bool:
    """Lock the track against deletion until the commit (the rows below reference it)."""
    found = await session.execute(
        text("SELECT 1 FROM tracks WHERE id = :id FOR KEY SHARE"), {"id": track_id}
    )
    return found.first() is not None


async def start_successful_original_clock(session: AsyncSession, track_id: UUID) -> None:
    """Set or shorten the successful-analysis deadline in the caller's transaction."""
    await session.execute(
        _SUCCESSFUL_ORIGINAL_CLOCK, {"id": track_id, "keep": KEEP_SUCCESSFUL_ORIGINAL_FOR}
    )


async def record_failure(
    session: AsyncSession, track_id: UUID, model_version: str, attempt: int, error: str
) -> None:
    await session.execute(
        _RECORD_FAILURE,
        {"id": track_id, "version": model_version, "attempts": attempt + 1, "error": error},
    )
    await session.execute(
        _FAILED_ORIGINAL_CLOCK, {"id": track_id, "keep": KEEP_FAILED_ORIGINAL_FOR}
    )


_UPSERT_ANALYSIS = text(
    "INSERT INTO track_analysis (track_id, analyzer, model_id, model_version, bpm, "
    "bpm_confidence, octave_flag, key, scale, loudness_lufs, genres, top_genre, top_style, "
    "analysis_ms) VALUES (:id, :analyzer, :model_id, :model_version, :bpm, :bpm_confidence, "
    ":octave_flag, :key, :scale, :loudness, CAST(:genres AS jsonb), :top_genre, :top_style, "
    ":analysis_ms) ON CONFLICT (track_id, analyzer, model_version) DO UPDATE SET "
    "model_id = excluded.model_id, bpm = excluded.bpm, "
    "bpm_confidence = excluded.bpm_confidence, octave_flag = excluded.octave_flag, "
    "key = excluded.key, scale = excluded.scale, loudness_lufs = excluded.loudness_lufs, "
    "genres = excluded.genres, top_genre = excluded.top_genre, "
    "top_style = excluded.top_style, analysis_ms = excluded.analysis_ms, created_at = now()"
)

# One embedding table per model family (D-014), chosen by the analyzer's `model_id`.
EMBEDDING_UPSERTS: Final = {
    "discogs-effnet-bs64-1": text(
        "INSERT INTO track_embeddings_discogs_effnet (track_id, model_version, embedding) "
        "VALUES (:id, :model_version, CAST(:embedding AS halfvec)) "
        "ON CONFLICT (track_id, model_version) DO UPDATE SET "
        "embedding = excluded.embedding, created_at = now()"
    ),
}


def vector_literal(values: Sequence[float]) -> str:
    """pgvector's text form, `[0.1,0.2,...]`."""
    return "[" + ",".join(repr(float(v)) for v in values) + "]"


async def record_analysis(session: AsyncSession, track_id: UUID, record: AnalysisRecord) -> None:
    result = record.result
    genres = [{"genre": s.genre, "style": s.style, "score": s.score} for s in result.styles]
    await session.execute(
        _UPSERT_ANALYSIS,
        {
            "id": track_id,
            "analyzer": record.analyzer,
            "model_id": record.model_id,
            "model_version": record.model_version,
            "bpm": result.bpm,
            "bpm_confidence": result.bpm_confidence,
            "octave_flag": result.octave_flag,
            "key": result.key,
            "scale": result.scale,
            "loudness": result.loudness_lufs,
            "genres": json.dumps(genres),
            "top_genre": result.top_genre,
            "top_style": result.top_style,
            "analysis_ms": result.analysis_ms,
        },
    )
    if result.embedding is None:
        return
    upsert = EMBEDDING_UPSERTS.get(record.model_id)
    if upsert is None:
        raise ValueError(f"no embedding table for model {record.model_id!r}")
    await session.execute(
        upsert,
        {
            "id": track_id,
            "model_version": record.model_version,
            "embedding": vector_literal(result.embedding),
        },
    )
