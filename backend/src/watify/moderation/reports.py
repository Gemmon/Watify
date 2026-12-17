"""Reporting content and blocking users (#26, D-029).

A report may only name something the reporter can see (`watify.visibility`), so reports
cannot be used to probe for hidden content: a target that is not visible answers 404.
Reporting your own content answers 422. Reporting the same target again while your earlier
report is still open returns that report instead of adding another.
"""

from dataclasses import dataclass
from datetime import datetime
from typing import Any, Final
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.api.problems import ProblemError
from watify.domain.moderation import ReportReason, TargetType
from watify.visibility import (
    comment_visible,
    playlist_visible,
    profile_visible,
    track_visible,
    visibility_params,
)

# Owner of the reported thing, if the reporter may see it.
_OWNER_SQL: Final = {
    TargetType.TRACK: f"SELECT t.owner_id AS owner_id FROM tracks t "
    f"WHERE t.id = :id AND {track_visible('t')}",
    TargetType.COMMENT: f"SELECT c.author_id AS owner_id FROM comments c "
    f"WHERE c.id = :id AND {comment_visible('c')}",
    TargetType.PLAYLIST: f"SELECT p.owner_id AS owner_id FROM playlists p "
    f"WHERE p.id = :id AND {playlist_visible('p')}",
    TargetType.USER: f"SELECT u.id AS owner_id FROM users u "
    f"WHERE u.id = :id AND {profile_visible('u')}",
}

_NOT_FOUND: Final = {
    TargetType.TRACK: "No such track.",
    TargetType.COMMENT: "No such comment.",
    TargetType.PLAYLIST: "No such playlist.",
    TargetType.USER: "No such user.",
}


@dataclass(frozen=True)
class Report:
    id: UUID
    target_type: TargetType
    target_id: UUID
    reason: ReportReason
    details: str | None
    status: str
    created_at: datetime


_REPORT_COLUMNS: Final = "id, target_type, target_id, reason, details, status, created_at"


def _report(row: Any) -> Report:
    return Report(
        id=row.id,
        target_type=TargetType(row.target_type),
        target_id=row.target_id,
        reason=ReportReason(row.reason),
        details=row.details,
        status=row.status,
        created_at=row.created_at,
    )


async def create_report(
    session: AsyncSession,
    reporter_id: UUID,
    target_type: TargetType,
    target_id: UUID,
    reason: ReportReason,
    details: str | None,
) -> tuple[Report, bool]:
    """File a report; returns it and whether it is new (False: the reporter's open one)."""
    owner = (
        await session.execute(
            text(_OWNER_SQL[target_type]), {"id": target_id, **visibility_params(reporter_id)}
        )
    ).first()
    if owner is None:
        raise ProblemError(404, _NOT_FOUND[target_type])
    if owner.owner_id == reporter_id:
        raise ProblemError(422, "You cannot report your own content.")

    # One user's reports are filed one at a time, so a double click adds one report.
    await session.execute(
        text("SELECT 1 FROM users WHERE id = :id FOR UPDATE"), {"id": reporter_id}
    )
    existing = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_REPORT_COLUMNS} FROM reports WHERE reporter_id = :reporter "
                "AND target_type = :type AND target_id = :target AND status = 'open' "
                "ORDER BY created_at LIMIT 1"
            ),
            {"reporter": reporter_id, "type": target_type.value, "target": target_id},
        )
    ).first()
    if existing is not None:
        return _report(existing), False
    row = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "INSERT INTO reports (reporter_id, target_type, target_id, reason, details) "
                "VALUES (:reporter, :type, :target, :reason, :details) "
                f"RETURNING {_REPORT_COLUMNS}"
            ),
            {
                "reporter": reporter_id,
                "type": target_type.value,
                "target": target_id,
                "reason": reason.value,
                "details": details,
            },
        )
    ).one()
    return _report(row), True


# --- blocks -------------------------------------------------------------------------------


async def block_user(session: AsyncSession, blocker_id: UUID, blocked_id: UUID) -> None:
    """Block a user (idempotent). Follows between the two end, in both directions."""
    if blocker_id == blocked_id:
        raise ProblemError(422, "You cannot block yourself.")
    found = await session.execute(
        text("SELECT 1 FROM users WHERE id = :id AND status = 'active'"), {"id": blocked_id}
    )
    if found.first() is None:
        raise ProblemError(404, "No such user.")
    await session.execute(
        text(
            "INSERT INTO blocks (blocker_id, blocked_id) VALUES (:blocker, :blocked) "
            "ON CONFLICT DO NOTHING"
        ),
        {"blocker": blocker_id, "blocked": blocked_id},
    )
    await session.execute(
        text(
            "DELETE FROM follows WHERE (follower_id = :a AND followee_id = :b) "
            "OR (follower_id = :b AND followee_id = :a)"
        ),
        {"a": blocker_id, "b": blocked_id},
    )


