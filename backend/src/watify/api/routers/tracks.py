"""Reading, streaming, publishing and correcting tracks (#9, #10, #23).

Every read goes through `watify.visibility`: the owner sees their track in any state,
anyone else only once it is published and public.
"""

from collections.abc import Iterable
from datetime import UTC, datetime, timedelta
from functools import cache
from typing import Annotated, Any, Final
from uuid import UUID

from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, Field
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.engine import Row
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.sql import TextClause

from watify.accounts.deps import CurrentUser, current_user, optional_user, require_uploader
from watify.api.pagination import Page, PageParams, build_page, decode_cursor, page_params
from watify.api.problems import PROBLEM_TYPE_BASE, ProblemError, problem_responses
from watify.db import get_session
from watify.domain.tracks import AnalysisStatus, TrackStatus, Visibility
from watify.settings import Settings
from watify.storage import Storage
from watify.tracks import overrides as corrections
from watify.tracks import service

router = APIRouter(tags=["tracks"])

# Presigned GET URLs for covers and peaks in track JSON (plan.md § 4).
MEDIA_URL_SECONDS: Final = 3600
# The presigned stream URL (D-018).
STREAM_URL_SECONDS: Final = 3600
STREAM_NOT_READY: Final = PROBLEM_TYPE_BASE + "stream-not-ready"


class TrackAnalysis(BaseModel):
    """Results of the active analyzer version (ACTIVE_ANALYZER_VERSION)."""

    bpm: float | None
    bpm_confidence: float | None
    octave_flag: bool = Field(description="Half or double time suspected")
    key: str | None
    scale: str | None
    loudness_lufs: float | None
    top_genre: str | None
    top_style: str | None


class TrackOverrides(BaseModel):
    """The uploader's corrections; a field that is null is not corrected."""

    genre: str | None
    style: str | None
    bpm: float | None
    no_style: bool = Field(
        default=False,
        description="The uploader says the track has no style: the effective style is null, "
        "whatever the analysis found (`style` is then null)",
    )


class TrackEffective(BaseModel):
    """What is shown, searched and browsed: the correction where there is one, else the
    analysis (null until one of them exists). The style is null when the uploader said the
    track has none (`overrides.no_style`)."""

    genre: str | None
    style: str | None
    bpm: float | None


class TrackMedia(BaseModel):
    """Presigned GET URLs, null where the file does not exist (yet)."""

    cover_512_url: str | None = None
    cover_256_url: str | None = None
    peaks_url: str | None = None
    cover_version: str | None = Field(
        default=None,
        description="Changes whenever the cover does; clients cache covers by it, not by the URL",
    )
    expires_at: datetime | None = Field(default=None, description="When the URLs stop working")


class TrackStats(BaseModel):
    likes: int = Field(ge=0)
    plays: int = Field(ge=0)
    updated_at: datetime | None = Field(description="When plays were last counted")


class Track(BaseModel):
    id: UUID
    owner_id: UUID
    title: str
    description: str | None
    tags: list[str]
    visibility: Visibility
    status: TrackStatus = Field(
        description="draft → uploaded → processing → ready → published; or rejected, "
        "failed, held_for_review, removed"
    )
    status_reason: str | None = Field(
        description="Why the track was rejected, failed or held; shown to the owner only"
    )
    publish_when_ready: bool | None = Field(
        description="Whether the track is published by itself once it is ready; shown to the "
        "owner only"
    )
    duration_ms: int | None
    published_at: datetime | None
    created_at: datetime
    updated_at: datetime
    analysis_status: AnalysisStatus = Field(
        description="Analysis runs after the track is ready, as its own job (D-051): "
        "`pending` until `analysis` is set (`done`) or the analysis ran out of retries "
        "(`failed`). It never changes `status`: a ready track can be published and played "
        "while its analysis is pending or failed."
    )
    analysis: TrackAnalysis | None = Field(
        default=None, description="Set once the track is analysed"
    )
    overrides: TrackOverrides | None = Field(
        default=None, description="The uploader's corrections of genre, style and BPM (D-055)"
    )
    effective: TrackEffective
    stats: TrackStats
    media: TrackMedia = Field(default_factory=TrackMedia)
    cover_processing: bool = Field(
        default=False,
        description="A new cover is being resized; `media` still has the previous one "
        "(owner only, #122)",
    )


