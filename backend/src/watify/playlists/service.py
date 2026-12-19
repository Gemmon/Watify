"""Playlists on the database (#19, D-052).

Each function runs in the caller's session; the caller commits. Every change to a playlist's
entries first locks the playlist row (`FOR UPDATE`), so two changes to one playlist never
interleave, and keeps `playlist_tracks.position` contiguous from 0 inside that transaction;
the primary key is deferred, so a shift can pass through duplicates.
"""

from collections.abc import Sequence
from dataclasses import dataclass
from datetime import datetime
from typing import Any, Final
from uuid import UUID

from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify.api.problems import ProblemError
from watify.domain.playlists import PlaylistVisibility
from watify.tracks import service as tracks
from watify.visibility import playlist_visible, track_visible, visibility_params

MAX_TRACKS: Final = 500
MAX_TITLE: Final = 100
# The sheets a playlist's cover is drawn with, one track each (D-097).
COVER_TRACKS: Final = 3

_COLUMNS: Final = (
    "p.id, p.owner_id, p.title, p.visibility, p.removed_at, p.created_at, p.updated_at, "
    "(SELECT count(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count"
)


@dataclass(frozen=True)
class Playlist:
    id: UUID
    owner_id: UUID
    title: str
    visibility: PlaylistVisibility
    removed: bool
    track_count: int
    created_at: datetime
    updated_at: datetime


@dataclass(frozen=True)
class Entry:
    position: int
    added_at: datetime
    track: tracks.Track


@dataclass(frozen=True)
class CoverTrack:
    """A track on a playlist's cover; the keys are None when it has no picture."""

    track_id: UUID
    key_512: str | None
    key_256: str | None
    version: str | None


def _playlist(row: Any) -> Playlist:
    return Playlist(
        id=row.id,
        owner_id=row.owner_id,
        title=row.title,
        visibility=PlaylistVisibility(row.visibility),
        removed=row.removed_at is not None,
        track_count=row.track_count,
        created_at=row.created_at,
        updated_at=row.updated_at,
    )


def playlist_not_found() -> ProblemError:
    return ProblemError(404, "No such playlist.")


def _removed() -> ProblemError:
    return ProblemError(403, "A moderator removed this playlist, so it cannot be changed.")


async def create(
    session: AsyncSession, owner_id: UUID, title: str, visibility: PlaylistVisibility
) -> Playlist:
    row = (
        await session.execute(
            text(
                "INSERT INTO playlists (owner_id, title, visibility) "
                "VALUES (:owner, :title, :visibility) RETURNING id"
            ),
            {"owner": owner_id, "title": title, "visibility": visibility.value},
        )
    ).one()
    return await visible(session, row.id, owner_id)


async def visible(session: AsyncSession, playlist_id: UUID, viewer_id: UUID | None) -> Playlist:
    """The playlist if the viewer may open it by its link (`watify.visibility`), else 404."""
    row = (
        await session.execute(
            # Only constants and a validated alias are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_COLUMNS} FROM playlists p "
                f"WHERE p.id = :id AND {playlist_visible('p', by_link=True)}"
            ),
            {"id": playlist_id, **visibility_params(viewer_id)},
        )
    ).first()
    if row is None:
        raise playlist_not_found()
    return _playlist(row)


async def _owned_for_update(session: AsyncSession, playlist_id: UUID, owner_id: UUID) -> None:
    """Lock the owner's playlist; 404 for anyone else's, 403 once a moderator removed it."""
    row = (
        await session.execute(
            text(
                "SELECT removed_at FROM playlists WHERE id = :id AND owner_id = :owner FOR UPDATE"
            ),
            {"id": playlist_id, "owner": owner_id},
        )
    ).first()
    if row is None:
        raise playlist_not_found()
    if row.removed_at is not None:
        raise _removed()


async def list_owned(
    session: AsyncSession,
    owner_id: UUID,
    viewer_id: UUID | None,
    *,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[Playlist]:
    """The owner's playlists as the viewer sees them, newest first; `limit` rows."""
    keyset = "AND (p.created_at, p.id) < (:after_at, :after_id)" if after else ""
    params: dict[str, Any] = {"owner": owner_id, "limit": limit, **visibility_params(viewer_id)}
    if after:
        params |= {"after_at": after[0], "after_id": after[1]}
    rows = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_COLUMNS} FROM playlists p "
                f"WHERE p.owner_id = :owner AND {playlist_visible('p')} {keyset} "
                "ORDER BY p.created_at DESC, p.id DESC LIMIT :limit"
            ),
            params,
        )
    ).all()
    return [_playlist(row) for row in rows]


async def update(
    session: AsyncSession,
    playlist_id: UUID,
    owner_id: UUID,
    *,
    title: str | None,
    visibility: PlaylistVisibility | None,
) -> Playlist:
    await _owned_for_update(session, playlist_id, owner_id)
    await session.execute(
        text(
            "UPDATE playlists SET title = coalesce(:title, title), "
            "visibility = coalesce(:visibility, visibility), updated_at = now() WHERE id = :id"
        ),
        {
            "id": playlist_id,
            "title": title,
            "visibility": visibility.value if visibility else None,
        },
    )
    return await visible(session, playlist_id, owner_id)


async def delete(session: AsyncSession, playlist_id: UUID, owner_id: UUID) -> None:
    """Delete the owner's playlist and its entries. A removed playlist stays as evidence."""
    await _owned_for_update(session, playlist_id, owner_id)
    await session.execute(text("DELETE FROM playlists WHERE id = :id"), {"id": playlist_id})


