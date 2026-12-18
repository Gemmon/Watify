"""The moderation queue and the admin actions (#26, D-029, D-043).

`queue_page` lists what a moderator has to look at: open reports and tracks held for
review (the open view, oldest first), or resolved reports (newest first). `apply_action`
does one action on one target, in the caller's transaction, and writes the
`moderation_actions` row, the `audit_log` row, and resolves the target's open reports.

Track removal and restoration go through `watify.tracks.service.change_status`, the only
writer of `tracks.status`; comments and playlists use `removed_at`. Nothing is deleted, so
every removal can be restored.
"""

import json
from contextlib import suppress
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Any, Final, Literal
from uuid import UUID

import structlog
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.api.problems import ProblemError
from watify.domain.moderation import (
    ModAction,
    TargetType,
    action_fits,
    uploads_banned_after,
)
from watify.domain.tracks import IllegalTransitionError, TrackStatus

# The module, not its names: the worker imports `watify.tracks.service` first, which
# imports `watify.api` (for problems) and so this module while it is half-initialised.
from watify.tracks import service as track_service

logger = structlog.stdlib.get_logger("watify.moderation")

# Shown to the track's owner as `status_reason` while the track is removed.
REMOVED_BY_MODERATOR: Final = "removed_by_moderator"

_NOT_FOUND: Final = {
    TargetType.TRACK: "No such track.",
    TargetType.COMMENT: "No such comment.",
    TargetType.PLAYLIST: "No such playlist.",
    TargetType.USER: "No such user.",
}

# One row per target, same columns for every type; the row is locked for the action.
_TARGET_SQL: Final = {
    TargetType.TRACK: "SELECT owner_id, status AS state, published_at, NULL::text AS role "
    "FROM tracks WHERE id = :id FOR UPDATE",
    TargetType.COMMENT: "SELECT author_id AS owner_id, "
    "CASE WHEN removed_at IS NULL THEN 'visible' ELSE 'removed' END AS state, "
    "NULL::timestamptz AS published_at, NULL::text AS role FROM comments WHERE id = :id "
    "FOR UPDATE",
    TargetType.PLAYLIST: "SELECT owner_id, "
    "CASE WHEN removed_at IS NULL THEN 'visible' ELSE 'removed' END AS state, "
    "NULL::timestamptz AS published_at, NULL::text AS role FROM playlists WHERE id = :id "
    "FOR UPDATE",
    TargetType.USER: "SELECT id AS owner_id, status AS state, NULL::timestamptz AS published_at, "
    "role, banned_until FROM users WHERE id = :id FOR NO KEY UPDATE",
}


@dataclass(frozen=True)
class ActionResult:
    action_id: UUID
    action: ModAction
    target_type: TargetType
    target_id: UUID
    resolved_reports: int
    # Set by `uphold_copyright_strike`: the owner's upheld strikes now, and the upload ban.
    strike_count: int | None = None
    upload_banned: bool | None = None
    # Set by `clear_profile`: the avatar object the caller deletes after committing.
    avatar_key_to_delete: str | None = None


def _conflict(detail: str) -> ProblemError:
    return ProblemError(
        409, detail, type_=track_service.ILLEGAL_TRANSITION, title="Not allowed in this state"
    )


@dataclass(frozen=True)
class _Target:
    owner_id: UUID
    state: str
    published_at: datetime | None
    role: str | None
    banned_until: datetime | None


async def _lock_target(session: AsyncSession, target_type: TargetType, target_id: UUID) -> _Target:
    row = (await session.execute(text(_TARGET_SQL[target_type]), {"id": target_id})).first()
    if row is None:
        raise ProblemError(404, _NOT_FOUND[target_type])
    return _Target(
        row.owner_id, row.state, row.published_at, row.role, getattr(row, "banned_until", None)
    )


async def _set_track_status(
    session: AsyncSession,
    track_id: UUID,
    current: TrackStatus,
    target: TrackStatus,
    reason: str | None,
) -> None:
    try:
        await track_service.change_status(session, track_id, current, target, reason=reason)
    except (IllegalTransitionError, track_service.StatusChangedError) as exc:
        raise _conflict(f"A {current} track cannot be moved to {target}.") from exc


async def _remove(
    session: AsyncSession,
    moderator_id: UUID,
    target_type: TargetType,
    target_id: UUID,
    target: _Target,
) -> None:
    if target_type is TargetType.TRACK:
        await _set_track_status(
            session, target_id, TrackStatus(target.state), TrackStatus.REMOVED, REMOVED_BY_MODERATOR
        )
        return
    if target.state == "removed":
        raise _conflict("It is already removed.")
    if target_type is TargetType.COMMENT:
        await session.execute(
            text("UPDATE comments SET removed_at = now() WHERE id = :id"), {"id": target_id}
        )
    else:
        await session.execute(
            text(
                "UPDATE playlists SET removed_at = now(), removed_by = :moderator, "
                "updated_at = now() WHERE id = :id"
            ),
            {"id": target_id, "moderator": moderator_id},
        )


