"""Track writes and reads on the database (#9).

`change_status` is the only code that writes `tracks.status`: it checks the move with
the state machine (`watify.domain.tracks`) and updates the row only if it is still in
the state the caller saw. The API functions here raise `ProblemError` for answers a
client must handle; each runs in the caller's session, and the caller commits, except
where a function says it commits itself.
"""

import asyncio
from collections.abc import Sequence
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from enum import StrEnum
from typing import Any, Final
from uuid import UUID

import structlog
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue
from watify.api.problems import PROBLEM_TYPE_BASE, ProblemError
from watify.domain.tracks import (
    COMPLETED,
    FIRST_ARRIVAL_CHECK,
    FREE_DISCARDS,
    MAX_COVER_BYTES,
    MAX_UPLOAD_BYTES,
    QUOTA_WINDOW,
    SNIFF_BYTES,
    IllegalTransitionError,
    RejectReason,
    TrackStatus,
    Visibility,
    check_transition,
    looks_like_audio,
    looks_like_image,
    quota_resets_at,
)
from watify.search_index import refresh_search_documents
from watify.storage import Storage, cover_upload_key, original_key, track_prefix
from watify.tracks import parts
from watify.visibility import track_visible, visibility_params

logger = structlog.stdlib.get_logger("watify.tracks")

PROCESS_TRACK: Final = "tracks.process_track"
# Queued in the transaction that makes a track ready (D-051); see `watify.tracks.analyze`.
ANALYZE_TRACK: Final = "tracks.analyze_track"
# Queued for every draft, with a delay (D-074); see `watify.tracks.arrival`.
FINISH_UPLOAD: Final = "tracks.finish_upload"

UPLOAD_QUOTA_EXCEEDED: Final = PROBLEM_TYPE_BASE + "upload-quota-exceeded"
UPLOAD_NOT_FOUND: Final = PROBLEM_TYPE_BASE + "upload-not-found"
UPLOAD_DETAILS_PENDING: Final = PROBLEM_TYPE_BASE + "upload-details-pending"
UPLOAD_URL_EXPIRED: Final = PROBLEM_TYPE_BASE + "upload-url-expired"
UPLOAD_TOO_LARGE: Final = PROBLEM_TYPE_BASE + "upload-too-large"
UPLOAD_NOT_AUDIO: Final = PROBLEM_TYPE_BASE + "upload-not-audio"
ILLEGAL_TRANSITION: Final = PROBLEM_TYPE_BASE + "illegal-transition"

_TRACK_COLUMNS: Final = (
    "t.id, t.owner_id, t.title, t.description, t.tags, t.status, t.status_reason, "
    "t.visibility, t.publish_when_ready, t.duration_ms, t.published_at, t.created_at, "
    "t.updated_at, t.upload_expires_at, t.cover_expected, t.details_pending"
)


@dataclass(frozen=True)
class Track:
    id: UUID
    owner_id: UUID
    title: str
    description: str | None
    tags: list[str]
    status: TrackStatus
    status_reason: str | None
    visibility: Visibility
    publish_when_ready: bool
    duration_ms: int | None
    published_at: datetime | None
    created_at: datetime
    updated_at: datetime
    # Of use while the track is a draft: when its upload links stop working, whether a link
    # for a cover was handed out, and whether the owner is still filling in the form, so that
    # nobody may finish the upload yet (D-075).
    upload_expires_at: datetime
    cover_expected: bool
    details_pending: bool


def _track(row: Any) -> Track:
    return Track(
        id=row.id,
        owner_id=row.owner_id,
        title=row.title,
        description=row.description,
        tags=list(row.tags),
        status=TrackStatus(row.status),
        status_reason=row.status_reason,
        visibility=Visibility(row.visibility),
        publish_when_ready=row.publish_when_ready,
        duration_ms=row.duration_ms,
        published_at=row.published_at,
        created_at=row.created_at,
        updated_at=row.updated_at,
        upload_expires_at=row.upload_expires_at,
        cover_expected=row.cover_expected,
        details_pending=row.details_pending,
    )


# For other modules that select tracks (likes, playlists): the same columns and row mapper.
TRACK_COLUMNS: Final = _TRACK_COLUMNS
track_from_row = _track


