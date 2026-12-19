"""The personal data export behind `GET /me/export` (#16, D-029, D-059).

One JSON document with what the user made or chose: profile, accepted terms, track metadata,
likes, playlists, follows, comments, blocks, onboarding genres, the reports they filed and
their listening history (listen events of the last 180 days, then the daily roll-up).
It is built in one request (a user's data is small at this scale); a heavier export would
become a job that leaves the file in storage behind a presigned URL.

The export leaves out other people's data, such as a comment on the user's track or a
follower's profile. Followers appear as IDs only, and a track title appears only while
the track is still visible to the user. The export omits audio files because the uploader
has them and originals are temporary (D-090).
"""

import asyncio
from datetime import UTC, date, datetime
from typing import Any, Final, Literal
from uuid import UUID

from pydantic import BaseModel, Field
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.profile import get_profile
from watify.moderation.reports import REPORT_OUTCOME_SQL
from watify.storage import Storage
from watify.visibility import track_visible, visibility_params

FORMAT_VERSION: Final = 2
AVATAR_LINK_SECONDS: Final = 3600


class ExportProfile(BaseModel):
    id: UUID
    email: str
    email_verified: bool
    display_name: str
    bio: str | None
    avatar_url: str | None = Field(description="Presigned link, valid for an hour")
    created_at: datetime
    role: str | None = None
    status: str | None = None
    banned_until: datetime | None = None


class ExportTerms(BaseModel):
    terms_version: str
    accepted_at: datetime


class ExportTrackCorrections(BaseModel):
    genre: str | None
    style: str | None
    bpm: float | None
    no_style: bool = Field(default=False, description="You said the track has no style")


class ExportTrack(BaseModel):
    id: UUID
    title: str
    description: str | None
    tags: list[str]
    visibility: str
    publish_when_ready: bool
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
    outcome: Literal["action_taken", "no_action"] | None = None


class ExportAccountAction(BaseModel):
    action: Literal["ban", "suspend"]
    created_at: datetime
    reason_for_user: str | None


class ExportListenEvent(BaseModel):
    track_id: UUID
    track_title: str | None = Field(
        description="Null when the track was deleted or is no longer visible to you"
    )
    event: str = Field(description="`start` or `end`")
    occurred_at: datetime
    position_ms: int
    listened_ms: int | None
    reason: str | None = Field(
        description="Why an `end` was recorded, when it was not a normal one"
    )
    source: str


class ExportDailyListens(BaseModel):
    day: date
    track_id: UUID
    plays: int
    listened_ms: int
    completions: int
    skips: int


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
    account_actions: list[ExportAccountAction] = Field(default_factory=list[ExportAccountAction])
    reports_filed: list[ExportReport]
    listens: list[ExportListenEvent] = Field(description="Listen events, oldest first")
    listens_daily: list[ExportDailyListens] = Field(
        description="Events older than 180 days, rolled up per day and track"
    )


async def build_export(session: AsyncSession, storage: Storage, user_id: UUID) -> DataExport:
    params = {"id": user_id}

    async def rows(sql: str, extra: dict[str, Any] | None = None) -> list[dict[str, Any]]:
        # Only constants of this module are executed; the user id is bound.
        # nosemgrep: avoid-sqlalchemy-text
        result = await session.execute(text(sql), params | (extra or {}))
        return [dict(row) for row in result.mappings()]

    profile = await get_profile(session, user_id)
    avatar_url = (
        await asyncio.to_thread(storage.presign_get, profile.avatar_key, AVATAR_LINK_SECONDS)
        if profile.avatar_key
        else None
    )

    tracks = await rows(
        "SELECT t.id, t.title, t.description, t.tags, t.visibility, t.publish_when_ready, "
        "t.status, t.duration_ms, t.published_at, t.created_at, "
        "o.genre AS o_genre, o.style AS o_style, o.bpm AS o_bpm, o.style_cleared AS o_no_style, "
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
            role=profile.role,
            status=profile.status,
            banned_until=profile.banned_until,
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
                        "no_style": row["o_no_style"],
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
        account_actions=[
            ExportAccountAction.model_validate(row)
            for row in await rows(
                "SELECT action, created_at, reason_for_user FROM moderation_actions "
                "WHERE target_type = 'user' AND target_id = :id AND action IN ('ban', 'suspend') "
                "ORDER BY created_at, id"
            )
        ],
        reports_filed=[
            ExportReport.model_validate(row)
            for row in await rows(
                "SELECT r.id, r.target_type, r.target_id, r.reason, r.details, r.status, "
                f"r.created_at, {REPORT_OUTCOME_SQL} AS outcome "
                "FROM reports r WHERE r.reporter_id = :id ORDER BY r.created_at, r.id"
            )
        ],
        listens=[
            ExportListenEvent.model_validate(row)
            for row in await rows(
                "SELECT le.track_id, t.title AS track_title, le.event, le.occurred_at, "
                "le.position_ms, le.listened_ms, le.reason, le.source FROM listen_events le "
                "LEFT JOIN tracks t ON t.id = le.track_id AND "
                + track_visible("t")
                + " WHERE le.user_id = :id ORDER BY le.occurred_at, le.id",
                visibility_params(user_id),
            )
        ],
        listens_daily=[
            ExportDailyListens.model_validate(row)
            for row in await rows(
                "SELECT day, track_id, plays, listened_ms, completions, skips FROM listen_daily "
                "WHERE user_id = :id ORDER BY day, track_id"
            )
        ],
    )