async def _restore(
    session: AsyncSession, target_type: TargetType, target_id: UUID, target: _Target
) -> None:
    if target_type is TargetType.TRACK:
        current = TrackStatus(target.state)
        owner_deleted = (
            await session.execute(
                text("SELECT deleted_at IS NOT NULL FROM tracks WHERE id = :id"), {"id": target_id}
            )
        ).scalar()
        if owner_deleted:
            # Kept only as evidence (#122): its owner deleted it.
            raise _conflict("The owner deleted this track; it cannot be restored.")
        # A removed track that was published goes back to published; a held one, or one
        # removed before it was ever published, goes to ready and its owner publishes, also
        # when it was uploaded with `publish_when_ready` (D-082).
        back = (
            TrackStatus.PUBLISHED
            if current is TrackStatus.REMOVED and target.published_at is not None
            else TrackStatus.READY
        )
        await _set_track_status(session, target_id, current, back, None)
    elif target_type is TargetType.USER:
        if target.state != "banned":
            raise _conflict("The account is not banned.")
        await session.execute(
            text(
                "UPDATE users SET status = 'active', banned_until = NULL, "
                "updated_at = now() WHERE id = :id"
            ),
            {"id": target_id},
        )
    else:
        if target.state != "removed":
            raise _conflict("It is not removed.")
        table = "comments" if target_type is TargetType.COMMENT else "playlists"
        extra = ", removed_by = NULL, updated_at = now()" if table == "playlists" else ""
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(f"UPDATE {table} SET removed_at = NULL{extra} WHERE id = :id"),
            {"id": target_id},
        )


async def _ban(
    session: AsyncSession, moderator_id: UUID, user_id: UUID, target: _Target, days: int | None
) -> None:
    if user_id == moderator_id or target.role == "admin":
        raise ProblemError(422, "Administrators cannot be banned or suspended.")
    if target.state != "active" and not (
        target.state == "banned" and target.banned_until is not None
    ):
        raise _conflict("The account is deleted or permanently banned.")
    await session.execute(
        text(
            "UPDATE users SET status = 'banned', banned_until = now() + "
            "CAST(:duration AS interval), updated_at = now() WHERE id = :id"
        ),
        {"id": user_id, "duration": timedelta(days=days) if days is not None else None},
    )
    await session.execute(
        text(
            "UPDATE refresh_tokens SET revoked_at = now() "
            "WHERE user_id = :id AND revoked_at IS NULL"
        ),
        {"id": user_id},
    )


async def _clear_profile(session: AsyncSession, user_id: UUID) -> str | None:
    """Null the bio and avatar; returns the avatar object key that was set."""
    old = (
        await session.execute(text("SELECT avatar_key FROM users WHERE id = :id"), {"id": user_id})
    ).scalar_one()
    await session.execute(
        text(
            "UPDATE users SET bio = NULL, avatar_key = NULL, profile_cleared_at = now(), "
            "updated_at = now() WHERE id = :id"
        ),
        {"id": user_id},
    )
    return old


async def _uphold_strike(
    session: AsyncSession, track_id: UUID, target: _Target, action_id: UUID
) -> tuple[int, bool]:
    """Record a copyright strike against the track's owner, remove the track if it can be,
    and ban uploads at the third strike. Returns the strike count and the ban flag."""
    again = await session.execute(
        text(
            "SELECT 1 FROM moderation_actions WHERE action = 'uphold_copyright_strike' "
            "AND target_type = 'track' AND target_id = :id AND id <> :action"
        ),
        {"id": track_id, "action": action_id},
    )
    if again.first() is not None:
        raise _conflict("A strike was already upheld for this track.")
    # The owner's strikes are counted and written one at a time.
    await session.execute(
        text("SELECT 1 FROM users WHERE id = :id FOR UPDATE"), {"id": target.owner_id}
    )
    await session.execute(
        text(
            "INSERT INTO strikes (user_id, kind, moderation_action_id) "
            "VALUES (:user, 'copyright', :action)"
        ),
        {"user": target.owner_id, "action": action_id},
    )
    count = (
        await session.execute(
            text("SELECT count(*) FROM strikes WHERE user_id = :user AND kind = 'copyright'"),
            {"user": target.owner_id},
        )
    ).scalar_one()
    # The owner may be the tombstone of a deleted account that held this track as evidence
    # (D-059, its email is `<sha256>@deleted.invalid`): the strike goes on the identity list
    # too, so the same address cannot register again.
    await session.execute(
        text(
            "INSERT INTO banned_identities (email_sha256, reason, strike_count) "
            "SELECT split_part(email, '@', 1), 'copyright_strikes', 1 FROM users "
            "WHERE id = :id AND email LIKE '%@deleted.invalid' "
            "ON CONFLICT (email_sha256) DO UPDATE "
            "SET strike_count = banned_identities.strike_count + 1, "
            # A strike outlasts a suspension's row (D-083): it stays for good.
            "reason = CASE WHEN banned_identities.expires_at IS NULL "
            "THEN banned_identities.reason ELSE 'copyright_strikes' END, "
            "expires_at = NULL"
        ),
        {"id": target.owner_id},
    )
    banned = uploads_banned_after(count)
    if banned:
        await session.execute(
            text("UPDATE users SET upload_banned = true, updated_at = now() WHERE id = :id"),
            {"id": target.owner_id},
        )
    status = TrackStatus(target.state)
    # A track that is not live (draft, rejected, ...) has nothing to take down.
    with suppress(IllegalTransitionError, track_service.StatusChangedError):
        await track_service.change_status(
            session, track_id, status, TrackStatus.REMOVED, reason=REMOVED_BY_MODERATOR
        )
    return count, banned


