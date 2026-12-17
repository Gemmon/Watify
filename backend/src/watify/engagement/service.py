"""Likes and listen events on the database (#18, D-042).

Each function runs in the caller's session; the caller commits, except `close_open_starts`,
`roll_up_old_events` and `refresh_track_stats`, which commit themselves (jobs).
"""

from dataclasses import dataclass
from datetime import datetime
from typing import Any, Final
from uuid import UUID

from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify.api.problems import ProblemError
from watify.domain.listens import OPEN_START_TTL, PLAY_THRESHOLD_MS, RETENTION
from watify.tracks import service as tracks
from watify.tracks import stats
from watify.visibility import track_visible, visibility_params

ROLL_UP_BATCH: Final = 10_000


async def like(session: AsyncSession, user_id: UUID, track_id: UUID) -> None:
    """Like a visible track; liking twice changes nothing (404 for an unseen track)."""
    await stats.lock_writes(session)
    # Authentication may have read the caller before an account deletion committed.
    caller = await session.execute(
        text("SELECT id FROM users WHERE id = :user AND status = 'active' FOR KEY SHARE"),
        {"user": user_id},
    )
    if caller.scalar_one_or_none() is None:
        raise ProblemError(
            401, "The account is not active.", headers={"WWW-Authenticate": "Bearer"}
        )
    await tracks.visible_track(session, track_id, user_id, pin=True)
    inserted = await session.execute(
        text(
            "INSERT INTO likes (user_id, track_id) VALUES (:user, :track) "
            "ON CONFLICT (user_id, track_id) DO NOTHING RETURNING track_id"
        ),
        {"user": user_id, "track": track_id},
    )
    if inserted.scalar_one_or_none() is not None:
        await stats.apply_like_delta(session, [track_id], 1)


async def unlike(session: AsyncSession, user_id: UUID, track_id: UUID) -> None:
    """Remove a like; never fails for a missing like, and works on a track gone from view."""
    await stats.lock_writes(session)
    track = await session.execute(
        text("SELECT id FROM tracks WHERE id = :track FOR KEY SHARE"), {"track": track_id}
    )
    if track.scalar_one_or_none() is None:
        return
    removed = await session.execute(
        text("DELETE FROM likes WHERE user_id = :user AND track_id = :track RETURNING track_id"),
        {"user": user_id, "track": track_id},
    )
    if removed.scalar_one_or_none() is not None:
        await stats.apply_like_delta(session, [track_id], -1)


@dataclass(frozen=True)
class LikedTrack:
    track: tracks.Track
    liked_at: datetime


async def list_likes(
    session: AsyncSession,
    user_id: UUID,
    *,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[LikedTrack]:
    """The user's likes, newest first, only tracks the user may see; `limit` rows."""
    keyset = "AND (l.created_at, l.track_id) < (:after_at, :after_id)" if after else ""
    params: dict[str, Any] = {"user": user_id, "limit": limit, **visibility_params(user_id)}
    if after:
        params |= {"after_at": after[0], "after_id": after[1]}
    rows = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {tracks.TRACK_COLUMNS}, l.created_at AS liked_at "
                "FROM likes l JOIN tracks t ON t.id = l.track_id "
                f"WHERE l.user_id = :user AND {track_visible('t')} {keyset} "
                "ORDER BY l.created_at DESC, l.track_id DESC LIMIT :limit"
            ),
            params,
        )
    ).all()
    return [LikedTrack(track=tracks.track_from_row(row), liked_at=row.liked_at) for row in rows]


@dataclass(frozen=True)
class HistoryEntry:
    listen_id: int
    track: tracks.Track
    played_at: datetime


async def list_history(
    session: AsyncSession,
    user_id: UUID,
    *,
    limit: int,
    after: tuple[datetime, int] | None,
) -> list[HistoryEntry]:
    """The user's listening history, newest first (#112, D-068): one entry per `start`
    event of a track the user may still see; starts of the same track in a row are one
    entry, at the latest of them. Raw events older than 180 days are rolled up (FR-108),
    so the history reaches that far back. `limit` rows.

    The window runs over all of the user's visible starts, so a run of repeats is folded
    the same way on every page and a cursor stays valid while new listens arrive.
    """
    keyset = "AND (h.played_at, h.listen_id) < (:after_at, :after_id)" if after else ""
    params: dict[str, Any] = {"user": user_id, "limit": limit, **visibility_params(user_id)}
    if after:
        params |= {"after_at": after[0], "after_id": after[1]}
    rows = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "WITH starts AS ("
                "  SELECT le.id, le.track_id, le.occurred_at, lead(le.track_id) OVER ("
                "    ORDER BY le.occurred_at, le.id) AS next_track_id "
                "  FROM listen_events le JOIN tracks t ON t.id = le.track_id "
                f"  WHERE le.user_id = :user AND le.event = 'start' AND {track_visible('t')}"
                "), h AS ("
                "  SELECT id AS listen_id, track_id, occurred_at AS played_at FROM starts "
                "  WHERE next_track_id IS DISTINCT FROM track_id"
                ") "
                f"SELECT {tracks.TRACK_COLUMNS}, h.listen_id, h.played_at "
                f"FROM h JOIN tracks t ON t.id = h.track_id WHERE true {keyset} "
                "ORDER BY h.played_at DESC, h.listen_id DESC LIMIT :limit"
            ),
            params,
        )
    ).all()
    return [
        HistoryEntry(
            listen_id=row.listen_id, track=tracks.track_from_row(row), played_at=row.played_at
        )
        for row in rows
    ]


