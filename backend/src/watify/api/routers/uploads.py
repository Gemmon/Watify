"""Uploading a track (#9, D-017): a draft with presigned PUT URLs, then completion.

1. `POST /tracks` creates a draft and returns a presigned PUT for the original (and for
   a cover if asked), valid UPLOAD_URL_EXPIRES_SECONDS (15 minutes), content type pinned.
2. The client PUTs the bytes straight to object storage, sending exactly the given
   headers.
3. `POST /tracks/{id}/complete` checks the object (size by HEAD, audio signature), moves
   the track to `uploaded` and enqueues `tracks.process_track`. If the client is gone, the
   worker does the same within minutes of the last byte (D-074, `watify.tracks.arrival`).

A draft can be made while its form is still open (`details_pending`): nothing is finished
until `PATCH /tracks/{id}` sends the details. `POST /tracks/{id}/renew-upload` gives new links
for the same draft, and `DELETE /tracks/{id}` discards it (D-075, `watify.tracks.editing`).

A draft made with `POST /tracks/multipart` is sent in parts instead, so that it can go on after
it was cut off (D-076, `watify.tracks.parts`): `POST /tracks/{id}/upload-parts` says which parts
have arrived and gives a presigned PUT for each of the others, as often as the client needs it.

Creating, completing, editing and renewing need the current terms accepted and an account
that is not upload-banned (D-029, D-043: 403 `terms-not-accepted`, 403 `upload-banned`).
Each user may create UPLOAD_DAILY_QUOTA tracks per rolling 24 hours.
"""

import re
from datetime import UTC, datetime, timedelta
from typing import Annotated, Final, Literal, Self
from uuid import UUID

from fastapi import APIRouter, Depends, Path, Request
from pydantic import AfterValidator, BaseModel, Field, StringConstraints, model_validator
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.deps import CurrentUser, current_user, get_rate_limiter
from watify.accounts.ratelimit import UPLOAD_PARTS_PER_USER, RateLimiter
from watify.api.problems import problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Poster, Session, Track, track_answer
from watify.domain.tracks import (
    DRAFT_TTL,
    MAX_UPLOAD_BYTES,
    Visibility,
    is_audio_content_type,
)
from watify.settings import Settings
from watify.storage import Storage, cover_upload_key, original_key
from watify.tracks import covers, deletion, editing, parts, service

router = APIRouter(tags=["uploads"])

MAX_TAGS: Final = 10
_MEDIA_TYPE = re.compile(r"[a-z0-9][a-z0-9!#$&^_.+-]{0,63}/[a-z0-9][a-z0-9!#$&^_.+-]{0,63}")


def _audio_content_type(value: str) -> str:
    value = value.strip().lower()
    if not _MEDIA_TYPE.fullmatch(value) or not is_audio_content_type(value):
        raise ValueError("must be an audio media type, for example audio/mpeg")
    return value


def _unique_tags(tags: list[str]) -> list[str]:
    return list(dict.fromkeys(tags))


Title = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=200)]
Tag = Annotated[
    str, StringConstraints(strip_whitespace=True, to_lower=True, min_length=1, max_length=40)
]
Description = Annotated[str, StringConstraints(strip_whitespace=True, max_length=5000)]
Tags = Annotated[list[Tag], Field(max_length=MAX_TAGS), AfterValidator(_unique_tags)]
AudioContentType = Annotated[
    str,
    Field(
        max_length=129,
        description="The original's media type: audio/*, or "
        "application/ogg, video/mp4, video/webm; the PUT must send exactly this",
    ),
    AfterValidator(_audio_content_type),
]


CoverContentType = Literal["image/jpeg", "image/png", "image/webp"]