async def list_owned_tracks(
    session: AsyncSession,
    owner_id: UUID,
    *,
    status: TrackStatus | None,
    after: tuple[datetime, UUID] | None,
    limit: int,
) -> list[Track]:
    """Newest retained tracks of this owner. Discarded and deleted tracks have no row."""
    status_filter = "AND t.status = :status" if status is not None else ""
    keyset = "AND (t.created_at, t.id) < (:after_at, :after_id)" if after else ""
    params: dict[str, Any] = {"owner": owner_id, "limit": limit}
    if status is not None:
        params["status"] = status.value
    if after:
        params.update(after_at=after[0], after_id=after[1])
    rows = await session.execute(
        # Only constants and fixed clauses are interpolated; all values are bound.
        # nosemgrep: avoid-sqlalchemy-text
        text(
            f"SELECT {TRACK_COLUMNS} FROM tracks t WHERE t.owner_id = :owner "
            f"{status_filter} {keyset} ORDER BY t.created_at DESC, t.id DESC LIMIT :limit"
        ),
        params,
    )
    return [_track(row) for row in rows]


class StatusChangedError(RuntimeError):
    """The row was no longer in the state the caller read (a concurrent change)."""


async def change_status(
    session: AsyncSession,
    track_id: UUID,
    current: TrackStatus,
    target: TrackStatus,
    *,
    reason: str | None = None,
) -> None:
    """Move the track from `current` to `target`, in the caller's transaction.

    Raises IllegalTransitionError for a move the state machine forbids, and
    StatusChangedError when the row is not in `current` any more. `status_reason` is set
    to `reason` (cleared without one); publishing sets `published_at` the first time.
    """
    check_transition(current, target)
    result = await session.execute(
        text(
            "UPDATE tracks SET status = :target, status_reason = :reason, updated_at = now(), "
            "published_at = CASE WHEN :target = 'published' "
            "THEN coalesce(published_at, now()) ELSE published_at END "
            "WHERE id = :id AND status = :current"
        ),
        {"id": track_id, "current": current.value, "target": target.value, "reason": reason},
    )
    if getattr(result, "rowcount", 0) != 1:
        raise StatusChangedError(f"track {track_id} is not {current} any more")
    logger.info("track status", track_id=str(track_id), status=target.value, reason=reason)


# --- reads --------------------------------------------------------------------------------


async def visible_track(session: AsyncSession, track_id: UUID, viewer_id: UUID | None) -> Track:
    """The track if the viewer may see it (`watify.visibility`), else 404."""
    row = (
        await session.execute(
            # Only constants and a validated alias are interpolated; user values are bound (:id).
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_TRACK_COLUMNS} FROM tracks t WHERE t.id = :id AND {track_visible('t')}"
            ),
            {"id": track_id, **visibility_params(viewer_id)},
        )
    ).first()
    if row is None:
        raise track_not_found()
    return _track(row)


async def _owned_track_for_update(session: AsyncSession, track_id: UUID, owner_id: UUID) -> Track:
    row = (
        await session.execute(
            # Only constants are interpolated; user values are bound (:id, :owner).
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_TRACK_COLUMNS} FROM tracks t "
                "WHERE t.id = :id AND t.owner_id = :owner FOR UPDATE"
            ),
            {"id": track_id, "owner": owner_id},
        )
    ).first()
    if row is None:
        raise track_not_found()
    return _track(row)


async def open_draft_for_update(session: AsyncSession, track_id: UUID) -> Track | None:
    """Lock a draft the server may finish; None when it is gone, no longer a draft, or its
    owner is still filling in the form."""
    row = (
        await session.execute(
            # Only the constant column list is interpolated; the id is bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_TRACK_COLUMNS} FROM tracks t "
                "WHERE t.id = :id AND t.status = 'draft' AND NOT t.details_pending FOR UPDATE"
            ),
            {"id": track_id},
        )
    ).first()
    return _track(row) if row is not None else None


# For `watify.tracks.overrides`: lock the owner's track row.
owned_track_for_update = _owned_track_for_update


@dataclass(frozen=True)
class MediaFile:
    kind: str
    variant: str | None
    storage_key: str