@dataclass(frozen=True)
class ListenInput:
    client_event_id: UUID
    track_id: UUID
    event: str
    position_ms: int
    listened_ms: int | None
    reason: str | None
    source: str
    occurred_at: datetime


@dataclass(frozen=True)
class RecordResult:
    accepted: int
    duplicates: int
    ignored: int


# Only constants and fixed code choices are interpolated; user values are bound.
# nosemgrep: avoid-sqlalchemy-text
_VISIBLE_IDS = text(
    f"SELECT t.id FROM tracks t WHERE t.id = ANY(:ids) AND {track_visible('t')}"
).bindparams(bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True))))

_INSERT_EVENT = text(
    "INSERT INTO listen_events (user_id, track_id, event, position_ms, listened_ms, reason, "
    "source, client_event_id, occurred_at) "
    "VALUES (:user, :track, :event, :position_ms, :listened_ms, :reason, :source, "
    ":client_event_id, :occurred_at) "
    "ON CONFLICT (user_id, client_event_id) DO NOTHING"
)


async def record_events(
    session: AsyncSession, user_id: UUID, events: list[ListenInput]
) -> RecordResult:
    """Store a batch. An event already stored (same user and `client_event_id`) is a
    duplicate and changes nothing, so a resent batch counts once. An event for a track
    the user may not see is ignored. Neither fails the batch.
    """
    visible: set[UUID] = set(
        (
            await session.execute(
                _VISIBLE_IDS,
                {"ids": list({e.track_id for e in events}), **visibility_params(user_id)},
            )
        ).scalars()
    )
    accepted = duplicates = ignored = 0
    for event in events:
        if event.track_id not in visible:
            ignored += 1
            continue
        result = await session.execute(
            _INSERT_EVENT,
            {
                "user": user_id,
                "track": event.track_id,
                "event": event.event,
                "position_ms": event.position_ms,
                "listened_ms": event.listened_ms,
                "reason": event.reason,
                "source": event.source,
                "client_event_id": event.client_event_id,
                "occurred_at": event.occurred_at,
            },
        )
        if result.rowcount:  # pyright: ignore[reportAttributeAccessIssue, reportUnknownMemberType]
            accepted += 1
        else:
            duplicates += 1
    return RecordResult(accepted=accepted, duplicates=duplicates, ignored=ignored)


# A start is open when the same user has no `end` for that track at or after it. The
# closing `end` gets an id derived from the start's, so a rerun cannot add a second one.
_CLOSE_OPEN_STARTS = text(
    """
    INSERT INTO listen_events (user_id, track_id, event, position_ms, listened_ms, reason,
                               source, client_event_id, occurred_at)
    SELECT s.user_id, s.track_id, 'end', s.position_ms, 0, 'close', s.source,
           md5('close:' || s.client_event_id::text)::uuid, s.occurred_at
    FROM listen_events s
    WHERE s.event = 'start' AND s.received_at < now() - :ttl
      AND NOT EXISTS (
        SELECT 1 FROM listen_events e
        WHERE e.event = 'end' AND e.track_id = s.track_id
          AND e.user_id IS NOT DISTINCT FROM s.user_id AND e.occurred_at >= s.occurred_at)
    ON CONFLICT (user_id, client_event_id) DO NOTHING
    """
)


async def close_open_starts(session: AsyncSession) -> int:
    """Close every `start` older than 24 h that has no `end`, with reason `close` and
    nothing listened (it never counts as a play); returns how many were closed."""
    result = await session.execute(_CLOSE_OPEN_STARTS, {"ttl": OPEN_START_TTL})
    await session.commit()
    return int(result.rowcount)  # pyright: ignore[reportAttributeAccessIssue, reportUnknownMemberType, reportUnknownArgumentType]


