"""What an owner does to a track besides uploading and publishing it (U6, D-075).

- `update_details`: title, description, tags, visibility, "publish when ready", and the end
  of `details_pending`, which hands a draft made while its form was still open to the server.
- `renew_upload`: new upload links for the same draft.
- `sign_parts`: for a draft sent in parts, what has arrived and links for the rest (D-076).
- `discard_draft`: the owner picked another file. The draft is deleted; a row in
  `discarded_uploads` keeps it in the daily quota's count and has `delete_discarded` (in the
  periodic job `tracks.delete_stale_drafts`) delete what a PUT still running then stored.

Each locks the track's row, so it cannot cross `complete`, the worker or the cleanup.
"""

import asyncio
from collections.abc import Mapping
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Final
from uuid import UUID

import structlog
from botocore.exceptions import BotoCoreError, ClientError
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.service import may_upload
from watify.api.problems import PROBLEM_TYPE_BASE, ProblemError
from watify.domain.tracks import DRAFT_TTL, EDITABLE, UPLOAD_IN_FLIGHT, TrackStatus
from watify.search_index import refresh_search_documents
from watify.storage import Storage, track_prefix
from watify.tracks import parts, service

logger = structlog.stdlib.get_logger("watify.tracks")

UPLOAD_DRAFT_EXPIRED: Final = PROBLEM_TYPE_BASE + "upload-draft-expired"
UPLOAD_NOT_IN_PARTS: Final = PROBLEM_TYPE_BASE + "upload-not-in-parts"

# The columns of `tracks` that `update_details` may set.
_EDITABLE_COLUMNS: Final = (
    "title",
    "description",
    "tags",
    "visibility",
    "publish_when_ready",
    "details_pending",
)


async def update_details(
    session: AsyncSession,
    track_id: UUID,
    owner_id: UUID,
    changes: Mapping[str, object],
    *,
    active_model_version: str,
) -> service.Track:
    """Set the columns in `changes` (validated by the caller), leave the others. Commits.

    `publish_when_ready` counts until processing ends. Under the row's lock it is either seen
    by the worker or comes after it; then turning it on publishes a `ready` track here, and
    turning it off once the track is published is a 409, so the answer is always what holds.
    """
    track = await service.owned_track_for_update(session, track_id, owner_id)
    if track.status not in EDITABLE:
        await session.rollback()
        raise wrong_state(track, "A rejected or removed track cannot be edited.")
    columns = [column for column in _EDITABLE_COLUMNS if column in changes]
    if not columns:
        await session.rollback()
        return track
    publish = changes.get("publish_when_ready", track.publish_when_ready)
    publish_changed = publish != track.publish_when_ready
    if publish_changed and not publish and track.status is TrackStatus.PUBLISHED:
        await session.rollback()
        raise wrong_state(track, "The track is already published. Make it private to hide it.")

    await session.execute(
        # Only names from _EDITABLE_COLUMNS are interpolated; values are bound.
        # nosemgrep: avoid-sqlalchemy-text
        text(
            f"UPDATE tracks SET {', '.join(f'{column} = :{column}' for column in columns)}, "
            "updated_at = now() WHERE id = :id"
        ),
        {"id": track.id, **{column: changes[column] for column in columns}},
    )
    await refresh_search_documents(session, [track.id], active_model_version)
    if publish_changed and publish and track.status is TrackStatus.READY:
        await service.change_status(session, track.id, TrackStatus.READY, TrackStatus.PUBLISHED)
    edited = await service.owned_track(session, track.id)
    if track.status is TrackStatus.DRAFT and track.details_pending and not edited.details_pending:
        await service.watch_upload(session, track.id)
    await session.commit()
    return edited


async def renew_upload(
    session: AsyncSession,
    track_id: UUID,
    owner_id: UUID,
    *,
    cover_expected: bool,
    upload_url_expires_seconds: int,
) -> service.Track:
    """Give the draft a new link lifetime, starting now; the caller signs the links. Commits.

    The same draft, so it does not count towards the daily quota again. Only while the draft
    is younger than DRAFT_TTL (410): a draft cannot be kept alive for ever.
    """
    track = await _renewable_draft(session, track_id, owner_id)
    renewed = await _renew(session, track, cover_expected, upload_url_expires_seconds)
    await session.commit()
    return renewed


@dataclass(frozen=True)
class PartsToSend:
    track: service.Track
    upload: parts.PartedUpload
    upload_id: str | None  # None when the parts were put together already
    arrived: list[int]

    @property
    def missing(self) -> list[int]:
        return sorted(set(self.upload.numbers) - set(self.arrived))


