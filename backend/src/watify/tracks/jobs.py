"""Queue tasks for tracks (#9): processing and analysing an upload, deleting stale drafts.

- `tracks.process_track` (payload `{"track_id": "<uuid>"}`, idempotency key the track
  id) is enqueued by `POST /tracks/{id}/complete`; see `watify.tracks.processing`.
- `tracks.analyze_track` (same payload and key) is enqueued by `process_track` in the
  transaction that makes the track ready (D-051); see `watify.tracks.analyze`.
- `tracks.finish_upload` (same payload and key) is enqueued with a delay for every draft
  and repeats itself until the file has arrived or cannot arrive any more: it finishes an
  upload whose client is gone (D-074, `watify.tracks.arrival`).
- `tracks.delete_stale_drafts` is a periodic job (`queue.PERIODIC_JOBS`): it finishes every
  draft whose file arrived unnoticed, then deletes drafts that did not arrive within 24
  hours together with their objects, and what was still stored for a discarded draft
  (D-075, `watify.tracks.editing`).
- `tracks.requeue_uploaded` (periodic, #10): a track `uploaded` with no waiting or
  running `tracks.process_track` job (it was completed while no processor existed, or
  its job was lost) gets a new job.
- `tracks.requeue_unanalysed` (periodic, D-051): a track with a stream and its original,
  but no analysis or recorded failure of the active version and no waiting or running
  `tracks.analyze_track` job, gets a new job.
- `tracks.delete_expired_originals` (periodic, #10): originals past `delete_after`
  (7 days after the analysis ended, D-016, D-051) are deleted; the row stays, without its
  key, so its hash stays recorded (D-062: no duplicate detection).
"""

import asyncio
from collections.abc import Collection
from datetime import timedelta
from typing import Final
from uuid import UUID

import structlog
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue
from watify.analysis.registry import make_analyzer
from watify.domain.tracks import DRAFT_TTL, UPLOAD_IN_FLIGHT
from watify.storage import Storage, track_prefix
from watify.tracks.analyze import (
    ANALYZE_RETRIES,
    ANALYZE_RETRY_BASE_SECONDS,
    OriginalAnalyser,
    analyze_track,
)
from watify.tracks.arrival import finish_arrived_uploads, look_for_upload
from watify.tracks.covers import PROCESS_COVER, process_cover
from watify.tracks.deletion import purge_deleted
from watify.tracks.editing import delete_discarded
from watify.tracks.processing import make_processor, process_track
from watify.tracks.service import ANALYZE_TRACK, FINISH_UPLOAD, PROCESS_TRACK

logger = structlog.stdlib.get_logger("watify.tracks")

PROCESS_RETRIES: Final = 3
STALE_DRAFTS_BATCH: Final = 100

# The other conditions spare a draft whose link was renewed late and may still be used, and
# one whose owner pressed Upload just now.
_STALE_DRAFTS = text(
    "SELECT id FROM tracks WHERE status = 'draft' AND created_at < now() - :ttl "
    "AND upload_expires_at < now() - :in_flight "
    "AND (details_pending OR updated_at < now() - :in_flight) "
    "AND NOT (id = ANY(:keep)) "
    "ORDER BY created_at LIMIT :limit FOR UPDATE SKIP LOCKED"
).bindparams(bindparam("keep", type_=ARRAY(PG_UUID(as_uuid=True))))
_DELETE_DRAFTS = text("DELETE FROM tracks WHERE id = ANY(:ids) AND status = 'draft'").bindparams(
    bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True)))
)


@queue.task(PROCESS_TRACK, retries=PROCESS_RETRIES)
async def process_track_job(context: queue.JobContext, track_id: str) -> str | None:
    """Job: process one uploaded track (idempotent; see `watify.tracks.processing`)."""
    resources = queue.resources(context)
    storage = Storage(resources.settings)
    status = await process_track(
        resources.sessionmaker,
        storage,
        make_processor(resources.settings, storage),
        UUID(track_id),
        last_attempt=context.job.attempts >= PROCESS_RETRIES,
        attempt=context.job.attempts,
    )
    return status.value if status is not None else None