_ROLL_UP = text(
    """
    WITH old AS (
      DELETE FROM listen_events
      WHERE id IN (SELECT id FROM listen_events
                   WHERE occurred_at < now() - :retention ORDER BY id LIMIT :batch
                   FOR UPDATE SKIP LOCKED)
      RETURNING user_id, track_id, event, listened_ms, reason, occurred_at
    ), rolled AS (
      INSERT INTO listen_daily (day, user_id, track_id, plays, listened_ms, completions, skips)
      SELECT (occurred_at AT TIME ZONE 'UTC')::date, user_id, track_id,
             count(*) FILTER (WHERE event = 'end' AND listened_ms >= :threshold),
             coalesce(sum(listened_ms) FILTER (WHERE event = 'end'), 0),
             count(*) FILTER (WHERE event = 'end' AND reason = 'complete'),
             count(*) FILTER (WHERE event = 'end' AND reason = 'skip')
      FROM old GROUP BY 1, 2, 3
      ON CONFLICT (day, user_id, track_id) DO UPDATE SET
        plays = listen_daily.plays + EXCLUDED.plays,
        listened_ms = listen_daily.listened_ms + EXCLUDED.listened_ms,
        completions = listen_daily.completions + EXCLUDED.completions,
        skips = listen_daily.skips + EXCLUDED.skips
      RETURNING 1
    )
    SELECT count(*) FROM old
    """
)


async def roll_up_old_events(session: AsyncSession) -> int:
    """Fold raw events older than 180 days into `listen_daily` and delete them, in
    batches (each its own transaction); returns how many events were rolled up.

    Deleting and inserting happen in one statement, so an event is in exactly one of the
    two tables and a rerun after a crash cannot count it twice.
    """
    total = 0
    while True:
        moved = (
            await session.execute(
                _ROLL_UP,
                {"retention": RETENTION, "batch": ROLL_UP_BATCH, "threshold": PLAY_THRESHOLD_MS},
            )
        ).scalar_one()
        await session.commit()
        total += moved
        if moved < ROLL_UP_BATCH:
            return total


# Plays are the raw ends of 30 s or more plus the rolled-up days; both are read in one
# statement (one snapshot), and the roll-up moves rows in one statement, so no play is
# missed or counted twice. Likes never touch these tables, so the plays are counted before
# the write lock: likes wait only for the short like count and upsert below.
_COUNT_PLAYS = text(
    """
    CREATE TEMPORARY TABLE recount_plays ON COMMIT DROP AS
    SELECT track_id, sum(plays) AS plays
    FROM (
      SELECT track_id, count(*) AS plays FROM listen_events
        WHERE event = 'end' AND listened_ms >= :threshold GROUP BY track_id
      UNION ALL
      SELECT track_id, sum(plays) FROM listen_daily GROUP BY track_id
    ) p
    GROUP BY track_id
    """
)

# Tracks with no activity and no row are left out; a row whose counts fell to zero (an
# unlike) is updated. Every row gets the time the plays were counted, which the API shows as
# the age of its play count.
_REFRESH_STATS = text(
    """
    WITH counts AS (
      SELECT c.track_id, sum(c.plays) AS plays, sum(c.likes) AS likes
      FROM (
        SELECT track_id, plays, 0 AS likes FROM recount_plays
        UNION ALL
        SELECT track_id, 0, count(*) FROM likes GROUP BY track_id
        UNION ALL
        SELECT track_id, 0, 0 FROM track_stats
      ) c
      GROUP BY c.track_id
    ), pinned AS MATERIALIZED (
      SELECT t.id, c.plays, c.likes FROM counts c JOIN tracks t ON t.id = c.track_id
      ORDER BY t.id FOR KEY SHARE OF t
    )
    INSERT INTO track_stats (track_id, play_count, like_count, plays_counted_at, updated_at)
    SELECT id, plays, likes, CAST(:counted_at AS timestamptz), statement_timestamp() FROM pinned
    ON CONFLICT (track_id) DO UPDATE SET play_count = EXCLUDED.play_count,
      like_count = EXCLUDED.like_count, plays_counted_at = EXCLUDED.plays_counted_at,
      updated_at = EXCLUDED.updated_at
    """
)


async def refresh_track_stats(session: AsyncSession) -> None:
    """Recompute `track_stats` (plays of 30 s or more, likes) for every track with any."""
    counted_at = (await session.execute(text("SELECT statement_timestamp()"))).scalar_one()
    await session.execute(_COUNT_PLAYS, {"threshold": PLAY_THRESHOLD_MS})
    await stats.lock_writes(session)
    await session.execute(_REFRESH_STATS, {"counted_at": counted_at})
    await session.commit()