class NewTrack(BaseModel):
    title: Title
    description: Description | None = None
    tags: Tags = Field(default_factory=list[str])
    visibility: Visibility = Visibility.PUBLIC
    publish_when_ready: bool = Field(
        default=False,
        description="Publish the track as soon as it is processed, without a call to "
        "`POST /tracks/{id}/publish`. It stays `ready` if the account may no longer upload "
        "by then, or if a moderator had to clear it first.",
    )
    content_type: AudioContentType
    cover_content_type: CoverContentType | None = Field(
        default=None, description="Ask for a cover upload URL too (at most 10 MB)"
    )
    details_pending: bool = Field(
        default=False,
        description="The user is still filling in the form: the file can be sent, but the "
        "upload is not finished, by the server or by `complete`, until `PATCH /tracks/{id}` "
        "sets this to false. A draft left like this is deleted after 24 hours.",
    )


class NewMultipartTrack(NewTrack):
    size_bytes: int = Field(ge=1, le=MAX_UPLOAD_BYTES, description="The exact size of the file")


class TrackChanges(BaseModel):
    """Fields you send change; fields you leave out stay. `null` clears `description`; the
    other fields cannot be null."""

    title: Title | None = None
    description: Description | None = None
    tags: Tags | None = None
    visibility: Visibility | None = None
    publish_when_ready: bool | None = Field(
        default=None,
        description="As in `POST /tracks`. Turning it on for a `ready` track publishes it "
        "now; turning it off for a published one answers 409.",
    )
    details_pending: bool | None = Field(
        default=None,
        description="Send `false` when the user has pressed Upload: the server may finish the "
        "upload from now on. `true` is refused.",
    )

    @model_validator(mode="after")
    def _refuse_null_and_pending(self) -> Self:
        for name in self.model_fields_set - {"description"}:
            if getattr(self, name) is None:
                raise ValueError(f"{name} cannot be null; leave it out to keep it")
        if self.details_pending:
            raise ValueError("details_pending can only be set to false")
        return self

    def columns(self) -> dict[str, object]:
        """The sent fields as values for the columns of the same name."""
        changes = self.model_dump(mode="json", exclude_unset=True)
        if "description" in changes:
            changes["description"] = changes["description"] or None
        return changes


class UploadRenewal(BaseModel):
    """What the PUTs will send. The types may differ from those of `POST /tracks`; the
    `content_type` of an upload in parts stays what it was."""

    content_type: AudioContentType
    cover_content_type: CoverContentType | None = Field(
        default=None,
        description="Ask for a cover upload URL too, also when the draft was made without "
        "one. A cover that was already sent stays when this is left out.",
    )


class UploadTarget(BaseModel):
    """Where to PUT the bytes: send exactly `headers`, before `expires_at`."""

    url: str
    method: Literal["PUT"] = "PUT"
    headers: dict[str, str]
    expires_at: datetime


class MultipartDraft(BaseModel):
    """A draft sent in parts: `POST /tracks/{id}/upload-parts` gives the URLs of the file."""

    track: Track
    cover_upload: UploadTarget | None = Field(
        default=None, description="For the cover image, when `cover_content_type` was given"
    )


class TrackDraft(MultipartDraft):
    """A draft whose file is sent with one PUT."""

    upload: UploadTarget = Field(description="For the original audio file (at most 200 MB)")


class RenewedUpload(MultipartDraft):
    """New URLs for a draft of either kind."""

    upload: UploadTarget | None = Field(
        description="For the original audio file; null for an upload in parts, whose URLs "
        "`POST /tracks/{id}/upload-parts` gives"
    )


class PartTarget(BaseModel):
    """PUT the bytes from `offset` to `offset + size_bytes` of the file to `url`, no others.
    No header is needed, and nothing of the answer either."""

    part_number: int
    offset: int
    size_bytes: int
    url: str


