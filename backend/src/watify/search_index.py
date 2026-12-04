"""Keeps `tracks.search_document` current (D-020).

The tsvector reads other tables (the uploader's display name, the effective genre and
style), so it cannot be a GENERATED column. Write paths call `refresh_search_documents`
for the tracks they touched, in their own transaction; the reindex jobs
(`search.reindex_owner_tracks` after a display-name change, `search.reindex_all_tracks`
after an analyzer switch) run `reindex_owner_tracks` and `reindex_all_tracks` in the
worker with ACTIVE_ANALYZER_VERSION. All of them call the SQL function
`refresh_search_document(track_ids, active_model_version)` from the baseline migration.

    await enqueue_and_wake(session, "search.reindex_owner_tracks", {"owner_id": str(user_id)})
"""

from collections.abc import Sequence
from uuid import UUID

from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue

REINDEX_BATCH_SIZE = 500

_REFRESH = text("SELECT refresh_search_document(:track_ids, :active_model_version)").bindparams(
    bindparam("track_ids", type_=ARRAY(PG_UUID(as_uuid=True)))
)

_OWNER_TRACKS = text("SELECT id FROM tracks WHERE owner_id = :owner_id ORDER BY id")

_NEXT_BATCH = text("SELECT id FROM tracks WHERE id > :after ORDER BY id LIMIT :limit")

# The nil UUID sorts before every other uuid, so the first batch starts after it.
_BEFORE_FIRST = UUID(int=0)


async def refresh_search_documents(
    session: AsyncSession, track_ids: Sequence[UUID], active_model_version: str
) -> int:
    """Recompute the search document of `track_ids`; returns how many rows changed.

    Runs in the caller's transaction, so call it after the write it reflects.
    """
    if not track_ids:
        return 0
    result = await session.execute(
        _REFRESH,
        {"track_ids": list(track_ids), "active_model_version": active_model_version},
    )
    return int(result.scalar_one())


async def reindex_owner_tracks(
    session: AsyncSession, owner_id: UUID, active_model_version: str
) -> int:
    """After a display-name change: refresh every track of `owner_id`, then commit."""
    track_ids = list((await session.execute(_OWNER_TRACKS, {"owner_id": owner_id})).scalars())
    updated = await refresh_search_documents(session, track_ids, active_model_version)
    await session.commit()
    return updated


async def reindex_all_tracks(
    session: AsyncSession,
    active_model_version: str,
    batch_size: int = REINDEX_BATCH_SIZE,
) -> int:
    """After an analyzer switch: refresh every track in keyset batches.

    Each batch commits on its own, so row locks stay short and a retry after a crash
    only repeats the batch that was running (the task is idempotent).
    """
    updated = 0
    after = _BEFORE_FIRST
    while True:
        batch: list[UUID] = list(
            (await session.execute(_NEXT_BATCH, {"after": after, "limit": batch_size})).scalars()
        )
        if not batch:
            return updated
        updated += await refresh_search_documents(session, batch, active_model_version)
        await session.commit()
        after = batch[-1]


@queue.task("search.reindex_owner_tracks")
async def reindex_owner_tracks_job(context: queue.JobContext, owner_id: str) -> int:
    """Job: refresh the tracks of `owner_id` (a UUID string) after a display-name change."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await reindex_owner_tracks(
            session, UUID(owner_id), resources.settings.active_analyzer_version
        )


@queue.task("search.reindex_all_tracks")
async def reindex_all_tracks_job(context: queue.JobContext) -> int:
    """Job: refresh every track after an analyzer switch (ACTIVE_ANALYZER_VERSION)."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await reindex_all_tracks(session, resources.settings.active_analyzer_version)
