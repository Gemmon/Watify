"""Queue tasks for tracks (#9): processing an upload and deleting stale drafts.

- `tracks.process_track` (payload `{"track_id": "<uuid>"}`, idempotency key the track
  id) is enqueued by `POST /tracks/{id}/complete`; see `watify.tracks.processing`.
- `tracks.delete_stale_drafts` is a periodic job (`queue.PERIODIC_JOBS`): drafts never
  completed within 24 hours are deleted together with their objects.
- `tracks.requeue_uploaded` (periodic, #10): a track `uploaded` with no waiting or
  running `tracks.process_track` job (it was completed while no processor existed, or
  its job was lost) gets a new job.
- `tracks.delete_expired_originals` (periodic, #10): originals past `delete_after`
  (7 days after processing, D-016) are deleted; the row stays, without its key, so its
  hash and fingerprint keep working for duplicate detection (D-019).
"""

import asyncio
from datetime import timedelta
from typing import Final
from uuid import UUID

import structlog
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue
from watify.domain.tracks import DRAFT_TTL
from watify.storage import Storage, track_prefix
from watify.tracks.processing import make_processor, process_track
from watify.tracks.service import PROCESS_TRACK

logger = structlog.stdlib.get_logger("watify.tracks")

PROCESS_RETRIES: Final = 3
STALE_DRAFTS_BATCH: Final = 100

_STALE_DRAFTS = text(
    "SELECT id FROM tracks WHERE status = 'draft' AND created_at < now() - :ttl "
    "ORDER BY created_at LIMIT :limit FOR UPDATE SKIP LOCKED"
)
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
    )
    return status.value if status is not None else None


async def delete_stale_drafts(session: AsyncSession, storage: Storage) -> int:
    """Delete drafts older than DRAFT_TTL and their objects, in batches; returns how many.

    Each batch locks its rows, deletes the objects, then the rows, and commits, so a
    `complete` racing with it waits for the batch, and a crash repeats only that batch.
    """
    deleted = 0
    while True:
        ids: list[UUID] = list(
            (
                await session.execute(
                    _STALE_DRAFTS, {"ttl": DRAFT_TTL, "limit": STALE_DRAFTS_BATCH}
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
    """Periodic job: drafts never completed within 24 hours go, with their objects."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await delete_stale_drafts(session, Storage(resources.settings))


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
    """Periodic job: originals are kept 7 days after processing, then deleted (D-016)."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await delete_expired_originals(session, Storage(resources.settings))