@queue.task(
    ANALYZE_TRACK,
    retries=ANALYZE_RETRIES,
    base_seconds=ANALYZE_RETRY_BASE_SECONDS,
    priority=queue.BACKGROUND_PRIORITY,
)
async def analyze_track_job(context: queue.JobContext, track_id: str) -> str | None:
    """Job: analyse one ready track (idempotent; see `watify.tracks.analyze`)."""
    resources = queue.resources(context)
    settings = resources.settings
    status = await analyze_track(
        resources.sessionmaker,
        OriginalAnalyser(Storage(settings), make_analyzer(settings)),
        UUID(track_id),
        model_version=settings.active_analyzer_version,
        last_attempt=context.job.attempts >= ANALYZE_RETRIES,
        attempt=context.job.attempts,
    )
    return status.value if status is not None else None


@queue.task(FINISH_UPLOAD, priority=queue.CHECK_PRIORITY)
async def finish_upload_job(context: queue.JobContext, track_id: str) -> str | None:
    """Job: finish a draft whose file has arrived, or look again later."""
    resources = queue.resources(context)
    found = await look_for_upload(
        resources.sessionmaker, Storage(resources.settings), UUID(track_id)
    )
    return found.value if found is not None else None


async def delete_stale_drafts(
    session: AsyncSession, storage: Storage, keep: Collection[UUID] = ()
) -> int:
    """Delete drafts older than DRAFT_TTL and their objects, in batches; returns how many.

    Drafts in `keep` stay: their arrival could not be checked, so they may hold a finished upload.

    Each batch locks its rows, deletes the objects, then the rows, and commits, so a
    `complete` racing with it waits for the batch, and a crash repeats only that batch.
    """
    deleted = 0
    while True:
        ids: list[UUID] = list(
            (
                await session.execute(
                    _STALE_DRAFTS,
                    {
                        "ttl": DRAFT_TTL,
                        "in_flight": UPLOAD_IN_FLIGHT,
                        "limit": STALE_DRAFTS_BATCH,
                        "keep": list(keep),
                    },
                )
            ).scalars()
        )
        if not ids:
            return deleted
        for track_id in ids:
            await asyncio.to_thread(storage.delete_prefix, track_prefix(str(track_id)))
        await session.execute(_DELETE_DRAFTS, {"ids": ids})
        await session.commit()
        deleted += len(ids)
        logger.info("stale drafts deleted", count=len(ids))


@queue.task("tracks.delete_stale_drafts")
async def delete_stale_drafts_job(context: queue.JobContext) -> int:
    """Periodic job: finish what has arrived, then delete drafts older than 24 hours.

    One job, so that an upload is never deleted because finishing it failed: a draft whose
    storage check failed is kept until a later run, and the other drafts are still cleaned up.
    """
    resources = queue.resources(context)
    storage = Storage(resources.settings)
    unchecked: set[UUID] = set()
    await finish_arrived_uploads(resources.sessionmaker, storage, unchecked)
    async with resources.sessionmaker() as session:
        deleted = await delete_stale_drafts(session, storage, keep=unchecked)
        await delete_discarded(session, storage)
    return deleted


REQUEUE_AFTER: Final = timedelta(minutes=5)
EXPIRED_ORIGINALS_BATCH: Final = 100

_STUCK_UPLOADED = text(
    "SELECT t.id FROM tracks t WHERE t.status = 'uploaded' AND t.updated_at < now() - :age "
    "AND NOT EXISTS (SELECT 1 FROM procrastinate_jobs j "
    "WHERE j.task_name = :kind AND j.args->>'track_id' = t.id::text "
    "AND j.status IN ('todo', 'doing')) ORDER BY t.updated_at"
)


async def requeue_uploaded(session: AsyncSession, *, age: timedelta = REQUEUE_AFTER) -> int:
    """Enqueue `tracks.process_track` for tracks stuck in `uploaded`; returns how many."""
    ids = list(
        (await session.execute(_STUCK_UPLOADED, {"age": age, "kind": PROCESS_TRACK})).scalars()
    )
    added = 0
    for track_id in ids:
        job = await queue.enqueue(
            session, PROCESS_TRACK, {"track_id": str(track_id)}, idempotency_key=str(track_id)
        )
        added += job is not None
    await session.commit()
    if added:
        logger.info("uploaded tracks enqueued again", count=added)
    return added