async def apply_action(
    session: AsyncSession,
    moderator_id: UUID,
    target_type: TargetType,
    target_id: UUID,
    action: ModAction,
    *,
    note: str | None = None,
    report_id: UUID | None = None,
    reason_for_user: str | None = None,
    days: int | None = None,
) -> ActionResult:
    """Do `action` on the target and log it; the caller commits.

    Answers 422 when the action does not fit the target type (or cannot apply to this
    account), 404 for an unknown target, 409 when the target is not in a state the action
    needs (already removed, not removed, a track the state machine cannot move). Every open
    report on the target is resolved.
    """
    if not action_fits(action, target_type):
        raise ProblemError(422, f"The action {action} does not apply to a {target_type}.")
    if action is ModAction.SUSPEND:
        if days is None or not 1 <= days <= 365:
            raise ProblemError(422, "Suspensions need a duration of 1 to 365 days.")
    elif days is not None:
        raise ProblemError(422, "Only suspensions have a duration.")
    if reason_for_user is not None and action not in (ModAction.BAN, ModAction.SUSPEND):
        raise ProblemError(422, "Only bans and suspensions have a reason for the user.")
    target = await _lock_target(session, target_type, target_id)
    if report_id is not None:
        about = await session.execute(
            text("SELECT 1 FROM reports WHERE id = :id AND target_type = :type AND target_id = :t"),
            {"id": report_id, "type": target_type.value, "t": target_id},
        )
        if about.first() is None:
            raise ProblemError(422, "That report is not about this target.")

    action_id: UUID = (
        await session.execute(
            text(
                "INSERT INTO moderation_actions "
                "(moderator_id, report_id, target_type, target_id, action, note, reason_for_user) "
                "VALUES (:moderator, :report, :type, :target, :action, :note, :reason) "
                "RETURNING id"
            ),
            {
                "moderator": moderator_id,
                "report": report_id,
                "type": target_type.value,
                "target": target_id,
                "action": action.value,
                "note": note,
                "reason": reason_for_user,
            },
        )
    ).scalar_one()

    details: dict[str, Any] = {"moderation_action_id": str(action_id), "note": note}
    strike_count: int | None = None
    upload_banned: bool | None = None
    avatar_key: str | None = None
    match action:
        case ModAction.REMOVE:
            await _remove(session, moderator_id, target_type, target_id, target)
        case ModAction.RESTORE:
            await _restore(session, target_type, target_id, target)
        case ModAction.WARN:
            pass  # recorded only; there is no notification channel in the MVP
        case ModAction.BAN | ModAction.SUSPEND:
            await _ban(session, moderator_id, target_id, target, days)
        case ModAction.CLEAR_PROFILE:
            avatar_key = await _clear_profile(session, target_id)
        case ModAction.UPHOLD_COPYRIGHT_STRIKE:
            strike_count, upload_banned = await _uphold_strike(
                session, target_id, target, action_id
            )
            details |= {"strike_count": strike_count, "upload_banned": upload_banned}
            details["user_id"] = str(target.owner_id)

    # Restoring (approving a held track, lifting a ban) leaves the reported content up:
    # the reporter is told that no action was taken.
    outcome = "no_action" if action is ModAction.RESTORE else "action_taken"
    resolved = (
        await session.execute(
            text(
                "UPDATE reports SET status = 'resolved', resolved_at = now(), "
                "outcome = :outcome "
                "WHERE target_type = :type AND target_id = :target AND status = 'open' "
                "RETURNING id"
            ),
            {"type": target_type.value, "target": target_id, "outcome": outcome},
        )
    ).all()
    details["resolved_reports"] = len(resolved)
    if report_id is not None:
        details["report_id"] = str(report_id)
    await session.execute(
        text(
            "INSERT INTO audit_log (actor_id, action, target_type, target_id, details) "
            "VALUES (:actor, :action, :type, :target, CAST(:details AS jsonb))"
        ),
        {
            "actor": moderator_id,
            "action": f"moderation.{action.value}",
            "type": target_type.value,
            "target": target_id,
            "details": json.dumps(details),
        },
    )
    logger.info(
        "moderation action",
        action=action.value,
        target_type=target_type.value,
        target_id=str(target_id),
        moderator_id=str(moderator_id),
    )
    return ActionResult(
        action_id=action_id,
        action=action,
        target_type=target_type,
        target_id=target_id,
        resolved_reports=len(resolved),
        strike_count=strike_count,
        upload_banned=upload_banned,
        avatar_key_to_delete=avatar_key,
    )


