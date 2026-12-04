"""Processing an uploaded track: the hook #10 fills in, and the state changes around it.

`POST /tracks/{id}/complete` enqueues the job `tracks.process_track` (`watify.tracks.jobs`),
which calls `process_track` here:

1. `uploaded` (or `failed`, on an admin retry) → `processing`, committed; a job that runs
   again on a track already `processing` (a retry, a dead worker) just goes on, and one
   on a track past processing returns at once, so the job is idempotent.
2. `TrackProcessor.process(track)` does the work, with no database transaction open.
   #10 implements it (ffprobe, loudnorm, AAC, peaks, cover) and returns it from
   `make_processor`; #11 adds analysis and #12 the duplicate check behind the same call.
3. The outcome is written in one transaction: `Ready` → `ready` (or `held_for_review`
   when it carries a hold), with its file rows; `Rejected` → every object deleted and
   `rejected`. An exception is retried by the queue; on the last attempt the track
   becomes `failed`.

`make_processor` returns the ffmpeg transcoder (#10). With no processor (None) the job
leaves the track `uploaded`; the periodic `tracks.requeue_uploaded` job enqueues such
tracks again.
"""

from collections.abc import Sequence
from dataclasses import dataclass, field
from datetime import timedelta
from typing import Final, Literal, Protocol
from uuid import UUID

import structlog
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker
from sqlalchemy.types import Integer

from watify.domain.tracks import PROCESSED, RejectReason, TrackStatus
from watify.settings import Settings
from watify.storage import Storage, cover_upload_key, original_key
from watify.tracks.service import change_status, reject_and_delete

logger = structlog.stdlib.get_logger("watify.tracks")

# Originals are deleted this long after processing succeeds (D-016), by the periodic
# `tracks.delete_expired_originals` job.
KEEP_ORIGINAL_FOR: Final = timedelta(days=7)
FAILED_REASON: Final = "processing_error"


@dataclass(frozen=True)
class TrackToProcess:
    track_id: UUID
    owner_id: UUID
    original_key: str
    # `cover_upload_key`, whether or not a cover was uploaded: HEAD it to find out.
    cover_upload_key: str


@dataclass(frozen=True)
class StoredFile:
    """An object the processor wrote, recorded as a `track_files` row."""

    kind: Literal["stream", "peaks", "cover"]
    storage_key: str
    variant: str | None = None  # cover size, "512" or "256"
    size_bytes: int | None = None
    sha256: str | None = None


@dataclass(frozen=True)
class Ready:
    """Processing succeeded. With `hold_reason` the track waits for a moderator (#12)."""

    duration_ms: int
    files: Sequence[StoredFile] = field(default_factory=tuple[StoredFile, ...])
    original_sha256: str | None = None
    original_fingerprint: Sequence[int] | None = None
    hold_reason: str | None = None
    matched_track_id: UUID | None = None


@dataclass(frozen=True)
class Rejected:
    """Not audio, too long or otherwise unusable: every object is deleted."""

    reason: RejectReason


type Outcome = Ready | Rejected


class TrackProcessor(Protocol):
    async def process(self, track: TrackToProcess) -> Outcome:
        """Turn the original into the stored files; raise to have the job retried."""
        ...


def make_processor(settings: Settings, storage: Storage) -> TrackProcessor | None:
    """The processor the worker uses: the ffmpeg transcoder (#10, `watify.tracks.transcode`)."""
    del settings
    # Imported here: the transcoder module imports this one for its result types.
    from watify.tracks.transcode import Transcoder

    return Transcoder(storage)


async def process_track(
    sessions: async_sessionmaker[AsyncSession],
    storage: Storage,
    processor: TrackProcessor | None,
    track_id: UUID,
    *,
    last_attempt: bool,
) -> TrackStatus | None:
    """Run the processing of one track; returns its status afterwards (None if deleted)."""
    async with sessions() as session:
        row = (
            await session.execute(
                text("SELECT owner_id, status FROM tracks WHERE id = :id FOR UPDATE"),
                {"id": track_id},
            )
        ).first()
        if row is None:
            return None
        status = TrackStatus(row.status)
        if status in PROCESSED or status is TrackStatus.DRAFT:
            return status
        if processor is None:
            logger.warning("no track processor yet (#10); the track waits", track_id=str(track_id))
            return status
        if status is not TrackStatus.PROCESSING:
            await change_status(session, track_id, status, TrackStatus.PROCESSING)
        await session.commit()
        owner_id: UUID = row.owner_id

    key = str(track_id)
    job = TrackToProcess(track_id, owner_id, original_key(key), cover_upload_key(key))
    try:
        outcome = await processor.process(job)
    except Exception:
        if last_attempt:
            async with sessions() as session:
                await change_status(
                    session,
                    track_id,
                    TrackStatus.PROCESSING,
                    TrackStatus.FAILED,
                    reason=FAILED_REASON,
                )
                await session.commit()
        raise

    async with sessions() as session:
        await session.execute(
            text("SELECT 1 FROM tracks WHERE id = :id FOR UPDATE"), {"id": track_id}
        )
        if isinstance(outcome, Rejected):
            await reject_and_delete(
                session, storage, track_id, TrackStatus.PROCESSING, outcome.reason
            )
            target = TrackStatus.REJECTED
        else:
            target = await _record_ready(session, track_id, outcome)
        await session.commit()
    return target


_ORIGINAL_DONE = text(
    "UPDATE track_files SET sha256 = coalesce(:sha256, sha256), "
    "fingerprint = coalesce(:fingerprint, fingerprint), "
    "delete_after = now() + :keep WHERE track_id = :id AND kind = 'original'"
).bindparams(bindparam("fingerprint", type_=ARRAY(Integer)))

_UPSERT_FILE = text(
    "INSERT INTO track_files (track_id, kind, variant, storage_key, size_bytes, sha256) "
    "VALUES (:id, :kind, :variant, :key, :size, :sha256) "
    "ON CONFLICT ON CONSTRAINT track_files_track_id_kind_variant_key DO UPDATE SET "
    "storage_key = excluded.storage_key, size_bytes = excluded.size_bytes, "
    "sha256 = excluded.sha256, object_deleted_at = NULL"
)


async def _record_ready(session: AsyncSession, track_id: UUID, ready: Ready) -> TrackStatus:
    fingerprint = list(ready.original_fingerprint) if ready.original_fingerprint else None
    await session.execute(
        _ORIGINAL_DONE,
        {
            "id": track_id,
            "sha256": ready.original_sha256,
            "fingerprint": fingerprint,
            "keep": KEEP_ORIGINAL_FOR,
        },
    )
    for stored in ready.files:
        await session.execute(
            _UPSERT_FILE,
            {
                "id": track_id,
                "kind": stored.kind,
                "variant": stored.variant,
                "key": stored.storage_key,
                "size": stored.size_bytes,
                "sha256": stored.sha256,
            },
        )
    await session.execute(
        text(
            "UPDATE tracks SET duration_ms = :duration, matched_track_id = :matched WHERE id = :id"
        ),
        {"id": track_id, "duration": ready.duration_ms, "matched": ready.matched_track_id},
    )
    target = TrackStatus.HELD_FOR_REVIEW if ready.hold_reason else TrackStatus.READY
    await change_status(session, track_id, TrackStatus.PROCESSING, target, reason=ready.hold_reason)
    return target