async def media_files(session: AsyncSession, track_id: UUID) -> list[MediaFile]:
    """Cover and peaks objects that exist (the stream is served by GET /tracks/{id}/stream)."""
    rows = await session.execute(
        text(
            "SELECT kind, variant, storage_key FROM track_files WHERE track_id = :id "
            "AND kind IN ('cover', 'peaks') AND storage_key IS NOT NULL "
            "AND object_deleted_at IS NULL"
        ),
        {"id": track_id},
    )
    return [MediaFile(row.kind, row.variant, row.storage_key) for row in rows]


async def stream_key_of(session: AsyncSession, track_id: UUID) -> str | None:
    """The key of the track's stream file, or None before processing made one."""
    return (
        await session.execute(
            text(
                "SELECT storage_key FROM track_files WHERE track_id = :id AND kind = 'stream' "
                "AND storage_key IS NOT NULL AND object_deleted_at IS NULL"
            ),
            {"id": track_id},
        )
    ).scalar_one_or_none()


async def active_analysis(session: AsyncSession, track_id: UUID, model_version: str) -> Any:
    """The newest analysis row of the active analyzer version, or None."""
    return (
        await session.execute(
            text(
                "SELECT bpm, bpm_confidence, octave_flag, key, scale, loudness_lufs, "
                "top_genre, top_style FROM track_analysis "
                "WHERE track_id = :id AND model_version = :version "
                "ORDER BY created_at DESC LIMIT 1"
            ),
            {"id": track_id, "version": model_version},
        )
    ).first()


async def analysis_failed(session: AsyncSession, track_id: UUID, model_version: str) -> bool:
    """True when the analysis job of this version ran out of retries (D-051)."""
    found = (
        await session.execute(
            text(
                "SELECT 1 FROM track_analysis_failures "
                "WHERE track_id = :id AND model_version = :version"
            ),
            {"id": track_id, "version": model_version},
        )
    ).first()
    return found is not None


# --- drafts -------------------------------------------------------------------------------


@dataclass(frozen=True)
class NewTrack:
    title: str
    description: str | None
    tags: Sequence[str]
    visibility: Visibility
    publish_when_ready: bool = False
    cover_expected: bool = False
    details_pending: bool = False
    # Set when the file will be sent in parts (D-076): its size and media type.
    parts_size_bytes: int | None = None
    content_type: str = ""


@dataclass(frozen=True)
class UploadQuota:
    limit: int
    used: int
    remaining: int
    resets_at: datetime | None


async def upload_quota(session: AsyncSession, owner_id: UUID, limit: int) -> UploadQuota:
    """Count this owner's drafts and chargeable discards in the rolling window."""
    usage = (
        await session.execute(
            text(
                "WITH discarded AS ("
                "SELECT created_at FROM discarded_uploads "
                "WHERE owner_id = :owner AND created_at > now() - :window "
                "ORDER BY created_at DESC OFFSET :free"
                "), counted AS ("
                "SELECT created_at FROM tracks "
                "WHERE owner_id = :owner AND created_at > now() - :window "
                "UNION ALL SELECT created_at FROM discarded"
                ") SELECT array_agg(created_at ORDER BY created_at) FROM counted"
            ),
            {"owner": owner_id, "window": QUOTA_WINDOW, "free": FREE_DISCARDS},
        )
    ).scalar_one()
    timestamps: list[datetime] = usage or []
    used = len(timestamps)
    # When over the limit (for example after a config change), several entries must expire
    # before one slot opens. Otherwise report the next time the count drops.
    resets_at = quota_resets_at(timestamps[max(0, used - limit)]) if used and limit else None
    return UploadQuota(limit, used, max(0, limit - used), resets_at)


