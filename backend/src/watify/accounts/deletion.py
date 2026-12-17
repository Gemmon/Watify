"""Account deletion (#16, D-029, D-059): the request, then the `accounts.delete_account` job.

`request_deletion` verifies the password for `DELETE /me`, then:

1. A user with an upheld copyright strike, or a permanently banned one, leaves a
   `banned_identities` row (SHA-256 of the normalised email, reason, strike count), so registration
   refuses the same address (D-029). A suspended one leaves a row that expires with the
   suspension (D-083), so deleting the account does not end it early. It is written here because
   the email is still known.
2. The account becomes `deleted`: every read hides it (`watify.visibility`), sign-in and
   refresh refuse it, and its tokens are revoked.
3. `accounts.delete_account` is enqueued, once per user.

`delete_account` (the job) does the irreversible part and is safe to run again:

1. Objects first: the storage prefix of every track, and the avatar prefix.
2. Then one transaction that removes the rows. Content with an OPEN report (a track, comment
   or playlist, or the profile) is kept as evidence: it moves to a tombstone account (email
   `<sha256 of the email>@deleted.invalid`, status `deleted`, nothing can sign in to it, every
   read hides it, moderators still see it in the queue), together with its reports and
   moderation actions, and its objects stay. Everything else goes: reports and moderation
   actions about it are deleted, the user's id is stripped from `audit_log` details, the gaps
   the user's tracks leave in other people's playlists are closed, the like counts of the
   tracks they liked are lowered, and finally the `users` row is deleted. The foreign keys of
   the baseline schema do the rest: owned rows cascade, listen events and evidence keep their
   row with the user set to NULL (anonymised).

A run that finds no user does nothing, so a retry after success, or a second job, is harmless.

`accounts.purge_evidence` (periodic) deletes a tombstone, with its content, objects, reports
and actions, once none of its content has an open report, or 90 days after the deletion.
"""

import asyncio
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Final, Literal
from uuid import UUID

import structlog
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from watify import queue
from watify.accounts.roles import lock_active_admins, require_another_admin
from watify.accounts.service import normalised_email_sha256, verify_account_password
from watify.storage import Storage, avatar_prefix, track_prefix
from watify.tracks import stats

logger = structlog.stdlib.get_logger("watify.accounts")

DELETE_ACCOUNT: Final = "accounts.delete_account"
REQUEUE_DELETIONS: Final = "accounts.requeue_deletions"
# Tombstone accounts that hold evidence end in this domain (a reserved one: nobody can
# register it); the local part is the SHA-256 of the normalised email of the deleted user.
TOMBSTONE_DOMAIN: Final = "@deleted.invalid"
EVIDENCE_RETENTION_DAYS: Final = 90

type DeletionOutcome = Literal["deleted", "gone", "not_scheduled"]

# What the public deletion page and the in-app screen tell people (`GET /account-deletion`).
DELETED_DATA: Final = (
    "Your profile: display name, bio, avatar and email address",
    "Your tracks and their files (audio, covers, waveforms), with their analysis results",
    "Your comments, likes, playlists, follows and blocks",
    "Your sessions and every sign-in with Google linked to the account",
    "Your taste profile and recommendations history",
)
KEPT_DATA: Final = (
    "Listening events and daily play counts, after the link to you is removed for good "
    "(they only feed aggregate statistics)",
    "Reports you filed about other people's content, without your name",
    "Content of yours that someone reported and a moderator has not yet decided on: it is "
    "hidden from everyone but moderators, without your name, and deleted once the report is "
    "resolved or after 90 days",
    "If your account had an upheld copyright strike or a ban: a one-way hash of your email "
    "address with the reason and the strike count, so the same address cannot register again; "
    "if it was suspended: the same hash until the suspension would have ended",
    "Copies in database backups, until they expire 14 days after the deletion",
)

_BAN_REASON: Final = {"ban": "ban", "strikes": "copyright_strikes", "suspension": "suspension"}