async def sign_parts(
    session: AsyncSession,
    storage: Storage,
    track_id: UUID,
    owner_id: UUID,
    *,
    upload_url_expires_seconds: int,
) -> PartsToSend:
    """Which parts of the draft have arrived, and which the caller is to sign. Commits.

    Renews the draft like `renew_upload`, so the server looks for the file again, also when
    the client comes back hours later. Starts the multipart upload when none is open: at the
    first call, or when storage has dropped it, and then every part is missing.
    """
    track = await _renewable_draft(session, track_id, owner_id)
    # Account deletion locks this row while sweeping storage. Check the owner again
    # after acquiring it, so a request authorized before account closure cannot start parts.
    if not await may_upload(session, owner_id):
        await session.rollback()
        raise ProblemError(403, "Uploading is no longer available for this account.")
    upload = await parts.find(session, track.id)
    if upload is None:
        await session.rollback()
        raise ProblemError(
            409,
            "This upload was not started in parts: send the file with one PUT.",
            type_=UPLOAD_NOT_IN_PARTS,
            title="Not an upload in parts",
        )
    found = await parts.look(storage, upload)
    upload_id = upload.upload_id
    if found.stored_size is not None:
        upload_id = None
    elif found.parts is None:
        upload_id = await parts.start(session, storage, upload)
    renewed = await _renew(session, track, False, upload_url_expires_seconds)
    await session.commit()
    return PartsToSend(renewed, upload, upload_id, parts.arrived(upload, found))


async def _renewable_draft(session: AsyncSession, track_id: UUID, owner_id: UUID) -> service.Track:
    """Lock the owner's draft; 409 once the upload has ended, 410 once it is too old."""
    track = await service.owned_track_for_update(session, track_id, owner_id)
    if track.status is not TrackStatus.DRAFT:
        await session.rollback()
        raise wrong_state(track, "The upload has already ended; it needs no new link.")
    if datetime.now(UTC) >= track.created_at + DRAFT_TTL:
        await session.rollback()
        raise ProblemError(
            410,
            "This upload was started more than 24 hours ago. Start a new one.",
            type_=UPLOAD_DRAFT_EXPIRED,
            title="Upload expired",
        )
    return track


async def _renew(
    session: AsyncSession,
    track: service.Track,
    cover_expected: bool,
    upload_url_expires_seconds: int,
) -> service.Track:
    """Move the end of the links' life, and have the worker look until after it."""
    await session.execute(
        text(
            "UPDATE tracks SET upload_expires_at = now() + :link_lifetime, "
            "cover_expected = cover_expected OR :cover_expected, updated_at = now() "
            "WHERE id = :id"
        ),
        {
            "id": track.id,
            "link_lifetime": timedelta(seconds=upload_url_expires_seconds),
            "cover_expected": cover_expected,
        },
    )
    if not track.details_pending:
        await service.watch_upload(session, track.id)
    return await service.owned_track(session, track.id)


async def discard_draft(
    session: AsyncSession, storage: Storage, track_id: UUID, owner_id: UUID
) -> None:
    """Delete a draft with its objects and parts; 409 once the upload has ended. Commits."""
    # discarded_uploads references the owner. Acquire that lock before locking the track:
    # account erasure locks the user FOR UPDATE before its owned tracks, so the two queue.
    await session.execute(
        text("SELECT id FROM users WHERE id = :owner FOR KEY SHARE"), {"owner": owner_id}
    )
    track = await service.owned_track_for_update(session, track_id, owner_id)
    if track.status is not TrackStatus.DRAFT:
        await session.rollback()
        raise wrong_state(track, "Only an upload that has not ended can be discarded.")
    await session.execute(
        text(
            "INSERT INTO discarded_uploads (track_id, owner_id, created_at, delete_after) "
            "VALUES (:id, :owner, :created_at, :delete_after)"
        ),
        {
            "id": track.id,
            "owner": owner_id,
            "created_at": track.created_at,
            "delete_after": max(
                track.created_at + DRAFT_TTL, track.upload_expires_at + UPLOAD_IN_FLIGHT
            ),
        },
    )
    await session.execute(text("DELETE FROM tracks WHERE id = :id"), {"id": track.id})
    await session.commit()
    logger.info("draft discarded", track_id=str(track.id))
    try:
        await asyncio.to_thread(storage.delete_prefix, track_prefix(str(track.id)))
    except (BotoCoreError, ClientError) as error:
        # `delete_discarded` deletes them later.
        logger.warning(
            "objects of a discarded draft not deleted yet",
            track_id=str(track.id),
            error=type(error).__name__,
        )


DISCARDED_BATCH: Final = 100

_DISCARDED_DUE = text(
    "SELECT track_id FROM discarded_uploads WHERE delete_after < now() "
    "ORDER BY delete_after LIMIT :limit FOR UPDATE SKIP LOCKED"
)
_FORGET_DISCARDED = text("DELETE FROM discarded_uploads WHERE track_id = ANY(:ids)").bindparams(
    bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True)))
)


async def delete_discarded(session: AsyncSession, storage: Storage) -> int:
    """Delete what arrived after a draft was discarded, then forget the draft; how many."""
    deleted = 0
    while True:
        ids = list((await session.execute(_DISCARDED_DUE, {"limit": DISCARDED_BATCH})).scalars())
        if not ids:
            return deleted
        for track_id in ids:
            await asyncio.to_thread(storage.delete_prefix, track_prefix(str(track_id)))
        await session.execute(_FORGET_DISCARDED, {"ids": ids})
        await session.commit()
        deleted += len(ids)


def wrong_state(track: service.Track, detail: str) -> ProblemError:
    return ProblemError(
        409,
        f"{detail} This track is {track.status}.",
        type_=service.ILLEGAL_TRANSITION,
        title="Not allowed in this state",
        extensions={"track_status": track.status.value},
    )