async def create_draft(
    session: AsyncSession,
    owner_id: UUID,
    new: NewTrack,
    *,
    daily_quota: int,
    upload_url_expires_seconds: int,
    active_model_version: str,
) -> Track:
    """Insert a draft and its `original` file row; 429 once the daily quota is used up.

    The worker is woken to look for the file, so the upload ends without the client (D-074);
    with `details_pending` that waits for `watify.tracks.editing.update_details` (D-075).
    """
    # One user's drafts are created one at a time, so two requests cannot both pass the
    # quota check.
    await session.execute(text("SELECT 1 FROM users WHERE id = :id FOR UPDATE"), {"id": owner_id})
    quota = await upload_quota(session, owner_id, daily_quota)
    if quota.remaining == 0:
        raise quota_exceeded(quota)
    row = (
        await session.execute(
            # Only the constant column list is interpolated; values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "INSERT INTO tracks AS t (owner_id, title, description, tags, visibility, "
                "publish_when_ready, cover_expected, details_pending, upload_expires_at) "
                "VALUES (:owner, :title, :description, :tags, :visibility, "
                ":publish_when_ready, :cover_expected, :details_pending, now() + :link_lifetime) "
                f"RETURNING {_TRACK_COLUMNS}"
            ),
            {
                "owner": owner_id,
                "title": new.title,
                "description": new.description,
                "tags": list(new.tags),
                "visibility": new.visibility.value,
                "publish_when_ready": new.publish_when_ready,
                "cover_expected": new.cover_expected,
                "details_pending": new.details_pending,
                "link_lifetime": timedelta(seconds=upload_url_expires_seconds),
            },
        )
    ).one()
    track = _track(row)
    await session.execute(
        text(
            "INSERT INTO track_files (track_id, kind, storage_key) "
            "VALUES (:track, 'original', :key)"
        ),
        {"track": track.id, "key": original_key(str(track.id))},
    )
    if new.parts_size_bytes is not None:
        await parts.plan(session, track.id, new.parts_size_bytes, new.content_type)
    await refresh_search_documents(session, [track.id], active_model_version)
    if not new.details_pending:
        await watch_upload(session, track.id)
    return track


async def watch_upload(
    session: AsyncSession, track_id: UUID, delay: timedelta = FIRST_ARRIVAL_CHECK
) -> None:
    """Have the worker look for the draft's file after `delay` (once, however often asked)."""
    await queue.enqueue_and_wake(
        session,
        FINISH_UPLOAD,
        {"track_id": str(track_id)},
        idempotency_key=str(track_id),
        delay=delay,
    )


# --- complete -----------------------------------------------------------------------------


class Arrival(StrEnum):
    """What `finish_if_arrived` found."""

    FINISHED = "finished"  # now `uploaded`, with its processing job
    REJECTED = "rejected"  # over the limit or not audio; the objects are deleted
    NOT_ARRIVED = "not_arrived"
    COVER_IN_FLIGHT = "cover_in_flight"  # the audio is here, the cover may still come


@dataclass(frozen=True)
class ArrivalCheck:
    arrival: Arrival
    reason: RejectReason | None = None  # for REJECTED
    cover_wait: timedelta | None = None  # for COVER_IN_FLIGHT: how much longer to wait


async def _arrived_size(
    session: AsyncSession, storage: Storage, track: Track, in_parts: parts.PartedUpload | None
) -> int | None:
    """Size of the draft's original, or None while it is not all there.

    A PUT object becomes visible only once all its bytes have arrived, so finding it is
    enough. An upload in parts is put together here once every part is there (D-076).
    """
    if in_parts is not None:
        return await parts.arrived_size(session, storage, in_parts)
    return await asyncio.to_thread(storage.head, original_key(str(track.id)))


async def finish_if_arrived(
    session: AsyncSession, storage: Storage, track: Track, *, cover_grace: timedelta | None = None
) -> ArrivalCheck:
    """If the draft's file has arrived: check it, then `draft` → `uploaded` and enqueue
    processing, or reject it.

    The one way an upload ends, for `complete` and for the worker (`watify.tracks.arrival`,
    D-074). The caller holds the lock on the track's row, has read it as a draft, and
    commits: the lock and the status make one processing job however many callers there are.

    With `cover_grace`, a cover that was promised but is not there yet is waited for: that
    long after the audio arrived or the owner last touched the draft, whichever is later.
    """
    in_parts = await parts.find(session, track.id)
    size = await _arrived_size(session, storage, track, in_parts)
    if size is None:
        return ArrivalCheck(Arrival.NOT_ARRIVED)

    key = original_key(str(track.id))
    reason: RejectReason | None = None
    if size > MAX_UPLOAD_BYTES:
        reason = RejectReason.TOO_LARGE
    else:
        start = await asyncio.to_thread(storage.read_start, key, SNIFF_BYTES)
        if not looks_like_audio(start or b""):
            reason = RejectReason.NOT_AUDIO
    if reason is not None:
        await reject_and_delete(session, storage, track.id, TrackStatus.DRAFT, reason)
        await parts.forget(session, track.id)
        return ArrivalCheck(Arrival.REJECTED, reason=reason)

    if cover_grace is not None and track.cover_expected:
        wait = await _cover_wait(session, storage, track, cover_grace)
        if wait > timedelta(0):
            return ArrivalCheck(Arrival.COVER_IN_FLIGHT, cover_wait=wait)
    await _check_cover(storage, str(track.id))
    await session.execute(
        text(
            "UPDATE track_files SET size_bytes = :size WHERE track_id = :id AND kind = 'original'"
        ),
        {"id": track.id, "size": size},
    )
    await parts.forget(session, track.id)
    await change_status(session, track.id, TrackStatus.DRAFT, TrackStatus.UPLOADED)
    await queue.enqueue_and_wake(
        session, PROCESS_TRACK, {"track_id": str(track.id)}, idempotency_key=str(track.id)
    )
    return ArrivalCheck(Arrival.FINISHED)