class OverridesRequest(BaseModel):
    """Corrections of the analysis. A field you send replaces the stored correction and `null`
    clears it; a field you leave out stays as it is. `bpm_action` sets the BPM to double or
    half of the effective one, and cannot be sent with `bpm`. `no_style: true` says the track
    has no style (the analysed style is not shown either) and cannot be sent with a `style`;
    sending `style` (a string or `null`) or `no_style: false` takes it back."""

    genre: str | None = Field(
        default=None, max_length=100, description="One of the 15 top-level genres, any case"
    )
    style: str | None = Field(default=None, max_length=200)
    bpm: float | None = Field(default=None, ge=1, le=corrections.MAX_BPM)
    bpm_action: corrections.BpmAction | None = None
    no_style: bool | None = Field(
        default=None,
        description="`true`: the track has no style, whatever the analysis found. `false` or "
        "`null`: it has the corrected or analysed style again",
    )


class TrackStream(BaseModel):
    """Where to play a track from: use `url` as the media source and seek with Range."""

    url: str = Field(
        description="Presigned GET URL of the AAC `.m4a` stream; answers Range requests"
    )
    expires_at: datetime = Field(description="When the URL stops working; ask again after")


def get_storage(request: Request) -> Storage:
    storage: Storage = request.app.state.storage
    return storage


def _settings(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


Session = Annotated[AsyncSession, Depends(get_session)]
AppStorage = Annotated[Storage, Depends(get_storage)]
AppSettings = Annotated[Settings, Depends(_settings)]
# Terms accepted and not upload-banned: every step of an upload and publishing.
Poster = Annotated[CurrentUser, Depends(require_uploader)]


@cache
def _track_details_query() -> TextClause:
    # Worker startup imports this router while tracks.service is still initializing.
    # Only the fixed analysis query is interpolated. The page ids and version are bound.
    # nosemgrep: avoid-sqlalchemy-text
    return text(
        f"""
        SELECT ids.id, row_to_json(a) AS analysis, row_to_json(o) AS overrides,
          EXISTS (SELECT 1 FROM track_analysis_failures f
                  WHERE f.track_id = ids.id AND f.model_version = :version) AS analysis_failed,
          coalesce(s.like_count, 0) AS likes, coalesce(s.play_count, 0) AS plays,
          s.plays_counted_at, files.media
        FROM unnest(:ids) AS ids(id)
        LEFT JOIN track_stats s ON s.track_id = ids.id
        LEFT JOIN LATERAL ({service.ACTIVE_ANALYSIS_SQL.replace(":id", "ids.id")}) a ON true
        LEFT JOIN LATERAL (
          SELECT genre, style, bpm, style_cleared AS no_style
          FROM track_overrides WHERE track_id = ids.id
        ) o ON true
        LEFT JOIN LATERAL (
          SELECT json_agg(json_build_object(
            'kind', kind, 'variant', variant, 'key', storage_key, 'sha256', sha256))
            AS media
          FROM track_files
          WHERE track_id = ids.id AND kind IN ('cover', 'peaks') AND storage_key IS NOT NULL
            AND object_deleted_at IS NULL
        ) files ON true
        """
    ).bindparams(bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True))))


async def track_answers(
    session: AsyncSession,
    storage: Storage,
    settings: Settings,
    tracks: Iterable[service.Track],
    viewer_id: UUID | None,
) -> dict[UUID, Track]:
    """Hydrate a page of already-authorized tracks in one query."""
    by_id = {track.id: track for track in tracks}
    if not by_id:
        return {}
    result = await session.execute(
        _track_details_query(), {"ids": list(by_id), "version": settings.active_analyzer_version}
    )
    details = {row.id: row for row in result}
    return {
        track_id: _track_answer(storage, track, viewer_id, details[track_id])
        for track_id, track in by_id.items()
    }


async def track_answer(
    session: AsyncSession,
    storage: Storage,
    settings: Settings,
    track: service.Track,
    viewer_id: UUID | None,
) -> Track:
    return (await track_answers(session, storage, settings, [track], viewer_id))[track.id]


