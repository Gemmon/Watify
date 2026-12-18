"""What an analyzer-version backfill still has to do (#13, D-060).

A track with a stream is eligible for `version` until analysis succeeds or records a failure
for that version. An `original_deleted` failure still allows analysis from the stream (D-090).
The data says what is left, so backfill is resumable and idempotent. The admin endpoint reads
the backlog here and `watify.tracks.backfill` runs the job itself.
"""

from typing import Final

from sqlalchemy import Row, bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.types import Text

from watify.domain.tracks import ANALYSABLE, ORIGINAL_DELETED

BACKFILL_ANALYSIS: Final = "analysis.backfill"
DEFAULT_BATCH_SIZE: Final = 50
MAX_BATCH_SIZE: Final = 500

_STATUSES: Final = sorted(status.value for status in ANALYSABLE)
_TODO: Final = (
    "FROM tracks t LEFT JOIN track_files f ON f.track_id = t.id AND f.kind = 'original' "
    "WHERE t.status = ANY(:statuses) "
    "AND NOT EXISTS (SELECT 1 FROM track_analysis a "
    "WHERE a.track_id = t.id AND a.model_version = :version) "
    "AND NOT EXISTS (SELECT 1 FROM track_analysis_failures x "
    "WHERE x.track_id = t.id AND x.model_version = :version "
    "AND x.error IS DISTINCT FROM :original_deleted)"
)
_PARAMS: Final = (
    bindparam("statuses", type_=ARRAY(Text())),
    bindparam("original_deleted", ORIGINAL_DELETED, type_=Text()),
)
# Only the constant `_TODO` is interpolated; every value is bound.
# nosemgrep: avoid-sqlalchemy-text
_NEXT = text(f"SELECT t.id, f.loudness_lufs {_TODO} ORDER BY t.id LIMIT :limit").bindparams(
    *_PARAMS
)
# nosemgrep: avoid-sqlalchemy-text
_COUNT = text(f"SELECT count(*) {_TODO}").bindparams(*_PARAMS)


async def next_batch(session: AsyncSession, version: str, limit: int) -> list[Row[tuple[object]]]:
    """The next `limit` tracks (`id`, the original's stored `loudness_lufs`) lacking `version`."""
    params = {"statuses": _STATUSES, "version": version, "limit": limit}
    return list((await session.execute(_NEXT, params)).all())


async def remaining(session: AsyncSession, version: str) -> int:
    """How many tracks are still eligible for backfill of `version`."""
    params = {"statuses": _STATUSES, "version": version}
    return int((await session.execute(_COUNT, params)).scalar_one())