async def _cover_wait(
    session: AsyncSession, storage: Storage, track: Track, grace: timedelta
) -> timedelta:
    """How much longer a cover that is not there may still take; zero or less: go on."""
    key = str(track.id)
    if await asyncio.to_thread(storage.head, cover_upload_key(key)) is not None:
        return timedelta(0)
    # S3 dates an object made of parts from the start of the upload, so that is kept here.
    in_parts = await parts.find(session, track.id)
    arrived_at = (
        in_parts.completed_at
        if in_parts is not None
        else await asyncio.to_thread(storage.last_modified, original_key(key))
    )
    since = max(arrived_at or track.updated_at, track.updated_at)
    return since + grace - datetime.now(UTC)


async def complete_upload(
    session: AsyncSession, storage: Storage, track_id: UUID, owner_id: UUID
) -> Track:
    """Finish the upload now (`finish_if_arrived`) instead of when the worker looks.

    Idempotent: a track already past `draft` is returned as it is, and a track rejected
    here or by the worker gets the rejection again. A cover that has not arrived is not
    waited for: the client says it is done. Commits, also before the 422.
    """
    track = await _owned_track_for_update(session, track_id, owner_id)
    if track.status in COMPLETED:
        return track
    if track.status is TrackStatus.REJECTED:
        _raise_rejection(track.status_reason)
        return track
    if track.details_pending:
        await session.rollback()
        raise ProblemError(
            409,
            "The details of this upload are not final yet. Send them with PATCH "
            "/tracks/{id} and details_pending false first.",
            type_=UPLOAD_DETAILS_PENDING,
            title="Details not final",
        )

    found = await finish_if_arrived(session, storage, track)
    if found.arrival is Arrival.NOT_ARRIVED:
        await session.rollback()
        if datetime.now(UTC) >= track.upload_expires_at:
            raise ProblemError(
                410,
                "The upload URL expired before the file arrived. Renew it, or start a new upload.",
                type_=UPLOAD_URL_EXPIRED,
                title="Upload URL expired",
                extensions={"expired_at": track.upload_expires_at.isoformat()},
            )
        raise ProblemError(
            409,
            "The file, or a part of it, has not arrived yet. Upload it with the URLs you were "
            "given first.",
            type_=UPLOAD_NOT_FOUND,
            title="Upload not found",
        )
    await session.commit()
    if found.reason is not None:
        _raise_rejection(found.reason)
    return await _owned_track(session, track.id)


async def _owned_track(session: AsyncSession, track_id: UUID) -> Track:
    row = (
        await session.execute(
            # Only the constant column list is interpolated; the id is bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(f"SELECT {_TRACK_COLUMNS} FROM tracks t WHERE t.id = :id"),
            {"id": track_id},
        )
    ).one()
    return _track(row)


# For `watify.tracks.editing`.
owned_track = _owned_track


async def _check_cover(storage: Storage, track_id: str) -> None:
    """An uploaded cover that is too large or not an image is deleted; the track goes on."""
    key = cover_upload_key(track_id)
    size = await asyncio.to_thread(storage.head, key)
    if size is None:
        return
    start = await asyncio.to_thread(storage.read_start, key, SNIFF_BYTES)
    if size > MAX_COVER_BYTES or not looks_like_image(start or b""):
        await asyncio.to_thread(storage.delete, key)
        logger.info("cover dropped", track_id=track_id, size=size)


