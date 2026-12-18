"""An owner changes or removes the cover of a track whose upload has ended (#122, D-088).

The audio, peaks and analysis stay as they are. The new image goes where an upload's cover
goes (`cover-original`, presigned PUT); `finish_cover` checks it and queues
`tracks.process_cover`, which resizes it to the WebP sizes in the worker (D-018), as for an
upload, replaces the old ones and clears `cover_pending_since`. A draft gets its cover
through `POST /tracks/{id}/renew-upload` instead.
"""

import asyncio
import tempfile
from pathlib import Path
from typing import Final
from uuid import UUID

import structlog
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from watify import queue
from watify.api.problems import ProblemError
from watify.domain.tracks import MAX_COVER_BYTES, SNIFF_BYTES, TrackStatus, looks_like_image
from watify.storage import Storage, cover_key, cover_upload_key
from watify.tracks import editing, service

logger = structlog.stdlib.get_logger("watify.tracks")

PROCESS_COVER: Final = "tracks.process_cover"
# States whose track has its processed files; earlier ones are still being uploaded.
COVER_EDITABLE: Final = frozenset(
    {TrackStatus.READY, TrackStatus.PUBLISHED, TrackStatus.HELD_FOR_REVIEW}
)

_UPSERT_COVER = text(
    "INSERT INTO track_files (track_id, kind, variant, storage_key, size_bytes, sha256) "
    "VALUES (:id, 'cover', :variant, :key, :size, :sha256) "
    "ON CONFLICT ON CONSTRAINT track_files_track_id_kind_variant_key DO UPDATE SET "
    "storage_key = excluded.storage_key, size_bytes = excluded.size_bytes, "
    "sha256 = excluded.sha256, object_deleted_at = NULL"
)


async def cover_track(session: AsyncSession, track_id: UUID, owner_id: UUID) -> service.Track:
    """The owner's track locked for a cover change; 409 before its upload has ended."""
    track = await service.owned_track_for_update(session, track_id, owner_id)
    if track.status not in COVER_EDITABLE:
        await session.rollback()
        raise editing.wrong_state(track, "The cover can be changed once the track is processed.")
    return track


async def finish_cover(
    session: AsyncSession, storage: Storage, track_id: UUID, owner_id: UUID
) -> service.Track:
    """Check the uploaded image and queue its resizing. Commits."""
    track = await cover_track(session, track_id, owner_id)
    key = cover_upload_key(str(track.id))
    size = await asyncio.to_thread(storage.head, key)
    if size is None:
        await session.rollback()
        raise ProblemError(409, "The cover has not arrived yet: PUT it to the URL first.")
    start = await asyncio.to_thread(storage.read_start, key, SNIFF_BYTES)
    if size > MAX_COVER_BYTES or not looks_like_image(start or b""):
        await asyncio.to_thread(storage.delete, key)
        await session.rollback()
        raise ProblemError(
            422,
            f"The cover must be a JPEG, PNG or WebP image of at most "
            f"{MAX_COVER_BYTES // (1024 * 1024)} MB.",
        )
    await session.execute(
        text("UPDATE tracks SET cover_pending_since = now(), updated_at = now() WHERE id = :id"),
        {"id": track.id},
    )
    await queue.enqueue_and_wake(session, PROCESS_COVER, {"track_id": str(track.id)})
    changed = await service.owned_track(session, track.id)
    await session.commit()
    return changed


async def remove_cover(
    session: AsyncSession, storage: Storage, track_id: UUID, owner_id: UUID
) -> None:
    """Delete the cover in every size; the track shows the generated one. Commits."""
    track = await cover_track(session, track_id, owner_id)
    await session.execute(
        text("DELETE FROM track_files WHERE track_id = :id AND kind = 'cover'"), {"id": track.id}
    )
    await session.execute(
        text("UPDATE tracks SET cover_pending_since = NULL, updated_at = now() WHERE id = :id"),
        {"id": track.id},
    )
    await session.commit()
    # `transcode` imports `processing`, which imports the API routers that import this module.
    from watify.tracks.transcode import COVER_SIZES

    key = str(track.id)
    for stored in [cover_upload_key(key), *(cover_key(key, size) for size in COVER_SIZES)]:
        await asyncio.to_thread(storage.delete, stored)


async def process_cover(
    sessions: async_sessionmaker[AsyncSession], storage: Storage, track_id: UUID
) -> bool:
    """Resize the uploaded cover and replace the old sizes; False when there was nothing to do.

    An unreadable image is dropped and the old cover stays. Either way the track is no
    longer waiting for a cover.
    """
    # `transcode` imports `processing`, which imports the API routers that import this module.
    from watify.tracks.transcode import (
        COVER_CONTENT_TYPE,
        resize_cover,
        sha256_of,
    )

    key = str(track_id)
    replaced = False
    with tempfile.TemporaryDirectory(prefix="watify-cover-") as work_dir:
        work = Path(work_dir)
        uploaded = work / "cover-original"
        if await asyncio.to_thread(storage.download_file, cover_upload_key(key), uploaded):
            written = await asyncio.to_thread(resize_cover, uploaded, work)
            async with sessions() as session:
                exists = (
                    await session.execute(
                        text("SELECT 1 FROM tracks WHERE id = :id FOR UPDATE"), {"id": track_id}
                    )
                ).first()
                if exists is None:
                    return False
                for size, path in written.items():
                    stored = cover_key(key, size)
                    await asyncio.to_thread(storage.upload_file, path, stored, COVER_CONTENT_TYPE)
                    await session.execute(
                        _UPSERT_COVER,
                        {
                            "id": track_id,
                            "variant": str(size),
                            "key": stored,
                            "size": path.stat().st_size,
                            "sha256": sha256_of(path),
                        },
                    )
                await _done(session, track_id)
                await session.commit()
            await asyncio.to_thread(storage.delete, cover_upload_key(key))
            replaced = bool(written)
            if not written:
                logger.info("new cover not readable; the old one stays", track_id=key)
        else:
            async with sessions() as session:
                await _done(session, track_id)
                await session.commit()
    return replaced


async def _done(session: AsyncSession, track_id: UUID) -> None:
    await session.execute(
        text("UPDATE tracks SET cover_pending_since = NULL, updated_at = now() WHERE id = :id"),
        {"id": track_id},
    )