_IS_ADMIN = text("SELECT role = 'admin' FROM users WHERE id = :id")
_USER_ROW = text(
    "SELECT email, status, avatar_key, banned_until FROM users WHERE id = :id FOR NO KEY UPDATE"
)
# Erasure takes the user row FOR UPDATE before any owned track. A draft discard holds KEY SHARE
# on the user before it locks the track, so it waits here instead of deadlocking at the delete.
_ERASED_USER_ROW = text(
    "SELECT email, status, avatar_key, banned_until FROM users WHERE id = :id FOR UPDATE"
)
_STRIKES = text("SELECT count(*) FROM strikes WHERE user_id = :id AND kind = 'copyright'")
# A lasting row (no `expires_at`) is never shortened by a suspension; two suspensions keep the
# later end.
_REMEMBER_IDENTITY = text(
    "INSERT INTO banned_identities (email_sha256, reason, strike_count, expires_at) "
    "VALUES (:sha, :reason, :count, :expires) "
    "ON CONFLICT (email_sha256) DO UPDATE SET "
    "reason = CASE WHEN banned_identities.expires_at IS NULL AND EXCLUDED.expires_at IS NOT NULL "
    "THEN banned_identities.reason ELSE EXCLUDED.reason END, "
    "expires_at = CASE WHEN banned_identities.expires_at IS NULL OR EXCLUDED.expires_at IS NULL "
    "THEN NULL ELSE greatest(banned_identities.expires_at, EXCLUDED.expires_at) END, "
    "strike_count = greatest(banned_identities.strike_count, EXCLUDED.strike_count)"
)


@dataclass(frozen=True)
class DeletionRequest:
    scheduled: bool
    identity_kept: bool


async def request_deletion(
    session: AsyncSession, user_id: UUID, *, password: str | None = None
) -> DeletionRequest:
    """Mark the account deleted, revoke its tokens and enqueue the job; the caller commits.

    Calling it for an account that is already `deleted` changes nothing.
    """
    # Only an admin's deletion can leave Watify without one, so only then lock the active admins
    # (in UUID order, as role changes do) before the slow password check. A promotion racing
    # with this read comes from another active admin, who then remains.
    is_admin = (await session.execute(_IS_ADMIN, {"id": user_id})).scalar_one_or_none() is True
    admins = await lock_active_admins(session, user_id) if is_admin else set[UUID]()
    if password is not None:
        await verify_account_password(session, user_id, password)
    if is_admin:
        require_another_admin(admins, user_id)
    user = (await session.execute(_USER_ROW, {"id": user_id})).first()
    if user is None or user.status == "deleted":
        return DeletionRequest(scheduled=False, identity_kept=False)

    strikes = int((await session.execute(_STRIKES, {"id": user_id})).scalar_one())
    banned = user.status == "banned"
    permanently_banned = banned and user.banned_until is None
    suspended = banned and user.banned_until is not None and user.banned_until > datetime.now(UTC)
    reason = (
        "ban"
        if permanently_banned
        else "strikes"
        if strikes > 0
        else "suspension"
        if suspended
        else None
    )
    if reason is not None:
        await session.execute(
            _REMEMBER_IDENTITY,
            {
                "sha": normalised_email_sha256(user.email),
                "reason": _BAN_REASON[reason],
                "count": strikes,
                "expires": user.banned_until if reason == "suspension" else None,
            },
        )
    await session.execute(
        text(
            "UPDATE users SET status = 'deleted', banned_until = NULL, updated_at = now() "
            "WHERE id = :id"
        ),
        {"id": user_id},
    )
    await session.execute(
        text(
            "UPDATE moderation_actions SET reason_for_user = NULL WHERE target_type = 'user' "
            "AND target_id = :id AND reason_for_user IS NOT NULL"
        ),
        {"id": user_id},
    )
    await session.execute(
        text(
            "UPDATE refresh_tokens SET revoked_at = now() "
            "WHERE user_id = :id AND revoked_at IS NULL"
        ),
        {"id": user_id},
    )
    await session.execute(
        text("UPDATE email_tokens SET used_at = now() WHERE user_id = :id AND used_at IS NULL"),
        {"id": user_id},
    )
    await queue.enqueue_and_wake(
        session, DELETE_ACCOUNT, {"user_id": str(user_id)}, idempotency_key=str(user_id)
    )
    logger.info(
        "account deletion requested", user_id=str(user_id), identity_kept=reason is not None
    )
    return DeletionRequest(scheduled=True, identity_kept=reason is not None)