# --- the queue ----------------------------------------------------------------------------

type QueueState = Literal["open", "resolved"]

_LABEL: Final = (
    "CASE r.target_type "
    "WHEN 'track' THEN (SELECT x.title FROM tracks x WHERE x.id = r.target_id) "
    "WHEN 'comment' THEN (SELECT left(x.body, 200) FROM comments x WHERE x.id = r.target_id) "
    "WHEN 'playlist' THEN (SELECT x.title FROM playlists x WHERE x.id = r.target_id) "
    "WHEN 'user' THEN (SELECT x.display_name FROM users x WHERE x.id = r.target_id) END"
)
_OWNER: Final = (
    "CASE r.target_type "
    "WHEN 'track' THEN (SELECT x.owner_id FROM tracks x WHERE x.id = r.target_id) "
    "WHEN 'comment' THEN (SELECT x.author_id FROM comments x WHERE x.id = r.target_id) "
    "WHEN 'playlist' THEN (SELECT x.owner_id FROM playlists x WHERE x.id = r.target_id) "
    "WHEN 'user' THEN r.target_id END"
)
_STATE: Final = (
    "CASE r.target_type "
    "WHEN 'track' THEN (SELECT x.status FROM tracks x WHERE x.id = r.target_id) "
    "WHEN 'comment' THEN (SELECT CASE WHEN x.removed_at IS NULL THEN 'visible' ELSE 'removed' END "
    "FROM comments x WHERE x.id = r.target_id) "
    "WHEN 'playlist' THEN (SELECT CASE WHEN x.removed_at IS NULL THEN 'visible' ELSE 'removed' END "
    "FROM playlists x WHERE x.id = r.target_id) "
    "WHEN 'user' THEN (SELECT x.status FROM users x WHERE x.id = r.target_id) END"
)

_REPORT_ITEMS: Final = (
    "SELECT r.id, 'report' AS kind, r.created_at, r.target_type, r.target_id, "
    f"{_OWNER} AS target_owner_id, {_LABEL} AS target_label, {_STATE} AS target_state, "
    "r.reason, r.details, r.reporter_id, NULL::text AS hold_reason, "
    "NULL::uuid AS matched_track_id FROM reports r WHERE r.status = :state"
)
_HELD_ITEMS: Final = (
    "SELECT t.id, 'held_track' AS kind, t.updated_at AS created_at, 'track' AS target_type, "
    "t.id AS target_id, t.owner_id AS target_owner_id, t.title AS target_label, "
    "t.status AS target_state, NULL::text AS reason, NULL::text AS details, "
    "NULL::uuid AS reporter_id, t.status_reason AS hold_reason, t.matched_track_id "
    "FROM tracks t WHERE t.status = 'held_for_review'"
)


async def queue_page(
    session: AsyncSession,
    state: QueueState,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[Any]:
    """`limit` queue rows after the keyset `after` (ask for one more than a page).

    `open`: open reports and held tracks, oldest first. `resolved`: resolved reports,
    newest first, which is where a moderator finds a target to restore.
    """
    source = _REPORT_ITEMS if state == "resolved" else f"{_REPORT_ITEMS} UNION ALL {_HELD_ITEMS}"
    descending = state == "resolved"
    keyset = ""
    params: dict[str, object] = {"state": state, "limit": limit}
    if after is not None:
        keyset = f"WHERE (q.created_at, q.id) {'<' if descending else '>'} (:after_at, :after_id) "
        params |= {"after_at": after[0], "after_id": after[1]}
    order = "DESC" if descending else "ASC"
    rows = await session.execute(
        # Only constants and fixed code choices are interpolated; user values are bound.
        # nosemgrep: avoid-sqlalchemy-text
        text(
            f"SELECT * FROM ({source}) q {keyset}"
            f"ORDER BY q.created_at {order}, q.id {order} LIMIT :limit"
        ),
        params,
    )
    return list(rows)
