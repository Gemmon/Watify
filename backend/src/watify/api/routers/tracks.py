"""Reading, streaming, publishing and correcting tracks (#9, #10, #23).

Every read goes through `watify.visibility`: the owner sees their track in any state,
anyone else only once it is published and public.
"""

from datetime import UTC, datetime, timedelta
from typing import Annotated, Final
from uuid import UUID

from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, Field
from sqlalchemy.ext.asyncio import AsyncSession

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


class TrackEffective(BaseModel):
    """What is shown, searched and browsed: the correction where there is one, else the
    analysis (null until one of them exists)."""

    genre: str | None
    style: str | None
    bpm: float | None


class TrackMedia(BaseModel):
    """Presigned GET URLs, null where the file does not exist (yet)."""

    cover_512_url: str | None = None
    cover_256_url: str | None = None
    peaks_url: str | None = None
    expires_at: datetime | None = Field(default=None, description="When the URLs stop working")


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
    media: TrackMedia = Field(default_factory=TrackMedia)


class OverridesRequest(BaseModel):
    """Corrections of the analysis. A field you send replaces the stored correction and `null`
    clears it; a field you leave out stays as it is. `bpm_action` sets the BPM to double or
    half of the effective one, and cannot be sent with `bpm`."""

    genre: str | None = Field(
        default=None, max_length=100, description="One of the 15 top-level genres, any case"
    )
    style: str | None = Field(default=None, max_length=200)
    bpm: float | None = Field(default=None, ge=1, le=corrections.MAX_BPM)
    bpm_action: corrections.BpmAction | None = None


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


async def track_answer(
    session: AsyncSession,
    storage: Storage,
    settings: Settings,
    track: service.Track,
    viewer_id: UUID | None,
) -> Track:
    """The API view of a track: analysis and presigned media URLs where they exist."""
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
    )
    version = settings.active_analyzer_version
    analysis = await service.active_analysis(session, track.id, version)
    if analysis is not None:
        answer.analysis = TrackAnalysis.model_validate(analysis, from_attributes=True)
        answer.analysis_status = AnalysisStatus.DONE
    elif await service.analysis_failed(session, track.id, version):
        answer.analysis_status = AnalysisStatus.FAILED
    found = await corrections.get_overrides(session, track.id)
    if found is not None:
        answer.overrides = TrackOverrides(genre=found.genre, style=found.style, bpm=found.bpm)
    answer.effective = TrackEffective(
        genre=(found.genre if found else None)
        or (answer.analysis.top_genre if answer.analysis else None),
        style=(found.style if found else None)
        or (answer.analysis.top_style if answer.analysis else None),
        bpm=(found.bpm if found else None) or (answer.analysis.bpm if answer.analysis else None),
    )
    files = await service.media_files(session, track.id)
    if files:
        media = TrackMedia(expires_at=datetime.now(UTC) + timedelta(seconds=MEDIA_URL_SECONDS))
        for file in files:
            url = storage.presign_get(file.storage_key, expires=MEDIA_URL_SECONDS)
            if file.kind == "peaks":
                media.peaks_url = url
            elif file.variant == "512":
                media.cover_512_url = url
            elif file.variant == "256":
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
    items = [await track_answer(session, storage, settings, row, user.id) for row in page.items]
    return Page[Track](items=items, next_cursor=page.next_cursor)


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
    "genres. Returns the track.",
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
    values: dict[str, str | float | None] = {}
    sent = body.model_fields_set
    if "genre" in sent:
        values["genre"] = None if body.genre is None else corrections.canonical_genre(body.genre)
    if "style" in sent:
        values["style"] = None if body.style is None else corrections.clean_style(body.style)
    if "bpm" in sent:
        values["bpm"] = None if body.bpm is None else round(body.bpm, 1)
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
        corrections.Changes({"genre": None, "style": None, "bpm": None}),
        settings.active_analyzer_version,
    )
    request.app.state.genres_cache = None