# --- the job --------------------------------------------------------------------------------

_OWN_TRACKS = text("SELECT id FROM tracks WHERE owner_id = :id")
_REPORTED_TRACKS = text(
    "SELECT t.id FROM tracks t WHERE t.owner_id = :id AND (EXISTS (SELECT 1 FROM reports r "
    "WHERE r.status = 'open' AND r.target_type = 'track' AND r.target_id = t.id) "
    "OR EXISTS (SELECT 1 FROM comments c JOIN reports r ON r.target_type = 'comment' "
    "AND r.target_id = c.id AND r.status = 'open' "
    "WHERE c.track_id = t.id AND c.author_id = :id))"
)
_PROFILE_REPORTED = text(
    "SELECT EXISTS (SELECT 1 FROM reports r WHERE r.status = 'open' "
    "AND r.target_type = 'user' AND r.target_id = :id)"
)

# Content with an open report outlives its author as evidence (D-059): it moves to a tombstone
# account that nothing can sign in to and every read hides, and `accounts.purge_evidence`
# removes it once the reports are resolved, or 90 days after the deletion.
_RETAINED_TABLE = text(
    "CREATE TEMP TABLE retained_targets (target_type text NOT NULL, target_id uuid NOT NULL) "
    "ON COMMIT DROP"
)
_FILL_RETAINED = (
    text(
        "INSERT INTO retained_targets SELECT 'track', t.id FROM tracks t "
        "WHERE t.owner_id = :id AND EXISTS (SELECT 1 FROM reports r WHERE r.status = 'open' "
        "AND r.target_type = 'track' AND r.target_id = t.id)"
    ),
    text(
        "INSERT INTO retained_targets SELECT 'playlist', p.id FROM playlists p "
        "WHERE p.owner_id = :id AND EXISTS (SELECT 1 FROM reports r WHERE r.status = 'open' "
        "AND r.target_type = 'playlist' AND r.target_id = p.id)"
    ),
    text(
        "INSERT INTO retained_targets SELECT 'comment', c.id FROM comments c "
        "WHERE c.author_id = :id AND EXISTS (SELECT 1 FROM reports r WHERE r.status = 'open' "
        "AND r.target_type = 'comment' AND r.target_id = c.id)"
    ),
    # The user's own comment that a kept reply hangs from stays too: deleting it would
    # cascade to the reply.
    # A reported comment on the user's own track keeps that track: it would cascade otherwise.
    text(
        "INSERT INTO retained_targets SELECT 'track', t.id FROM tracks t WHERE t.owner_id = :id "
        "AND NOT EXISTS (SELECT 1 FROM retained_targets y "
        "WHERE y.target_type = 'track' AND y.target_id = t.id) "
        "AND EXISTS (SELECT 1 FROM comments c JOIN retained_targets x "
        "ON x.target_type = 'comment' AND x.target_id = c.id WHERE c.track_id = t.id)"
    ),
    text(
        "INSERT INTO retained_targets SELECT 'comment', p.id FROM comments p "
        "WHERE p.author_id = :id AND EXISTS (SELECT 1 FROM comments c JOIN retained_targets x "
        "ON x.target_type = 'comment' AND x.target_id = c.id WHERE c.parent_id = p.id)"
    ),
    text(
        "INSERT INTO retained_targets SELECT 'user', CAST(:id AS uuid) "
        "WHERE EXISTS (SELECT 1 FROM reports r "
        "WHERE r.status = 'open' AND r.target_type = 'user' AND r.target_id = :id)"
    ),
)
_ANY_RETAINED = text("SELECT EXISTS (SELECT 1 FROM retained_targets)")
_PROFILE_RETAINED = text(
    "SELECT EXISTS (SELECT 1 FROM retained_targets WHERE target_type = 'user')"
)
_TOMBSTONE = text(
    "INSERT INTO users (email, display_name, bio, avatar_key, status) "
    "VALUES (:email, :name, :bio, :avatar, 'deleted') "
    "ON CONFLICT (email) DO UPDATE SET updated_at = now(), "
    "display_name = CASE WHEN EXCLUDED.display_name <> 'Deleted user' "
    "THEN EXCLUDED.display_name ELSE users.display_name END, "
    "bio = coalesce(EXCLUDED.bio, users.bio), "
    "avatar_key = coalesce(EXCLUDED.avatar_key, users.avatar_key) RETURNING id"
)
_HAND_OVER = (
    text(
        "UPDATE tracks SET owner_id = :tomb WHERE owner_id = :id AND id IN "
        "(SELECT target_id FROM retained_targets WHERE target_type = 'track')"
    ),
    text(
        "UPDATE playlists SET owner_id = :tomb WHERE owner_id = :id AND id IN "
        "(SELECT target_id FROM retained_targets WHERE target_type = 'playlist')"
    ),
    text(
        "UPDATE comments SET author_id = :tomb WHERE author_id = :id AND id IN "
        "(SELECT target_id FROM retained_targets WHERE target_type = 'comment')"
    ),
)
_RETARGET_PROFILE = (
    text("UPDATE reports SET target_id = :tomb WHERE target_type = 'user' AND target_id = :id"),
    text(
        "UPDATE moderation_actions SET target_id = :tomb "
        "WHERE target_type = 'user' AND target_id = :id"
    ),
    text("UPDATE audit_log SET target_id = :tomb WHERE target_type = 'user' AND target_id = :id"),
)

