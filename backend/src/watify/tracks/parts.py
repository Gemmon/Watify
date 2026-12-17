"""An upload sent in parts, so that it can go on after it was cut off (U8, D-076).

A draft made with `POST /tracks/multipart` has a row in `multipart_uploads`: how large the
file is and how it is cut. Parts 1 to `part_count` are `part_size` bytes each, the last one
what is left. The multipart upload in storage is started when links are first asked for
(`watify.tracks.editing.sign_parts`) and put together here, by whoever finishes the upload
(`watify.tracks.service.finish_if_arrived`).

What has arrived is always asked of storage, never recorded, so the database cannot be wrong
about it. Every caller holds the lock on the track's row.
"""

import asyncio
from dataclasses import dataclass
from datetime import datetime
from typing import Final
from uuid import UUID

import structlog
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.domain.tracks import MAX_UPLOAD_BYTES, PART_BYTES
from watify.storage import Storage, StoredPart, original_key

logger = structlog.stdlib.get_logger("watify.tracks")


@dataclass(frozen=True)
class PartedUpload:
    """How the file of one draft is cut."""

    track_id: UUID
    size_bytes: int
    part_size: int
    content_type: str
    upload_id: str | None  # None until links are first asked for
    completed_at: datetime | None  # when the parts were put together

    @property
    def key(self) -> str:
        return original_key(str(self.track_id))

    @property
    def numbers(self) -> range:
        """The part numbers, which start at 1."""
        return range(1, -(-self.size_bytes // self.part_size) + 1)

    def offset(self, number: int) -> int:
        return (number - 1) * self.part_size

    def length(self, number: int) -> int:
        return min(self.part_size, self.size_bytes - self.offset(number))


@dataclass(frozen=True)
class Found:
    """What storage has of an upload."""

    stored_size: int | None  # of the whole object, once the parts were put together
    parts: list[StoredPart] | None  # None: no multipart upload is open


_COLUMNS: Final = "track_id, size_bytes, part_size, content_type, upload_id, completed_at"


async def plan(session: AsyncSession, track_id: UUID, size_bytes: int, content_type: str) -> None:
    """Remember, for a new draft, that its file comes in parts."""
    await session.execute(
        text(
            "INSERT INTO multipart_uploads (track_id, size_bytes, part_size, content_type) "
            "VALUES (:track, :size, :part_size, :content_type)"
        ),
        {
            "track": track_id,
            "size": size_bytes,
            "part_size": PART_BYTES,
            "content_type": content_type,
        },
    )


async def find(session: AsyncSession, track_id: UUID) -> PartedUpload | None:
    """The plan of a draft sent in parts; None for one that is sent with one PUT."""
    row = (
        (
            await session.execute(
                # Only the constant column list is interpolated; the id is bound.
                # nosemgrep: avoid-sqlalchemy-text
                text(f"SELECT {_COLUMNS} FROM multipart_uploads WHERE track_id = :id"),
                {"id": track_id},
            )
        )
        .mappings()
        .first()
    )
    return PartedUpload(**row) if row is not None else None


async def forget(session: AsyncSession, track_id: UUID) -> None:
    """The upload has ended."""
    await session.execute(
        text("DELETE FROM multipart_uploads WHERE track_id = :id"), {"id": track_id}
    )


async def look(storage: Storage, upload: PartedUpload) -> Found:
    # The object first: it is there when an earlier caller put the parts together and
    # stopped before its commit.
    size = await asyncio.to_thread(storage.head, upload.key)
    if size is not None or upload.upload_id is None:
        return Found(size, None)
    return Found(None, await asyncio.to_thread(storage.list_parts, upload.key, upload.upload_id))


def arrived(upload: PartedUpload, found: Found) -> list[int]:
    """The numbers of the parts that need not be sent (again): there, and of the right size."""
    if found.stored_size is not None:
        return list(upload.numbers)
    right = {part.number for part in found.parts or [] if _fits(upload, part)}
    return [number for number in upload.numbers if number in right]


def _fits(upload: PartedUpload, part: StoredPart) -> bool:
    return part.number in upload.numbers and part.size == upload.length(part.number)


async def start(session: AsyncSession, storage: Storage, upload: PartedUpload) -> str:
    """Start a multipart upload in storage and remember its id (the caller commits).

    One started before without being remembered (a crash before the commit) is aborted first.
    """
    await asyncio.to_thread(storage.abort_multiparts, upload.key)
    upload_id = await asyncio.to_thread(storage.create_multipart, upload.key, upload.content_type)
    await session.execute(
        text("UPDATE multipart_uploads SET upload_id = :upload WHERE track_id = :id"),
        {"id": upload.track_id, "upload": upload_id},
    )
    return upload_id


async def arrived_size(session: AsyncSession, storage: Storage, upload: PartedUpload) -> int | None:
    """Put the parts together if each is there with the right size; the size of the file.

    None while anything is missing. Safe to repeat: after a crash between storage and the
    commit the next caller finds the object. Parts that hold more than the upload limit are
    not put together; their sum is returned, so that the caller rejects the upload.
    """
    found = await look(storage, upload)
    size = found.stored_size
    if size is None:
        if found.parts is None:
            return None
        total = sum(part.size for part in found.parts)
        if total > MAX_UPLOAD_BYTES:
            return total
        # Both ways: every expected part is there, and nothing that does not belong.
        if len(arrived(upload, found)) != len(upload.numbers) or total != upload.size_bytes:
            return None
        if await asyncio.to_thread(
            storage.complete_multipart, upload.key, upload.upload_id or "", found.parts
        ):
            size = total
        else:
            # A part was sent again since the listing, or a repeated request found the
            # upload completed by the first one.
            size = await asyncio.to_thread(storage.head, upload.key)
            logger.info("parts not put together", track_id=str(upload.track_id), size=size)
            if size is None:
                return None
    await session.execute(
        text(
            "UPDATE multipart_uploads SET completed_at = coalesce(completed_at, now()) "
            "WHERE track_id = :id"
        ),
        {"id": upload.track_id},
    )
    return size
