"""Backfill: analyse existing tracks with another analyzer version (#13, D-060).

`analysis.backfill` (payload `{"version": "2", "batch_size": 50}`) is started by an admin
(`POST /admin/analysis/backfill`). Each run takes the next `batch_size` eligible tracks,
analyses them from their **stream file** (`stream.m4a`; originals are temporary, D-090),
stores the `track_analysis` and embedding rows of `version` beside the active version's,
and, while tracks remain, queues itself again (one waiting job per version).

- **Resumable and idempotent.** There is no cursor: what is left is "no row of `version` and
  no failure of `version`", so a crashed or repeated run continues where the data says, and
  a track that has its row is never read again.
- **Reads do not change** until `ACTIVE_ANALYZER_VERSION` moves (`watify.analysis.reads`).
  The search documents are refreshed here only when `version` already is the active one;
  after the switch, run `search.reindex_all_tracks`.
- **A failing track** gets a `track_analysis_failures` row of `version` (so the backfill moves
  on) and is counted; delete that row to have the next run try it again.
- Loudness is the original's pass-1 value that the transcoder stored (D-045); the row stays
  after the original is gone.
"""

import asyncio
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol
from uuid import UUID

import structlog
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from watify import queue
from watify.analysis.backlog import (
    BACKFILL_ANALYSIS,
    DEFAULT_BATCH_SIZE,
    next_batch,
    remaining,
)
from watify.analysis.base import Analyzer
from watify.analysis.registry import analyzer_for
from watify.search_index import refresh_search_documents
from watify.storage import Storage, stream_key
from watify.tracks.analyze import (
    CLEAR_FAILURE,
    ERROR_CHARS,
    AnalysisRecord,
    analysis_record,
    record_analysis,
    record_failure,
    start_successful_original_clock,
    still_there,
)

logger = structlog.stdlib.get_logger("watify.tracks")


class StreamAnalyser(Protocol):
    async def analyse(self, track_id: UUID, loudness_lufs: float | None) -> AnalysisRecord:
        """Analyse the track's stream with the backfill's analyzer; raise on failure."""
        ...


class StorageStreamAnalyser:
    """The worker's `StreamAnalyser`: downloads `stream.m4a`, runs the analyzer."""

    def __init__(self, storage: Storage, analyzer: Analyzer) -> None:
        self.storage = storage
        self.analyzer = analyzer

    async def analyse(self, track_id: UUID, loudness_lufs: float | None) -> AnalysisRecord:
        return await asyncio.to_thread(self._analyse_sync, track_id, loudness_lufs)

    def _analyse_sync(self, track_id: UUID, loudness_lufs: float | None) -> AnalysisRecord:
        with tempfile.TemporaryDirectory(prefix="watify-backfill-") as tmp:
            stream = Path(tmp) / "stream.m4a"
            if not self.storage.download_file(stream_key(str(track_id)), stream):
                raise FileNotFoundError(f"the stream of track {track_id} is missing")
            return analysis_record(self.analyzer, stream, loudness_lufs)


@dataclass(frozen=True)
class BatchResult:
    analysed: int
    failed: int
    remaining: int


async def backfill_batch(
    sessions: async_sessionmaker[AsyncSession],
    analyser: StreamAnalyser,
    version: str,
    batch_size: int,
    *,
    active_version: str,
) -> BatchResult:
    """Analyse the next `batch_size` tracks lacking `version`; commits track by track."""
    async with sessions() as session:
        todo = await next_batch(session, version, batch_size)
    log = logger.bind(model_version=version)
    analysed = failed = 0
    for row in todo:
        track_id: UUID = row.id
        try:
            record = await analyser.analyse(track_id, row.loudness_lufs)
            if record.model_version != version:
                raise ValueError(f"analyzer is version {record.model_version!r}, not {version!r}")
        except Exception as error:
            log.warning("backfill analysis failed", track_id=str(track_id), exc_info=True)
            async with sessions() as session:
                if await still_there(session, track_id):
                    message = f"{type(error).__name__}: {error}"[:ERROR_CHARS]
                    await record_failure(session, track_id, version, 0, message)
                    await session.commit()
            failed += 1
            continue
        async with sessions() as session:
            if not await still_there(session, track_id):
                continue
            await record_analysis(session, track_id, record)
            await session.execute(CLEAR_FAILURE, {"id": track_id, "version": version})
            if version == active_version:
                # This can fill in a lost initial analysis. It completes the original's
                # lifecycle as well, even though the backfill analysed the stream.
                await start_successful_original_clock(session, track_id)
                await refresh_search_documents(session, [track_id], version)
            await session.commit()
        analysed += 1
    async with sessions() as session:
        left = await remaining(session, version)
    log.info("backfill batch done", analysed=analysed, failed=failed, remaining=left)
    return BatchResult(analysed, failed, left)


@queue.task(BACKFILL_ANALYSIS, retries=1, priority=queue.BACKGROUND_PRIORITY - 10)
async def backfill_analysis(
    context: queue.JobContext, version: str, batch_size: int = DEFAULT_BATCH_SIZE
) -> dict[str, int]:
    """Job: one batch of the backfill of `version`, then the next job while tracks remain."""
    resources = queue.resources(context)
    settings = resources.settings
    analyzer = analyzer_for(version, settings.analyzer_models_dir)
    result = await backfill_batch(
        resources.sessionmaker,
        StorageStreamAnalyser(Storage(settings), analyzer),
        version,
        batch_size,
        active_version=settings.active_analyzer_version,
    )
    if result.remaining and result.analysed + result.failed:
        async with resources.sessionmaker() as session:
            await queue.enqueue(
                session,
                BACKFILL_ANALYSIS,
                {"version": version, "batch_size": batch_size},
                idempotency_key=version,
            )
            await session.commit()
    return {"analysed": result.analysed, "failed": result.failed, "remaining": result.remaining}