_TARGETS_TABLE = text(
    "CREATE TEMP TABLE deleting_targets (target_type text NOT NULL, target_id uuid NOT NULL) "
    "ON COMMIT DROP"
)
# What disappears with the user, by the (type, id) pairs reports and moderation use: the
# profile, their tracks and playlists, their comments, the replies under those, and every
# comment on their tracks. Retained content already belongs to the tombstone by now.
_FILL_TARGETS = (
    text("INSERT INTO deleting_targets VALUES ('user', :id)"),
    text("INSERT INTO deleting_targets SELECT 'track', id FROM tracks WHERE owner_id = :id"),
    text("INSERT INTO deleting_targets SELECT 'playlist', id FROM playlists WHERE owner_id = :id"),
    text(
        "INSERT INTO deleting_targets "
        "SELECT 'comment', c.id FROM comments c WHERE c.author_id = :id "
        "OR c.track_id IN (SELECT id FROM tracks WHERE owner_id = :id) "
        "UNION "
        "SELECT 'comment', r.id FROM comments r JOIN comments p ON p.id = r.parent_id "
        "WHERE p.author_id = :id"
    ),
)
_DELETE_ACTIONS = text(
    "DELETE FROM moderation_actions m USING deleting_targets d "
    "WHERE m.target_type = d.target_type AND m.target_id = d.target_id"
)
_DELETE_REPORTS = text(
    "DELETE FROM reports r USING deleting_targets d "
    "WHERE r.target_type = d.target_type AND r.target_id = d.target_id"
)
# The log keeps what was done and when, not whom it was done to.
_SCRUB_AUDIT = text(
    "UPDATE audit_log a SET target_id = NULL, "
    "details = coalesce(a.details, '{}'::jsonb) - 'user_id' - 'note' - 'report_id' "
    "- 'moderation_action_id' "
    "WHERE a.details ->> 'user_id' = CAST(:id AS text) OR EXISTS ("
    "SELECT 1 FROM deleting_targets d "
    "WHERE d.target_type = a.target_type AND d.target_id = a.target_id)"
)
_OTHER_PLAYLISTS_WITH_OWN_TRACKS = text(
    "SELECT DISTINCT pt.playlist_id FROM playlist_tracks pt "
    "JOIN tracks t ON t.id = pt.track_id JOIN playlists p ON p.id = pt.playlist_id "
    "WHERE t.owner_id = :id AND p.owner_id <> :id ORDER BY pt.playlist_id"
)
_UUID_LIST = ARRAY(PG_UUID(as_uuid=True))
_LOCK_PLAYLISTS = text(
    "SELECT id FROM playlists WHERE id = ANY(:ids) ORDER BY id FOR UPDATE"
).bindparams(bindparam("ids", type_=_UUID_LIST))
_DROP_OWN_TRACKS_FROM_PLAYLISTS = text(
    "DELETE FROM playlist_tracks pt USING tracks t "
    "WHERE pt.track_id = t.id AND t.owner_id = :id AND pt.playlist_id = ANY(:ids)"
).bindparams(bindparam("ids", type_=_UUID_LIST))
# Positions stay contiguous from 0 (D-052); the primary key is deferred, so one UPDATE shifts.
_COMPACT_PLAYLISTS = text(
    "UPDATE playlist_tracks pt SET position = r.n FROM ("
    "SELECT playlist_id, position, "
    "row_number() OVER (PARTITION BY playlist_id ORDER BY position) - 1 AS n "
    "FROM playlist_tracks WHERE playlist_id = ANY(:ids)) r "
    "WHERE pt.playlist_id = r.playlist_id AND pt.position = r.position AND r.n <> r.position"
).bindparams(bindparam("ids", type_=_UUID_LIST))
_LOCK_OWN_TRACKS = text("SELECT id FROM tracks WHERE owner_id = :id ORDER BY id FOR NO KEY UPDATE")
_PIN_LIKED_TRACKS = text(
    "SELECT t.id FROM tracks t JOIN likes l ON l.track_id = t.id "
    "WHERE l.user_id = :id ORDER BY t.id FOR KEY SHARE OF t"
)
_DELETE_LIKES = text("DELETE FROM likes WHERE user_id = :id RETURNING track_id")
_DELETE_USER = text("DELETE FROM users WHERE id = :id AND status = 'deleted'")
# No actor and no target: nothing in the log names the deleted account.
_AUDIT = text("INSERT INTO audit_log (action) VALUES (:action)")


