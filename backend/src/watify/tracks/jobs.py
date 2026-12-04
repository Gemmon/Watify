"""Queue tasks for tracks (#9): processing an upload and deleting stale drafts.

- `tracks.process_track` (payload `{"track_id": "<uuid>"}`, idempotency key the track
  id) is enqueued by `POST /tracks/{id}/complete`; see `watify.tracks.processing`.
- `tracks.delete_stale_drafts` is a periodic job (`queue.PERIODIC_JOBS`): drafts never
  completed within 24 hours are deleted together with their objects.
"""

import asyncio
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