def _track_answer(
    storage: Storage, track: service.Track, viewer_id: UUID | None, row: Row[tuple[Any, ...]]
) -> Track:
    answer = Track(
        id=track.id,
        owner_id=track.owner_id,
        title=track.title,
        description=track.description,
        tags=track.tags,
        visibility=track.visibility,
        status=track.status,
        status_reason=track.status_reason if viewer_id == track.owner_id else None,
        publish_when_ready=track.publish_when_ready if viewer_id == track.owner_id else None,
        duration_ms=track.duration_ms,
        published_at=track.published_at,
        created_at=track.created_at,
        updated_at=track.updated_at,
        analysis_status=AnalysisStatus.PENDING,
        effective=TrackEffective(genre=None, style=None, bpm=None),
        stats=TrackStats(likes=row.likes, plays=row.plays, updated_at=row.plays_counted_at),
        cover_processing=track.cover_pending and viewer_id == track.owner_id,
    )
    if row.analysis is not None:
        answer.analysis = TrackAnalysis.model_validate(row.analysis)
        answer.analysis_status = AnalysisStatus.DONE
    elif row.analysis_failed:
        answer.analysis_status = AnalysisStatus.FAILED
    found = TrackOverrides.model_validate(row.overrides) if row.overrides else None
    answer.overrides = found
    answer.effective = TrackEffective(
        genre=(found.genre if found else None)
        or (answer.analysis.top_genre if answer.analysis else None),
        style=None
        if found and found.no_style
        else (found.style if found else None)
        or (answer.analysis.top_style if answer.analysis else None),
        bpm=(found.bpm if found else None) or (answer.analysis.bpm if answer.analysis else None),
    )
    if row.media:
        media = TrackMedia(expires_at=datetime.now(UTC) + timedelta(seconds=MEDIA_URL_SECONDS))
        for file in row.media:
            url = storage.presign_get(file["key"], expires=MEDIA_URL_SECONDS)
            if file["kind"] == "peaks":
                media.peaks_url = url
            elif file["variant"] == "512":
                media.cover_512_url = url
                media.cover_version = (file.get("sha256") or file["key"])[:16]
            elif file["variant"] == "256":
                media.cover_256_url = url
        answer.media = media
    return answer


class UploadQuota(BaseModel):
    limit: int
    used: int
    remaining: int
    resets_at: datetime | None = Field(
        description="When one slot next opens if full, otherwise when usage next drops. "
        "Null when usage is zero or uploads are disabled."
    )


@router.get(
    "/me/upload-quota",
    summary="Your remaining uploads in the rolling 24-hour window",
    operation_id="getUploadQuota",
    responses=problem_responses(401),
)
async def get_upload_quota(
    session: Session,
    settings: AppSettings,
    user: Annotated[CurrentUser, Depends(current_user)],
) -> UploadQuota:
    quota = await service.upload_quota(session, user.id, settings.upload_daily_quota)
    return UploadQuota.model_validate(quota, from_attributes=True)


@router.get(
    "/me/tracks",
    summary="List your uploads, newest first",
    description="Includes the caller's public and private tracks in every retained state, "
    "including unpublished and removed tracks. Optionally filter by status.",
    operation_id="listMyTracks",
    responses=problem_responses(400, 401, 422),
)
async def list_my_tracks(
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    user: Annotated[CurrentUser, Depends(current_user)],
    params: Annotated[PageParams, Depends(page_params)],
    status: Annotated[TrackStatus | None, Query(description="Filter by track status")] = None,
) -> Page[Track]:
    after: tuple[datetime, UUID] | None = None
    if params.cursor is not None:
        created_at, track_id = decode_cursor(params.cursor, [datetime, UUID])
        if created_at.tzinfo is None:
            raise ProblemError(400, "The cursor is not valid.")
        after = (created_at, track_id)
    rows = await service.list_owned_tracks(
        session, user.id, status=status, after=after, limit=params.limit + 1
    )
    page = build_page(rows, params.limit, key=lambda row: (row.created_at, row.id))
    answers = await track_answers(session, storage, settings, page.items, user.id)
    return Page[Track](items=[answers[row.id] for row in page.items], next_cursor=page.next_cursor)


@router.get(
    "/tracks/{track_id}",
    summary="A track with its status, analysis and media URLs",
    description="Anyone may read a published public track; the owner sees it in every "
    "state. Others get 404 for a track they may not see.",
    operation_id="getTrack",
    responses=problem_responses(401, 404),
)
async def get_track(
    track_id: UUID,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    viewer: Annotated[CurrentUser | None, Depends(optional_user)],
) -> Track:
    viewer_id = viewer.id if viewer is not None else None
    track = await service.visible_track(session, track_id, viewer_id)
    return await track_answer(session, storage, settings, track, viewer_id)