def is_tombstone(email: str) -> bool:
    """Whether `email` belongs to a tombstone account that holds evidence (D-059)."""
    return email.endswith(TOMBSTONE_DOMAIN)


async def _sweep_storage(
    sessionmaker: async_sessionmaker[AsyncSession],
    storage: Storage,
    user_id: UUID,
    *,
    keep_evidence: bool,
    avatar_dir: str,
) -> None:
    """Delete the objects of the user's tracks and avatars, except evidence.

    With `keep_evidence`, tracks with an open report stay, and so does the avatar when the
    profile is reported. A track created while this runs is found by the next listing, so the
    loop ends only when a listing shows nothing new.
    """
    kept: set[UUID] = set()
    keep_avatar = False
    if keep_evidence:
        async with sessionmaker() as session:
            kept = set((await session.execute(_REPORTED_TRACKS, {"id": user_id})).scalars())
            keep_avatar = bool((await session.execute(_PROFILE_REPORTED, {"id": user_id})).scalar())
    swept: set[UUID] = set()
    while True:
        async with sessionmaker() as session:
            ids = set((await session.execute(_OWN_TRACKS, {"id": user_id})).scalars())
        fresh = ids - swept - kept
        if not fresh:
            break
        for track_id in sorted(fresh):
            async with sessionmaker() as session:
                track = await session.execute(
                    text("SELECT id FROM tracks WHERE id = :id FOR UPDATE"), {"id": track_id}
                )
                if track.first() is not None:
                    await asyncio.to_thread(storage.delete_prefix, track_prefix(str(track_id)))
        swept |= fresh
    if not keep_avatar:
        await asyncio.to_thread(storage.delete_prefix, avatar_dir)