@queue.task("tracks.requeue_uploaded")
async def requeue_uploaded_job(context: queue.JobContext) -> int:
    """Periodic job: tracks left `uploaded` without a job get one."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await requeue_uploaded(session)


_UNANALYSED = text(
    "SELECT t.id FROM tracks t JOIN track_files f ON f.track_id = t.id AND f.kind = 'original' "
    "WHERE t.status IN ('ready', 'published', 'held_for_review', 'removed') "
    "AND t.updated_at < now() - :age "
    "AND f.storage_key IS NOT NULL AND f.object_deleted_at IS NULL "
    "AND NOT EXISTS (SELECT 1 FROM track_analysis a "
    "WHERE a.track_id = t.id AND a.model_version = :version) "
    "AND NOT EXISTS (SELECT 1 FROM track_analysis_failures x "
    "WHERE x.track_id = t.id AND x.model_version = :version) "
    "AND NOT EXISTS (SELECT 1 FROM procrastinate_jobs j "
    "WHERE j.task_name = :kind AND j.args->>'track_id' = t.id::text "
    "AND j.status IN ('todo', 'doing')) ORDER BY t.updated_at"
)


async def requeue_unanalysed(
    session: AsyncSession, model_version: str, *, age: timedelta = REQUEUE_AFTER
) -> int:
    """Enqueue `tracks.analyze_track` for ready tracks whose job was lost; returns how many."""
    params = {"age": age, "version": model_version, "kind": ANALYZE_TRACK}
    ids = list((await session.execute(_UNANALYSED, params)).scalars())
    added = 0
    for track_id in ids:
        job = await queue.enqueue(
            session, ANALYZE_TRACK, {"track_id": str(track_id)}, idempotency_key=str(track_id)
        )
        added += job is not None
    await session.commit()
    if added:
        logger.info("unanalysed tracks enqueued again", count=added)
    return added


@queue.task("tracks.requeue_unanalysed")
async def requeue_unanalysed_job(context: queue.JobContext) -> int:
    """Periodic job: ready tracks without an analysis or an analysis job get a job."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await requeue_unanalysed(session, resources.settings.active_analyzer_version)


_EXPIRED_ORIGINALS = text(
    "SELECT id, storage_key FROM track_files WHERE kind = 'original' "
    "AND delete_after < now() AND storage_key IS NOT NULL AND object_deleted_at IS NULL "
    "ORDER BY delete_after LIMIT :limit FOR UPDATE SKIP LOCKED"
)
_ORIGINALS_DELETED = text(
    "UPDATE track_files SET object_deleted_at = now(), storage_key = NULL WHERE id = ANY(:ids)"
).bindparams(bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True))))


async def delete_expired_originals(session: AsyncSession, storage: Storage) -> int:
    """Delete originals past `delete_after`, in committed batches; returns how many."""
    deleted = 0
    while True:
        rows = (await session.execute(_EXPIRED_ORIGINALS, {"limit": EXPIRED_ORIGINALS_BATCH})).all()
        if not rows:
            return deleted
        for row in rows:
            await asyncio.to_thread(storage.delete, row.storage_key)
        await session.execute(_ORIGINALS_DELETED, {"ids": [row.id for row in rows]})
        await session.commit()
        deleted += len(rows)
        logger.info("expired originals deleted", count=len(rows))


@queue.task("tracks.delete_expired_originals")
async def delete_expired_originals_job(context: queue.JobContext) -> int:
    """Periodic job: originals are kept 7 days after their analysis, then deleted (D-016)."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await delete_expired_originals(session, Storage(resources.settings))


@queue.task("tracks.purge_deleted")
async def purge_deleted_job(context: queue.JobContext) -> int:
    """Periodic job: erase tracks kept after their owners deleted them (#122)."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await purge_deleted(session, Storage(resources.settings))


@queue.task(PROCESS_COVER, priority=1)
async def process_cover_job(context: queue.JobContext, track_id: str) -> bool:
    """Resize a cover the owner changed after upload (#122); someone waits for it."""
    resources = queue.resources(context)
    return await process_cover(resources.sessionmaker, Storage(resources.settings), UUID(track_id))