async def unblock_user(session: AsyncSession, blocker_id: UUID, blocked_id: UUID) -> None:
    """Remove a block (idempotent: no block is fine)."""
    await session.execute(
        text("DELETE FROM blocks WHERE blocker_id = :blocker AND blocked_id = :blocked"),
        {"blocker": blocker_id, "blocked": blocked_id},
    )


@dataclass(frozen=True)
class BlockedUser:
    user_id: UUID
    display_name: str
    blocked_at: datetime
    avatar_key: str | None


async def list_blocks(
    session: AsyncSession,
    blocker_id: UUID,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[BlockedUser]:
    """The users `blocker_id` blocked, newest first; `limit` rows after the keyset `after`."""
    keyset = "AND (b.created_at, b.blocked_id) < (:after_at, :after_id) " if after else ""
    params: dict[str, object] = {"blocker": blocker_id, "limit": limit}
    if after is not None:
        params |= {"after_at": after[0], "after_id": after[1]}
    rows = await session.execute(
        # Only constants and fixed code choices are interpolated; user values are bound.
        # nosemgrep: avoid-sqlalchemy-text
        text(
            "SELECT b.blocked_id, u.display_name, b.created_at, CASE WHEN u.status = 'active' "
            "THEN u.avatar_key END AS avatar_key FROM blocks b "
            "JOIN users u ON u.id = b.blocked_id "
            f"WHERE b.blocker_id = :blocker {keyset}"
            "ORDER BY b.created_at DESC, b.blocked_id DESC LIMIT :limit"
        ),
        params,
    )
    return [BlockedUser(r.blocked_id, r.display_name, r.created_at, r.avatar_key) for r in rows]


# An older API wrote both timestamps with now() in the same transaction. Preserve those
# outcomes during rollout, without treating later actions or automatic lifts as resolutions.
REPORT_OUTCOME_SQL: Final = (
    "CASE WHEN r.status = 'resolved' THEN COALESCE(r.outcome, CASE WHEN EXISTS ("
    "SELECT 1 FROM moderation_actions a WHERE a.target_type = r.target_type "
    "AND a.target_id = r.target_id AND a.created_at = r.resolved_at "
    "AND (a.action <> 'restore' OR a.moderator_id IS NOT NULL OR a.note IS DISTINCT FROM "
    "'Suspension expired')) THEN 'action_taken' ELSE 'no_action' END) END"
)


async def list_my_reports(
    session: AsyncSession,
    reporter_id: UUID,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[Any]:
    keyset = "AND (created_at, id) < (:after_at, :after_id) " if after else ""
    params: dict[str, object] = {
        "reporter": reporter_id,
        "limit": limit,
        **visibility_params(reporter_id),
    }
    if after is not None:
        params.update(after_at=after[0], after_id=after[1])

    rows = await session.execute(
        # Only fixed fragments and visibility predicates are interpolated.
        # nosemgrep: avoid-sqlalchemy-text
        text(
            "WITH page AS (SELECT * FROM reports WHERE reporter_id = :reporter "
            f"{keyset}ORDER BY created_at DESC, id DESC LIMIT :limit) "
            "SELECT r.id, r.target_type, r.created_at AS submitted_at, r.status AS state, "
            f"{REPORT_OUTCOME_SQL} AS outcome, "
            "COALESCE(t.title, left(c.body, 80), p.title, u.display_name) AS target_label "
            "FROM page r "
            "LEFT JOIN tracks t ON r.target_type = 'track' AND t.id = r.target_id "
            f"AND {track_visible('t')} "
            "LEFT JOIN comments c ON r.target_type = 'comment' AND c.id = r.target_id "
            f"AND {comment_visible('c')} "
            "LEFT JOIN playlists p ON r.target_type = 'playlist' AND p.id = r.target_id "
            f"AND {playlist_visible('p')} "
            "LEFT JOIN users u ON r.target_type = 'user' AND u.id = r.target_id "
            f"AND {profile_visible('u')} ORDER BY r.created_at DESC, r.id DESC"
        ),
        params,
    )
    return list(rows)