async def _hand_over_evidence(session: AsyncSession, user_id: UUID, email: str) -> None:
    """Move the user's reported content (and a reported profile) to their tombstone."""
    await session.execute(_RETAINED_TABLE)
    params = {"id": user_id}
    for fill in _FILL_RETAINED:
        await session.execute(fill, params)
    if not (await session.execute(_ANY_RETAINED)).scalar_one():
        return
    profile = (await session.execute(_PROFILE_RETAINED)).scalar_one()
    user = (
        await session.execute(
            text("SELECT display_name, bio, avatar_key FROM users WHERE id = :id"), params
        )
    ).one()
    tomb = (
        await session.execute(
            _TOMBSTONE,
            {
                "email": f"{normalised_email_sha256(email)}{TOMBSTONE_DOMAIN}",
                "name": user.display_name if profile else "Deleted user",
                "bio": user.bio if profile else None,
                "avatar": user.avatar_key if profile else None,
            },
        )
    ).scalar_one()
    for statement in _HAND_OVER:
        await session.execute(statement, {"id": user_id, "tomb": tomb})
    if profile:
        for statement in _RETARGET_PROFILE:
            await session.execute(statement, {"id": user_id, "tomb": tomb})


async def _remove_rows(
    session: AsyncSession, user_id: UUID, email: str, *, keep_evidence: bool, audit: str
) -> None:
    params = {"id": user_id}
    # Lock parents before touching entries that a concurrent track delete would cascade.
    await session.execute(_LOCK_OWN_TRACKS, params)
    await session.execute(_PIN_LIKED_TRACKS, params)
    if keep_evidence:
        await _hand_over_evidence(session, user_id, email)
    await session.execute(_TARGETS_TABLE)
    for fill in _FILL_TARGETS:
        await session.execute(fill, params)
    await session.execute(_DELETE_ACTIONS)
    await session.execute(_DELETE_REPORTS)
    await session.execute(_SCRUB_AUDIT, params)

    playlists = list((await session.execute(_OTHER_PLAYLISTS_WITH_OWN_TRACKS, params)).scalars())
    if playlists:
        await session.execute(_LOCK_PLAYLISTS, {"ids": playlists})
        await session.execute(_DROP_OWN_TRACKS_FROM_PLAYLISTS, {"id": user_id, "ids": playlists})
        await session.execute(_COMPACT_PLAYLISTS, {"ids": playlists})
    removed_likes = await session.execute(_DELETE_LIKES, params)
    await stats.apply_like_delta(session, list(removed_likes.scalars()), -1)

    await session.execute(_DELETE_USER, params)
    await session.execute(_AUDIT, {"action": audit})


async def _erase(
    sessionmaker: async_sessionmaker[AsyncSession],
    storage: Storage,
    user_id: UUID,
    *,
    keep_evidence: bool,
    audit: str,
) -> bool:
    """Objects first, then the rows; False when the user is already gone."""
    async with sessionmaker() as session:
        user = (await session.execute(_USER_ROW, {"id": user_id})).first()
        await session.rollback()
    if user is None:
        return False
    avatar_dir = (
        user.avatar_key.rsplit("/", 1)[0] + "/"
        if is_tombstone(user.email) and user.avatar_key
        else avatar_prefix(str(user_id))
    )
    await _sweep_storage(
        sessionmaker, storage, user_id, keep_evidence=keep_evidence, avatar_dir=avatar_dir
    )
    async with sessionmaker() as session:
        await stats.lock_writes(session)
        user = (await session.execute(_ERASED_USER_ROW, {"id": user_id})).first()
        if user is None:
            return False
        await _remove_rows(session, user_id, user.email, keep_evidence=keep_evidence, audit=audit)
        await session.commit()
    return True


async def delete_account(
    sessionmaker: async_sessionmaker[AsyncSession], storage: Storage, user_id: UUID
) -> DeletionOutcome:
    """Remove an account that `request_deletion` marked `deleted`; safe to repeat.

    Returns `gone` when no such user exists (an earlier run finished) and `not_scheduled`,
    without touching anything, for a user whose status is not `deleted` or a tombstone
    (those go through `purge_evidence`). Content with an open report is kept for moderators.
    """
    async with sessionmaker() as session:
        user = (await session.execute(_USER_ROW, {"id": user_id})).first()
        await session.rollback()
    if user is None:
        return "gone"
    if user.status != "deleted" or is_tombstone(user.email):
        logger.error("delete_account for an account that is not deleted", user_id=str(user_id))
        return "not_scheduled"
    if not await _erase(
        sessionmaker, storage, user_id, keep_evidence=True, audit="account.deleted"
    ):
        return "gone"
    logger.info("account deleted", user_id=str(user_id))
    return "deleted"


