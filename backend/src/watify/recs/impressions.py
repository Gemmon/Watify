"""Impressions and clicks of the recommendation shelves (#25, D-021, D-058).

An impression is one track shown to a signed-in user on a shelf at a position
(`rec_impressions`, written when the shelf is served). A click is not stored twice: the
client plays the track with the listen `source` `recs:<shelf>`, and an impression counts as
clicked when the same user starts that track from that shelf within `ATTRIBUTION_WINDOW`
after it was shown (server time on both sides: `shown_at` and the event's `received_at`).
"""

from collections.abc import Sequence
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Final
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.domain.listens import RETENTION
from watify.domain.recs import Shelf

ATTRIBUTION_WINDOW: Final = timedelta(hours=24)

_INSERT = text(
    "INSERT INTO rec_impressions (user_id, shelf, position, track_id) "
    "SELECT :user, :shelf, i.ord - 1, i.track_id "
    "FROM unnest(CAST(:ids AS uuid[])) WITH ORDINALITY AS i(track_id, ord)"
)


async def log_impressions(
    session: AsyncSession, user_id: UUID, shelf: Shelf, track_ids: Sequence[UUID]
) -> None:
    """One row per shown track, positions from 0 in answer order; the caller commits."""
    if track_ids:
        await session.execute(
            _INSERT, {"user": user_id, "shelf": shelf.value, "ids": list(track_ids)}
        )


@dataclass(frozen=True)
class ShelfStats:
    shelf: str
    impressions: int
    users: int
    clicked: int  # impressions followed by a play from that shelf within the window

    @property
    def click_through_rate(self) -> float:
        return self.clicked / self.impressions if self.impressions else 0.0


_STATS = text(
    """
    SELECT r.shelf, count(*) AS impressions, count(DISTINCT r.user_id) AS users,
           count(*) FILTER (WHERE EXISTS (
             SELECT 1 FROM listen_events le
             WHERE le.user_id = r.user_id AND le.track_id = r.track_id
               AND le.event = 'start' AND le.source = 'recs:' || r.shelf
               AND le.received_at >= r.shown_at
               AND le.received_at < r.shown_at + :window)) AS clicked
    FROM rec_impressions r
    WHERE r.shown_at >= :since
    GROUP BY r.shelf ORDER BY r.shelf
    """
)


async def shelf_stats(session: AsyncSession, since: datetime) -> list[ShelfStats]:
    """Impressions, distinct users and clicked impressions per shelf since `since`."""
    rows = (await session.execute(_STATS, {"since": since, "window": ATTRIBUTION_WINDOW})).all()
    return [ShelfStats(row.shelf, row.impressions, row.users, row.clicked) for row in rows]


_DELETE_OLD = text("DELETE FROM rec_impressions WHERE shown_at < now() - :retention")


async def delete_old_impressions(session: AsyncSession) -> int:
    """Drop impressions older than the listen events' 180 days; the caller commits."""
    result = await session.execute(_DELETE_OLD, {"retention": RETENTION})
    return int(result.rowcount)  # pyright: ignore[reportAttributeAccessIssue, reportUnknownMemberType, reportUnknownArgumentType]