@router.get(
    "/tracks/{track_id}/stream",
    summary="A presigned URL to play the track",
    description="Returns JSON, not a redirect: a media element cannot send the bearer "
    "token, so the client fetches this with it and plays `url` directly from storage "
    "(D-018). Visibility as for `GET /tracks/{id}`: others get 404 for a track they may "
    "not see. The owner gets 409 `stream-not-ready` before processing has made a stream.",
    operation_id="getTrackStream",
    responses=problem_responses(401, 404, 409),
)
async def get_track_stream(
    track_id: UUID,
    session: Session,
    storage: AppStorage,
    viewer: Annotated[CurrentUser | None, Depends(optional_user)],
) -> TrackStream:
    viewer_id = viewer.id if viewer is not None else None
    await service.visible_track(session, track_id, viewer_id)
    key = await service.stream_key_of(session, track_id)
    if key is None:
        raise ProblemError(
            409,
            "The track has no stream yet; it is still being processed.",
            type_=STREAM_NOT_READY,
            title="Stream not ready",
        )
    expires_at = datetime.now(UTC) + timedelta(seconds=STREAM_URL_SECONDS)
    return TrackStream(
        url=storage.presign_get(key, expires=STREAM_URL_SECONDS), expires_at=expires_at
    )


@router.post(
    "/tracks/{track_id}/publish",
    summary="Publish a ready track",
    description="`ready` → `published`. Publishing a published track again changes "
    "nothing; any other state answers 409.",
    operation_id="publishTrack",
    responses=problem_responses(401, 403, 404, 409),
)
async def publish_track(
    track_id: UUID,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> Track:
    track = await service.publish(session, track_id, user.id)
    return await track_answer(session, storage, settings, track, user.id)


@router.put(
    "/tracks/{track_id}/overrides",
    summary="Correct a track's genre, style or BPM",
    description="Owner only (404 for anyone else). The correction is shown, searched and "
    "browsed instead of the analysis, which stays stored as it was. Send the fields to "
    "change (`null` clears one); `bpm_action` `double` or `half` starts from the effective "
    "BPM and answers 422 while there is none. `genre` must be one of the 15 top-level "
    "genres. `no_style: true` says the track has no style, so neither a corrected nor the "
    "analysed style is shown or matched (422 with a `style` string); sending `style` or "
    "`no_style: false` takes it back. Returns the track.",
    operation_id="putTrackOverrides",
    responses=problem_responses(401, 403, 404, 422),
)
async def put_track_overrides(
    track_id: UUID,
    body: OverridesRequest,
    request: Request,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> Track:
    values: dict[str, str | float | bool | None] = {}
    sent = body.model_fields_set
    if "genre" in sent:
        values["genre"] = None if body.genre is None else corrections.canonical_genre(body.genre)
    if "style" in sent:
        values["style"] = None if body.style is None else corrections.clean_style(body.style)
    if "bpm" in sent:
        values["bpm"] = None if body.bpm is None else round(body.bpm, 1)
    if body.no_style and body.style is not None:
        raise ProblemError(422, "Send either style or no_style, not both.")
    if body.no_style:
        values["style"] = None
        values["no_style"] = True
    elif "style" in sent or "no_style" in sent:
        values["no_style"] = False
    if body.bpm_action is not None and values.get("bpm") is not None:
        raise ProblemError(422, "Send either bpm or bpm_action, not both.")
    if body.bpm_action is not None:
        values.pop("bpm", None)
    await corrections.apply_changes(
        session,
        track_id,
        user.id,
        corrections.Changes(values, body.bpm_action),
        settings.active_analyzer_version,
    )
    request.app.state.genres_cache = None
    track = await service.visible_track(session, track_id, user.id)
    return await track_answer(session, storage, settings, track, user.id)


@router.delete(
    "/tracks/{track_id}/overrides",
    summary="Remove every correction of a track",
    description="Owner only (404 for anyone else). The analysis is shown again. Idempotent.",
    operation_id="deleteTrackOverrides",
    responses=problem_responses(401, 403, 404),
    status_code=204,
)
async def delete_track_overrides(
    track_id: UUID,
    request: Request,
    user: Poster,
    session: Session,
    settings: AppSettings,
) -> None:
    await corrections.apply_changes(
        session,
        track_id,
        user.id,
        corrections.Changes({"genre": None, "style": None, "bpm": None, "no_style": False}),
        settings.active_analyzer_version,
    )
    request.app.state.genres_cache = None
