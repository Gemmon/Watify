"""What an analyzer-version backfill still has to do (#13, D-059).

A track is in the backlog of `version` when it has a stream and neither an analysis row nor a
recorded failure of that version. There is no cursor: the data says what is left, so a
backfill is resumable and idempotent. Light on imports, so the admin endpoint can use it;
the job itself is `watify.tracks.backfill`.
"""

from typing import Final

from sqlalchemy import Row, bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.types import Text

from watify.domain.tracks import ANALYSABLE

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
    "WHERE x.track_id = t.id AND x.model_version = :version)"
)
# Only the constant `_TODO` is interpolated; every value is bound.
# nosemgrep: avoid-sqlalchemy-text
_NEXT = text(f"SELECT t.id, f.loudness_lufs {_TODO} ORDER BY t.id LIMIT :limit").bindparams(
    bindparam("statuses", type_=ARRAY(Text()))
)
# nosemgrep: avoid-sqlalchemy-text
_COUNT = text(f"SELECT count(*) {_TODO}").bindparams(bindparam("statuses", type_=ARRAY(Text())))


async def next_batch(session: AsyncSession, version: str, limit: int) -> list[Row[tuple[object]]]:
    """The next `limit` tracks (`id`, the original's stored `loudness_lufs`) lacking `version`."""
    params = {"statuses": _STATUSES, "version": version, "limit": limit}
    return list((await session.execute(_NEXT, params)).all())


async def remaining(session: AsyncSession, version: str) -> int:
    """How many tracks still lack an analysis (or a recorded failure) of `version`."""
    params = {"statuses": _STATUSES, "version": version}
    return int((await session.execute(_COUNT, params)).scalar_one())