async def list_entries(
    session: AsyncSession,
    playlist_id: UUID,
    viewer_id: UUID | None,
    *,
    limit: int,
    after: int | None,
) -> list[Entry]:
    """Entries by position; tracks the viewer may not see are left out (positions keep gaps)."""
    keyset = "AND pt.position > :after" if after is not None else ""
    params: dict[str, Any] = {"id": playlist_id, "limit": limit, **visibility_params(viewer_id)}
    if after is not None:
        params["after"] = after
    rows = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {tracks.TRACK_COLUMNS}, pt.position, pt.added_at "
                "FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id "
                f"WHERE pt.playlist_id = :id AND {track_visible('t')} {keyset} "
                "ORDER BY pt.position LIMIT :limit"
            ),
            params,
        )
    ).all()
    return [
        Entry(position=row.position, added_at=row.added_at, track=tracks.track_from_row(row))
        for row in rows
    ]


async def cover_tracks(
    session: AsyncSession, playlist_ids: Sequence[UUID], viewer_id: UUID | None
) -> dict[UUID, list[CoverTrack]]:
    """The first tracks of each playlist that the viewer may see, for its cover, in one query.

    The caller has checked that the viewer may open the playlists. An empty one has no key.
    """
    if not playlist_ids:
        return {}
    rows = (
        await session.execute(
            # Only constants and a validated alias are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"""
                SELECT ids.id AS playlist_id, first.track_id, large.storage_key AS key_512,
                  small.storage_key AS key_256, large.sha256
                FROM unnest(:ids) AS ids(id)
                CROSS JOIN LATERAL (
                  SELECT pt.position, t.id AS track_id
                  FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                  WHERE pt.playlist_id = ids.id AND {track_visible("t")}
                  ORDER BY pt.position LIMIT {COVER_TRACKS}
                ) first
                LEFT JOIN track_files large ON large.track_id = first.track_id
                  AND large.kind = 'cover' AND large.variant = '512'
                  AND large.storage_key IS NOT NULL AND large.object_deleted_at IS NULL
                LEFT JOIN track_files small ON small.track_id = first.track_id
                  AND small.kind = 'cover' AND small.variant = '256'
                  AND small.storage_key IS NOT NULL AND small.object_deleted_at IS NULL
                ORDER BY ids.id, first.position
                """
            ).bindparams(bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True)))),
            {"ids": list(playlist_ids), **visibility_params(viewer_id)},
        )
    ).all()
    covers: dict[UUID, list[CoverTrack]] = {}
    for row in rows:
        covers.setdefault(row.playlist_id, []).append(
            CoverTrack(
                track_id=row.track_id,
                key_512=row.key_512,
                key_256=row.key_256,
                version=(row.sha256 or row.key_512)[:16] if row.key_512 else None,
            )
        )
    return covers


async def _count(session: AsyncSession, playlist_id: UUID) -> int:
    count: int = (
        await session.execute(
            text("SELECT count(*) FROM playlist_tracks WHERE playlist_id = :id"),
            {"id": playlist_id},
        )
    ).scalar_one()
    return count


async def add_track(
    session: AsyncSession, playlist_id: UUID, owner_id: UUID, track_id: UUID
) -> int:
    """Append a track the owner may see; returns its position. The same track may repeat."""
    await _owned_for_update(session, playlist_id, owner_id)
    await tracks.visible_track(session, track_id, owner_id)
    count = await _count(session, playlist_id)
    if count >= MAX_TRACKS:
        raise ProblemError(409, f"A playlist holds at most {MAX_TRACKS} tracks.")
    await session.execute(
        text(
            "INSERT INTO playlist_tracks (playlist_id, position, track_id) "
            "VALUES (:id, :position, :track)"
        ),
        {"id": playlist_id, "position": count, "track": track_id},
    )
    await _touch(session, playlist_id)
    return count


async def remove_position(
    session: AsyncSession, playlist_id: UUID, owner_id: UUID, position: int
) -> None:
    """Remove the entry at `position` and close the gap; 404 when there is none."""
    await _owned_for_update(session, playlist_id, owner_id)
    result = await session.execute(
        text("DELETE FROM playlist_tracks WHERE playlist_id = :id AND position = :position"),
        {"id": playlist_id, "position": position},
    )
    if getattr(result, "rowcount", 0) != 1:
        raise ProblemError(404, "No track at that position.")
    await session.execute(
        text(
            "UPDATE playlist_tracks SET position = position - 1 "
            "WHERE playlist_id = :id AND position > :position"
        ),
        {"id": playlist_id, "position": position},
    )
    await _touch(session, playlist_id)


async def reorder(
    session: AsyncSession, playlist_id: UUID, owner_id: UUID, from_: int, to: int
) -> None:
    """Move the entry at `from_` to `to`; the entries between shift by one."""
    await _owned_for_update(session, playlist_id, owner_id)
    count = await _count(session, playlist_id)
    if not (0 <= from_ < count and 0 <= to < count):
        raise ProblemError(422, f"`from` and `to` must be positions 0 to {count - 1}.")
    if from_ == to:
        return
    await session.execute(
        text(
            "UPDATE playlist_tracks SET position = CASE WHEN position = :from THEN :to "
            "ELSE position + :shift END "
            "WHERE playlist_id = :id AND position BETWEEN :low AND :high"
        ),
        {
            "id": playlist_id,
            "from": from_,
            "to": to,
            "shift": -1 if from_ < to else 1,
            "low": min(from_, to),
            "high": max(from_, to),
        },
    )
    await _touch(session, playlist_id)


async def _touch(session: AsyncSession, playlist_id: UUID) -> None:
    await session.execute(
        text("UPDATE playlists SET updated_at = now() WHERE id = :id"), {"id": playlist_id}
    )
