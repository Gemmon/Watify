"""The personal data export behind `GET /me/export` (#16, D-029, D-059).

One JSON document with what the user made or chose: profile, accepted terms, track metadata,
likes, playlists, follows, comments, blocks, onboarding genres and the reports they filed.
It is built in one request (a user's data is small at this scale); a heavier export would
become a job that leaves the file in storage behind a presigned URL.

Not included: the audio files (the uploader has them, and originals are deleted a week after
processing, D-016), listening events (180 days of rows that feed statistics, not content the
user wrote), and other people's data (a comment on the user's track, a follower's profile:
followers appear as ids only).
"""

import asyncio
from datetime import UTC, datetime
from typing import Any, Final
from uuid import UUID

from pydantic import BaseModel, Field
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.profile import get_profile
from watify.storage import Storage

FORMAT_VERSION: Final = 1
AVATAR_LINK_SECONDS: Final = 3600


class ExportProfile(BaseModel):
    id: UUID
    email: str
    email_verified: bool
    display_name: str
    bio: str | None
    avatar_url: str | None = Field(description="Presigned link, valid for an hour")
    created_at: datetime


class ExportTerms(BaseModel):
    terms_version: str
    accepted_at: datetime


class ExportTrackCorrections(BaseModel):
    genre: str | None
    style: str | None
    bpm: float | None


class ExportTrack(BaseModel):
    id: UUID
    title: str
    description: str | None
    tags: list[str]
    visibility: str
    status: str
    duration_ms: int | None
    published_at: datetime | None
    created_at: datetime
    corrections: ExportTrackCorrections | None = Field(
        description="Your corrections of the analysed genre, style and BPM"
    )


class ExportLike(BaseModel):
    track_id: UUID
    created_at: datetime


class ExportPlaylistEntry(BaseModel):
    position: int
    track_id: UUID
    added_at: datetime


class ExportPlaylist(BaseModel):
    id: UUID
    title: str
    visibility: str
    removed_by_moderator: bool
    created_at: datetime
    tracks: list[ExportPlaylistEntry]


class ExportFollow(BaseModel):
    user_id: UUID
    created_at: datetime


class ExportComment(BaseModel):
    id: UUID
    track_id: UUID
    parent_id: UUID | None
    body: str
    created_at: datetime
    edited_at: datetime | None
    deleted_at: datetime | None
    removed_by_moderator: bool


class ExportReport(BaseModel):
    id: UUID
    target_type: str
    target_id: UUID
    reason: str
    details: str | None
    status: str
    created_at: datetime


class DataExport(BaseModel):
    """Everything `GET /me/export` returns; `format_version` changes when its shape does."""

    format_version: int = FORMAT_VERSION
    exported_at: datetime
    profile: ExportProfile
    terms_acceptances: list[ExportTerms]
    tracks: list[ExportTrack]
    likes: list[ExportLike]
    playlists: list[ExportPlaylist]
    following: list[ExportFollow]
    followers: list[ExportFollow] = Field(description="Ids only")
    blocked_users: list[ExportFollow] = Field(description="The users you blocked, ids only")
    comments: list[ExportComment]
    onboarding_genres: list[str]
    reports_filed: list[ExportReport]


async def build_export(session: AsyncSession, storage: Storage, user_id: UUID) -> DataExport:
    params = {"id": user_id}

    async def rows(sql: str) -> list[dict[str, Any]]:
        # Only constants of this module are executed; the user id is bound.
        # nosemgrep: avoid-sqlalchemy-text
        result = await session.execute(text(sql), params)
        return [dict(row) for row in result.mappings()]

    profile = await get_profile(session, user_id)
    avatar_url = (
        await asyncio.to_thread(storage.presign_get, profile.avatar_key, AVATAR_LINK_SECONDS)
        if profile.avatar_key
        else None
    )

    tracks = await rows(
        "SELECT t.id, t.title, t.description, t.tags, t.visibility, t.status, t.duration_ms, "
        "t.published_at, t.created_at, o.genre AS o_genre, o.style AS o_style, o.bpm AS o_bpm, "
        "o.track_id IS NOT NULL AS has_corrections "
        "FROM tracks t LEFT JOIN track_overrides o ON o.track_id = t.id "
        "WHERE t.owner_id = :id ORDER BY t.created_at, t.id"
    )
    playlists = await rows(
        "SELECT id, title, visibility, removed_at IS NOT NULL AS removed_by_moderator, created_at "
        "FROM playlists WHERE owner_id = :id ORDER BY created_at, id"
    )
    entries = await rows(
        "SELECT pt.playlist_id, pt.position, pt.track_id, pt.added_at FROM playlist_tracks pt "
        "JOIN playlists p ON p.id = pt.playlist_id WHERE p.owner_id = :id "
        "ORDER BY pt.playlist_id, pt.position"
    )

    return DataExport(
        exported_at=datetime.now(UTC),
        profile=ExportProfile(
            id=profile.id,
            email=profile.email,
            email_verified=profile.email_verified,
            display_name=profile.display_name,
            bio=profile.bio,
            avatar_url=avatar_url,
            created_at=profile.created_at,
        ),
        terms_acceptances=[
            ExportTerms.model_validate(row)
            for row in await rows(
                "SELECT terms_version, accepted_at FROM terms_acceptances "
                "WHERE user_id = :id ORDER BY accepted_at, terms_version"
            )
        ],
        tracks=[
            ExportTrack.model_validate(
                {
                    **row,
                    "corrections": {
                        "genre": row["o_genre"],
                        "style": row["o_style"],
                        "bpm": row["o_bpm"],
                    }
                    if row["has_corrections"]
                    else None,
                }
            )
            for row in tracks
        ],
        likes=[
            ExportLike.model_validate(row)
            for row in await rows(
                "SELECT track_id, created_at FROM likes WHERE user_id = :id "
                "ORDER BY created_at, track_id"
            )
        ],
        playlists=[
            ExportPlaylist.model_validate(
                {
                    **row,
                    "tracks": [entry for entry in entries if entry["playlist_id"] == row["id"]],
                }
            )
            for row in playlists
        ],
        following=[
            ExportFollow.model_validate(row)
            for row in await rows(
                "SELECT followee_id AS user_id, created_at FROM follows "
                "WHERE follower_id = :id ORDER BY created_at, followee_id"
            )
        ],
        followers=[
            ExportFollow.model_validate(row)
            for row in await rows(
                "SELECT follower_id AS user_id, created_at FROM follows "
                "WHERE followee_id = :id ORDER BY created_at, follower_id"
            )
        ],
        blocked_users=[
            ExportFollow.model_validate(row)
            for row in await rows(
                "SELECT blocked_id AS user_id, created_at FROM blocks "
                "WHERE blocker_id = :id ORDER BY created_at, blocked_id"
            )
        ],
        comments=[
            ExportComment.model_validate(row)
            for row in await rows(
                "SELECT id, track_id, parent_id, body, created_at, edited_at, deleted_at, "
                "removed_at IS NOT NULL AS removed_by_moderator "
                "FROM comments WHERE author_id = :id ORDER BY created_at, id"
            )
        ],
        onboarding_genres=[
            str(row["genre"])
            for row in await rows(
                "SELECT genre FROM onboarding_genres WHERE user_id = :id ORDER BY genre"
            )
        ],
        reports_filed=[
            ExportReport.model_validate(row)
            for row in await rows(
                "SELECT id, target_type, target_id, reason, details, status, created_at "
                "FROM reports WHERE reporter_id = :id ORDER BY created_at, id"
            )
        ],
    )