@queue.task(DELETE_ACCOUNT)
async def delete_account_job(context: queue.JobContext, user_id: str) -> str:
    """Job: delete one account (idempotent; see `delete_account`)."""
    resources = queue.resources(context)
    return await delete_account(resources.sessionmaker, Storage(resources.settings), UUID(user_id))


_STUCK_DELETIONS = text(
    "SELECT u.id FROM users u WHERE u.status = 'deleted' AND u.email NOT LIKE '%@deleted.invalid' "
    "AND u.updated_at < now() - interval '5 minutes' "
    "AND NOT EXISTS (SELECT 1 FROM procrastinate_jobs j WHERE j.task_name = :kind "
    "AND j.args->>'user_id' = u.id::text AND j.status IN ('todo', 'doing')) ORDER BY u.updated_at"
)


async def requeue_deletions(session: AsyncSession) -> int:
    """Enqueue `accounts.delete_account` for deleted accounts whose job is gone or failed."""
    ids = list((await session.execute(_STUCK_DELETIONS, {"kind": DELETE_ACCOUNT})).scalars())
    added = 0
    for user_id in ids:
        job = await queue.enqueue(
            session, DELETE_ACCOUNT, {"user_id": str(user_id)}, idempotency_key=str(user_id)
        )
        added += job is not None
    await session.commit()
    if added:
        logger.info("account deletions enqueued again", count=added)
    return added


@queue.task(REQUEUE_DELETIONS)
async def requeue_deletions_job(context: queue.JobContext) -> int:
    """Periodic job: a deleted account whose job was lost or failed gets a new one."""
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        return await requeue_deletions(session)


# --- purging evidence -----------------------------------------------------------------------

_DUE_TOMBSTONES = text(
    "SELECT u.id FROM users u WHERE u.status = 'deleted' AND u.email LIKE '%@deleted.invalid' "
    "AND (u.updated_at < now() - make_interval(days => :days) OR NOT EXISTS ("
    "SELECT 1 FROM reports r WHERE r.status = 'open' AND ("
    "(r.target_type = 'user' AND r.target_id = u.id) "
    "OR (r.target_type = 'track' AND r.target_id IN "
    "(SELECT id FROM tracks WHERE owner_id = u.id)) "
    "OR (r.target_type = 'comment' AND r.target_id IN "
    "(SELECT id FROM comments WHERE author_id = u.id)) "
    "OR (r.target_type = 'playlist' AND r.target_id IN "
    "(SELECT id FROM playlists WHERE owner_id = u.id))))) "
    "ORDER BY u.updated_at LIMIT :limit"
)


async def purge_evidence(
    sessionmaker: async_sessionmaker[AsyncSession],
    storage: Storage,
    *,
    days: int = EVIDENCE_RETENTION_DAYS,
    limit: int = 50,
) -> int:
    """Delete the evidence of deleted accounts whose reports are all resolved, or that is
    older than `days`: its objects, then its rows with the reports and moderation actions
    about it. Returns how many tombstones were purged."""
    async with sessionmaker() as session:
        ids = list(
            (await session.execute(_DUE_TOMBSTONES, {"days": days, "limit": limit})).scalars()
        )
    purged = 0
    for tomb in ids:
        purged += await _erase(
            sessionmaker, storage, tomb, keep_evidence=False, audit="evidence.purged"
        )
    if purged:
        logger.info("evidence purged", count=purged)
    return purged


PURGE_EVIDENCE: Final = "accounts.purge_evidence"


@queue.task(PURGE_EVIDENCE)
async def purge_evidence_job(context: queue.JobContext) -> int:
    """Periodic job: evidence of deleted accounts goes once resolved, or after 90 days."""
    resources = queue.resources(context)
    return await purge_evidence(resources.sessionmaker, Storage(resources.settings))
