"""Shared write protocol for likes, account erasure and the nightly recount."""

from collections.abc import Sequence
from uuid import UUID

from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

_WRITE_LOCK = text("SELECT pg_advisory_xact_lock(hashtextextended('watify.track_stats', 0))")

_LIKE_DELTA = text(
    """
    INSERT INTO track_stats (track_id, like_count, updated_at)
    SELECT id, CASE
      WHEN EXISTS (SELECT 1 FROM track_stats s WHERE s.track_id = ids.id) THEN 0
      ELSE (SELECT count(*) FROM likes l WHERE l.track_id = ids.id)
    END, statement_timestamp()
    FROM unnest(:ids) AS ids(id)
    ON CONFLICT (track_id) DO UPDATE SET
      like_count = greatest(track_stats.like_count + :delta, 0),
      updated_at = EXCLUDED.updated_at
    """
).bindparams(bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True))))


async def lock_writes(session: AsyncSession) -> None:
    """Take this before row locks, and before the statement that snapshots the likes.

    Normal track deletion only cascades. Writers pin the track parents before touching
    their likes or stats, so a concurrent delete either goes first or waits to cascade.
    """
    await session.execute(_WRITE_LOCK)


async def apply_like_delta(session: AsyncSession, track_ids: Sequence[UUID], delta: int) -> None:
    """Apply one real change per track. Bootstrap a missing row from the remaining likes."""
    if track_ids:
        await session.execute(_LIKE_DELTA, {"ids": list(track_ids), "delta": delta})