class UploadParts(BaseModel):
    """How far an upload in parts is. When `missing` is empty, call `complete`."""

    size_bytes: int
    part_size: int = Field(description="Size of every part but the last")
    part_count: int
    arrived: list[int] = Field(description="Numbers of the parts that are there, from 1")
    missing: list[PartTarget] = Field(
        description="Every other part, with a URL. A part that is being sent right now is "
        "here too; a client that sends it goes on and ignores its new URL."
    )
    expires_at: datetime = Field(description="When the URLs stop working; call again for new ones")
    draft_expires_at: datetime = Field(
        description="From then on the upload cannot be continued (410 `upload-draft-expired`), "
        "and the draft is deleted"
    )


@router.post(
    "/tracks",
    status_code=201,
    summary="Start an upload: create a draft track and get presigned PUT URLs",
    operation_id="createTrack",
    responses=problem_responses(401, 403, 422, 429),
)
async def create_track(
    body: NewTrack,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> TrackDraft:
    track = await _create_draft(session, settings, user.id, body)
    return TrackDraft(
        track=await track_answer(session, storage, settings, track, user.id),
        upload=_target(storage, settings, track, original_key(str(track.id)), body.content_type),
        cover_upload=_cover_target(storage, settings, track, body.cover_content_type),
    )


@router.post(
    "/tracks/multipart",
    status_code=201,
    summary="Start an upload in parts, which can go on after it was cut off",
    description="Like `POST /tracks`, for a file sent in parts: there is no URL for the whole "
    "file, and `POST /tracks/{id}/upload-parts` gives one for each part.",
    operation_id="createMultipartTrack",
    responses=problem_responses(401, 403, 422, 429),
)
async def create_multipart_track(
    body: NewMultipartTrack,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> MultipartDraft:
    track = await _create_draft(session, settings, user.id, body, size_bytes=body.size_bytes)
    return MultipartDraft(
        track=await track_answer(session, storage, settings, track, user.id),
        cover_upload=_cover_target(storage, settings, track, body.cover_content_type),
    )


async def _create_draft(
    session: AsyncSession,
    settings: Settings,
    owner_id: UUID,
    body: NewTrack,
    *,
    size_bytes: int | None = None,
) -> service.Track:
    track = await service.create_draft(
        session,
        owner_id,
        service.NewTrack(
            title=body.title,
            description=body.description or None,
            tags=body.tags,
            visibility=body.visibility,
            publish_when_ready=body.publish_when_ready,
            cover_expected=body.cover_content_type is not None,
            details_pending=body.details_pending,
            parts_size_bytes=size_bytes,
            content_type=body.content_type,
        ),
        daily_quota=settings.upload_daily_quota,
        upload_url_expires_seconds=settings.upload_url_expires_seconds,
        active_model_version=settings.active_analyzer_version,
    )
    await session.commit()
    return track


def _target(
    storage: Storage, settings: Settings, track: service.Track, key: str, media_type: str
) -> UploadTarget:
    """A freshly signed link is a credential: keep it out of logs."""
    return UploadTarget(
        url=storage.presign_put(key, media_type, expires=settings.upload_url_expires_seconds),
        headers={"Content-Type": media_type},
        expires_at=track.upload_expires_at,
    )


def _cover_target(
    storage: Storage, settings: Settings, track: service.Track, media_type: str | None
) -> UploadTarget | None:
    if media_type is None:
        return None
    return _target(storage, settings, track, cover_upload_key(str(track.id)), media_type)


class CoverRequest(BaseModel):
    content_type: CoverContentType = Field(description="The image's type (at most 10 MB)")


@router.post(
    "/tracks/{track_id}/cover",
    summary="Get an upload URL for a new cover",
    description="Owner only (404 for anyone else). For a `ready`, `published` or "
    "`held_for_review` track (409 otherwise; a draft uses `renew-upload`). PUT the image "
    "to the URL, then call `POST /tracks/{id}/cover/complete`. The audio never changes.",
    operation_id="createTrackCoverUpload",
    responses=problem_responses(401, 403, 404, 409, 422),
)
async def create_cover_upload(
    track_id: UUID,
    body: CoverRequest,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> UploadTarget:
    track = await covers.cover_track(session, track_id, user.id)
    await session.rollback()
    expires = settings.upload_url_expires_seconds
    key = cover_upload_key(str(track.id))
    return UploadTarget(
        url=storage.presign_put(key, body.content_type, expires=expires),
        headers={"Content-Type": body.content_type},
        expires_at=datetime.now(UTC) + timedelta(seconds=expires),
    )


@router.post(
    "/tracks/{track_id}/cover/complete",
    summary="Use the uploaded cover",
    description="Owner only (404 for anyone else). Checks the image (JPEG, PNG or WebP, at "
    "most 10 MB; 422 and deleted otherwise) and resizes it in the background: the track "
    "answers `cover_processing: true` until the new cover is in `media`. 409 while the "
    "image has not arrived.",
    operation_id="completeTrackCover",
    responses=problem_responses(401, 403, 404, 409, 422),
)
async def complete_cover(
    track_id: UUID,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> Track:
    track = await covers.finish_cover(session, storage, track_id, user.id)
    return await track_answer(session, storage, settings, track, user.id)


@router.delete(
    "/tracks/{track_id}/cover",
    status_code=204,
    summary="Remove the cover",
    description="Owner only (404 for anyone else). The track shows the generated cover "
    "instead. Same states as `POST /tracks/{id}/cover`.",
    operation_id="deleteTrackCover",
    responses=problem_responses(401, 404, 409),
)
async def delete_cover(
    track_id: UUID,
    user: Annotated[CurrentUser, Depends(current_user)],
    session: Session,
    storage: AppStorage,
) -> None:
    await covers.remove_cover(session, storage, track_id, user.id)


@router.post(
    "/tracks/{track_id}/renew-upload",
    summary="Get new upload URLs for the same draft",
    description="For an upload whose URL expired, or that needs a cover URL it did not ask "
    "for (for multipart drafts, this endpoint signs only the cover). Renewing does not count "
    "towards the quota again. Earlier "
    "URLs keep working until they expire. 409 once the upload has ended (`track_status` says "
    "how), 410 `upload-draft-expired` when the draft is older than 24 hours.",
    operation_id="renewTrackUpload",
    responses=problem_responses(401, 403, 404, 409, 410, 422),
)
async def renew_upload(
    track_id: UUID,
    body: UploadRenewal,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> RenewedUpload:
    track = await editing.renew_upload(
        session,
        track_id,
        user.id,
        cover_expected=body.cover_content_type is not None,
        upload_url_expires_seconds=settings.upload_url_expires_seconds,
    )
    in_parts = await parts.find(session, track.id) is not None
    return RenewedUpload(
        track=await track_answer(session, storage, settings, track, track.owner_id),
        upload=None
        if in_parts
        else _target(storage, settings, track, original_key(str(track.id)), body.content_type),
        cover_upload=_cover_target(storage, settings, track, body.cover_content_type),
    )


@router.post(
    "/tracks/{track_id}/upload-parts",
    summary="Which parts of an upload have arrived, and URLs for the others",
    description="For a draft made with `POST /tracks/multipart`: the first call starts the "
    "transfer, and the same call continues one that was cut off, also from another "
    "page or hours later. PUT each missing part to its URL, then call `complete` (the "
    "server finishes by itself if the client is gone). Call again for new URLs when "
    "these expire. A part that arrived with the wrong size is missing. 404 when the "
    "draft is gone, 410 `upload-draft-expired` when it is older than 24 hours, 409 "
    "`illegal-transition` once the upload has ended (`track_status` says how), 409 "
    "`upload-not-in-parts` for a draft made with `POST /tracks`.",
    operation_id="signTrackUploadParts",
    responses=problem_responses(401, 403, 404, 409, 410, 429),
)
async def sign_parts(
    track_id: Annotated[UUID, Path(description="ID of the multipart draft")],
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    limiter: Annotated[RateLimiter, Depends(get_rate_limiter)],
) -> UploadParts:
    limiter.check(UPLOAD_PARTS_PER_USER, str(user.id))
    seconds = settings.upload_url_expires_seconds
    signed = await editing.sign_parts(
        session, storage, track_id, user.id, upload_url_expires_seconds=seconds
    )
    upload, upload_id = signed.upload, signed.upload_id
    return UploadParts(
        size_bytes=upload.size_bytes,
        part_size=upload.part_size,
        part_count=len(upload.numbers),
        arrived=signed.arrived,
        # The URLs are credentials: never log them.
        missing=[
            PartTarget(
                part_number=number,
                offset=upload.offset(number),
                size_bytes=upload.length(number),
                url=storage.presign_part(upload.key, upload_id, number, expires=seconds),
            )
            for number in signed.missing
        ]
        if upload_id is not None
        else [],
        expires_at=signed.track.upload_expires_at,
        draft_expires_at=signed.track.created_at + DRAFT_TTL,
    )


@router.patch(
    "/tracks/{track_id}",
    summary="Change a track's title, description, tags or visibility",
    description="Owner only (404 for anyone else). Send only what changes. Works in every "
    "state except `rejected` and `removed` (409). A private track disappears for others at "
    "once; a stream URL someone already has works until it expires.",
    operation_id="updateTrack",
    responses=problem_responses(401, 403, 404, 409, 422),
)
async def update_track(
    track_id: UUID,
    body: TrackChanges,
    request: Request,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> Track:
    track = await editing.update_details(
        session,
        track_id,
        user.id,
        body.columns(),
        active_model_version=settings.active_analyzer_version,
    )
    # GET /genres counts public tracks.
    request.app.state.genres_cache = None
    return await track_answer(session, storage, settings, track, user.id)


@router.delete(
    "/tracks/{track_id}",
    status_code=204,
    summary="Delete a track, or discard an upload that has not ended",
    description="Owner only (404 for anyone else, and when repeated). A `draft` is "
    "discarded with what was sent for it, for a user who picked another file or none; stop "
    "the PUT first. A track whose upload has ended is deleted for good: it leaves search, "
    "likes and every playlist, and its files are deleted. With an open report it is hidden "
    "at once and kept for moderators until the report is closed or for 90 days (#122). "
    "Deleted and discarded tracks from the last 24 hours count towards the daily quota, "
    "except five discarded drafts. 409 while the track is `uploaded` or `processing`, and "
    "for a `removed` one.",
    operation_id="discardTrackUpload",
    responses=problem_responses(401, 404, 409),
)
async def discard_upload(
    track_id: UUID,
    request: Request,
    user: Annotated[CurrentUser, Depends(current_user)],
    session: Session,
    storage: AppStorage,
) -> None:
    await deletion.delete_track(session, storage, track_id, user.id)
    # GET /genres counts public tracks.
    request.app.state.genres_cache = None


@router.post(
    "/tracks/{track_id}/complete",
    summary="Finish an upload: check the file and start processing",
    description="Checks the uploaded original (at most 200 MB, an audio file), moves the "
    "track to `uploaded` and queues processing. A file over the limit or not audio is "
    "deleted and the track `rejected` (422). 409 while the file has not arrived or while "
    "the draft has `details_pending`, 410 once the upload URL expired without the file. "
    "Calling it again after success answers the track as it is. Optional: once the "
    "file has arrived, the server does the same by itself within a few minutes; this call "
    "only makes it sooner.",
    operation_id="completeTrackUpload",
    responses=problem_responses(401, 403, 404, 409, 410, 422),
)
async def complete_upload(
    track_id: UUID,
    user: Poster,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
) -> Track:
    track = await service.complete_upload(session, storage, track_id, user.id)
    return await track_answer(session, storage, settings, track, user.id)
