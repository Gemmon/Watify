"""An owner deletes a track whose upload has ended (#122, D-088).

- `delete_track`: a draft is discarded as before (`editing.discard_draft`). A track being
  uploaded or processed answers 409, and so does one a moderator removed. Any other track
  is erased at once, unless a report on it is open: then it becomes `removed` with
  `deleted_at` set, hidden from everyone, its owner included, and kept for moderators
  (D-029).
- `purge_deleted` (the periodic job `tracks.purge_deleted`): erases those kept tracks once
  no report on them is open, or `EVIDENCE_RETENTION_DAYS` after the deletion.

Erasing deletes the row, whose children cascade (likes, comments, stats, files, listens),
takes the track out of every playlist and closes the gaps (D-052), and records it in
`discarded_uploads`, which keeps it in the owner's daily quota and has
`editing.delete_discarded` delete objects that could not be deleted at once.
"""

import asyncio
from datetime import datetime, timedelta
from typing import Final
from uuid import UUID

import structlog
from botocore.exceptions import BotoCoreError, ClientError
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.deletion import EVIDENCE_RETENTION_DAYS
from watify.domain.tracks import DRAFT_TTL, TrackStatus
from watify.storage import Storage, track_prefix
from watify.tracks import editing, service

logger = structlog.stdlib.get_logger("watify.tracks")

DELETED_BY_OWNER: Final = "deleted_by_owner"
PURGE_BATCH: Final = 100

# Still on its way to playable: the worker holds it, so the owner waits for the outcome.
_IN_PROGRESS: Final = frozenset({TrackStatus.UPLOADED, TrackStatus.PROCESSING})
# States a reported track can leave for `removed`; the others have nothing anyone could see.
_HIDEABLE: Final = frozenset(
    {TrackStatus.READY, TrackStatus.PUBLISHED, TrackStatus.HELD_FOR_REVIEW}
)

_OPEN_REPORT = text(
    "SELECT EXISTS (SELECT 1 FROM reports WHERE status = 'open' "
    "AND target_type = 'track' AND target_id = :id)"
)
_UUIDS = ARRAY(PG_UUID(as_uuid=True))
_PLAYLISTS_WITH_TRACK = text(
    "SELECT DISTINCT playlist_id FROM playlist_tracks WHERE track_id = :id ORDER BY playlist_id"
)
_LOCK_PLAYLISTS = text(
    "SELECT id FROM playlists WHERE id = ANY(:ids) ORDER BY id FOR UPDATE"
).bindparams(bindparam("ids", type_=_UUIDS))
_DROP_FROM_PLAYLISTS = text(
    "DELETE FROM playlist_tracks WHERE track_id = :id AND playlist_id = ANY(:ids)"
).bindparams(bindparam("ids", type_=_UUIDS))
# Positions stay contiguous from 0 (D-052); the primary key is deferred, so one UPDATE shifts.
_COMPACT_PLAYLISTS = text(
    "UPDATE playlist_tracks pt SET position = r.n FROM ("
    "SELECT playlist_id, position, "
    "row_number() OVER (PARTITION BY playlist_id ORDER BY position) - 1 AS n "
    "FROM playlist_tracks WHERE playlist_id = ANY(:ids)) r "
    "WHERE pt.playlist_id = r.playlist_id AND pt.position = r.position AND r.n <> r.position"
).bindparams(bindparam("ids", type_=_UUIDS))
_REMEMBER = text(
    "INSERT INTO discarded_uploads (track_id, owner_id, created_at, delete_after) "
    "VALUES (:id, :owner, :created_at, greatest(:created_at + :ttl, now())) "
    "ON CONFLICT (track_id) DO NOTHING"
)
_PURGE_DUE = text(
    "SELECT id, owner_id, created_at FROM tracks t WHERE t.deleted_at IS NOT NULL "
    "AND (t.deleted_at < now() - :retention OR NOT EXISTS (SELECT 1 FROM reports r "
    "WHERE r.status = 'open' AND r.target_type = 'track' AND r.target_id = t.id)) "
    "ORDER BY t.deleted_at, t.id LIMIT :limit FOR UPDATE SKIP LOCKED"
)


async def delete_track(
    session: AsyncSession, storage: Storage, track_id: UUID, owner_id: UUID
) -> None:
    """Delete the owner's track (see the module docstring). Commits; 404 for anyone else."""
    # As in `discard_draft`: account erasure locks the user before its tracks.
    await session.execute(
        text("SELECT id FROM users WHERE id = :owner FOR KEY SHARE"), {"owner": owner_id}
    )
    track = await service.owned_track_for_update(session, track_id, owner_id)
    if track.status is TrackStatus.DRAFT:
        await session.rollback()
        await editing.discard_draft(session, storage, track_id, owner_id)
        return
    if track.status in _IN_PROGRESS:
        await session.rollback()
        raise editing.wrong_state(track, "Wait until processing has ended, then delete it.")
    if track.status is TrackStatus.REMOVED:
        await session.rollback()
        raise editing.wrong_state(track, "A removed track stays as the moderator left it.")
    reported = bool((await session.execute(_OPEN_REPORT, {"id": track.id})).scalar())
    if reported and track.status in _HIDEABLE:
        await service.change_status(
            session, track.id, track.status, TrackStatus.REMOVED, reason=DELETED_BY_OWNER
        )
        await session.execute(
            text("UPDATE tracks SET deleted_at = now() WHERE id = :id"), {"id": track.id}
        )
        await session.commit()
        logger.info("track deleted by its owner, kept for a report", track_id=str(track.id))
        return
    await _erase_rows(session, track.id, track.owner_id, track.created_at)
    await session.commit()
    logger.info("track deleted by its owner", track_id=str(track.id))
    await _delete_objects(storage, track.id)


async def purge_deleted(session: AsyncSession, storage: Storage) -> int:
    """Erase kept tracks whose reports are closed or old enough; how many. Commits."""
    retention = timedelta(days=EVIDENCE_RETENTION_DAYS)
    purged = 0
    while True:
        rows = (
            await session.execute(_PURGE_DUE, {"retention": retention, "limit": PURGE_BATCH})
        ).all()
        if not rows:
            return purged
        erased: list[UUID] = []
        for row in rows:
            await _erase_rows(session, row.id, row.owner_id, row.created_at)
            erased.append(row.id)
        await session.commit()
        for track_id in erased:
            await _delete_objects(storage, track_id)
        purged += len(erased)


async def _erase_rows(
    session: AsyncSession, track_id: UUID, owner_id: UUID, created_at: datetime
) -> None:
    """Take the locked track out of playlists, remember it and delete its row."""
    playlists = list((await session.execute(_PLAYLISTS_WITH_TRACK, {"id": track_id})).scalars())
    if playlists:
        await session.execute(_LOCK_PLAYLISTS, {"ids": playlists})
        await session.execute(_DROP_FROM_PLAYLISTS, {"id": track_id, "ids": playlists})
        await session.execute(_COMPACT_PLAYLISTS, {"ids": playlists})
    await session.execute(
        _REMEMBER,
        {"id": track_id, "owner": owner_id, "created_at": created_at, "ttl": DRAFT_TTL},
    )
    await session.execute(text("DELETE FROM tracks WHERE id = :id"), {"id": track_id})


async def _delete_objects(storage: Storage, track_id: UUID) -> None:
    try:
        await asyncio.to_thread(storage.delete_prefix, track_prefix(str(track_id)))
    except (BotoCoreError, ClientError) as error:
        # `delete_discarded` deletes them later.
        logger.warning(
            "objects of a deleted track not deleted yet",
            track_id=str(track_id),
            error=type(error).__name__,
        )