async def reject_and_delete(
    session: AsyncSession,
    storage: Storage,
    track_id: UUID,
    current: TrackStatus,
    reason: RejectReason,
) -> None:
    """Delete every object of the track and mark it `rejected` (the caller commits).

    The `original` row stays, without its key, so a hash the worker stored keeps
    working for duplicate detection (D-019).
    """
    await asyncio.to_thread(storage.delete_prefix, track_prefix(str(track_id)))
    await session.execute(
        text(
            "UPDATE track_files SET object_deleted_at = coalesce(object_deleted_at, now()), "
            "storage_key = NULL WHERE track_id = :id AND kind = 'original'"
        ),
        {"id": track_id},
    )
    await session.execute(
        text("DELETE FROM track_files WHERE track_id = :id AND kind <> 'original'"),
        {"id": track_id},
    )
    await change_status(session, track_id, current, TrackStatus.REJECTED, reason=reason.value)


def _raise_rejection(reason: str | None) -> None:
    if reason == RejectReason.TOO_LARGE:
        raise ProblemError(
            422,
            f"The file is larger than {MAX_UPLOAD_BYTES // (1024 * 1024)} MB; it was deleted.",
            type_=UPLOAD_TOO_LARGE,
            title="Upload too large",
        )
    if reason == RejectReason.NOT_AUDIO:
        raise ProblemError(
            422,
            "The file is not an audio file; it was deleted.",
            type_=UPLOAD_NOT_AUDIO,
            title="Not an audio file",
        )


# --- publish ------------------------------------------------------------------------------


async def publish(session: AsyncSession, track_id: UUID, owner_id: UUID) -> Track:
    """`ready` → `published`; publishing a published track again changes nothing. Commits."""
    track = await _owned_track_for_update(session, track_id, owner_id)
    if track.status is not TrackStatus.PUBLISHED:
        try:
            await change_status(session, track.id, track.status, TrackStatus.PUBLISHED)
        except IllegalTransitionError as exc:
            await session.rollback()
            raise ProblemError(
                409,
                f"Only a ready track can be published; this one is {track.status}.",
                type_=ILLEGAL_TRANSITION,
                title="Not allowed in this state",
                extensions={"track_status": track.status.value},
            ) from exc
        await session.commit()
    return await _owned_track(session, track.id)


async def publish_if_asked(session: AsyncSession, track_id: UUID) -> bool:
    """`ready` → `published` for a track uploaded with `publish_when_ready` (D-070).

    For the worker, in the transaction that made the track ready. False, and the track
    stays `ready`, when the owner did not ask or may not publish now (`may_upload`, the
    rule of `POST /tracks/{id}/publish`); they can still publish it themselves later.
    """
    # Imported here: importing watify.accounts.service before watify.api is circular.
    from watify.accounts.service import may_upload

    owner_id: UUID | None = (
        await session.execute(
            text("SELECT owner_id FROM tracks WHERE id = :id AND publish_when_ready"),
            {"id": track_id},
        )
    ).scalar_one_or_none()
    if owner_id is None:
        return False
    if not await may_upload(session, owner_id):
        logger.info("track not published, its owner may not publish", track_id=str(track_id))
        return False
    await change_status(session, track_id, TrackStatus.READY, TrackStatus.PUBLISHED)
    return True


# --- problems -----------------------------------------------------------------------------


def track_not_found() -> ProblemError:
    return ProblemError(404, "No such track.")


def quota_exceeded(quota: UploadQuota) -> ProblemError:
    resets_at = quota.resets_at
    headers: dict[str, str] = {}
    if resets_at is not None:
        retry_after = max(1, int((resets_at - datetime.now(UTC)).total_seconds()) + 1)
        headers["Retry-After"] = str(retry_after)
    return ProblemError(
        429,
        f"You can start {quota.limit} uploads per 24 hours. Try again later.",
        type_=UPLOAD_QUOTA_EXCEEDED,
        title="Upload quota used up",
        headers=headers,
        extensions={
            "quota": quota.limit,
            "resets_at": resets_at.isoformat() if resets_at else None,
        },
    )
