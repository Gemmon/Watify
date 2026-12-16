"""Uploading a track (#9, D-017): a draft with presigned PUT URLs, then completion.

1. `POST /tracks` creates a draft and returns a presigned PUT for the original (and for
   a cover if asked), valid UPLOAD_URL_EXPIRES_SECONDS (15 minutes), content type pinned.
2. The client PUTs the bytes straight to object storage, sending exactly the given
   headers.
3. `POST /tracks/{id}/complete` checks the object (size by HEAD, audio signature), moves
   the track to `uploaded` and enqueues `tracks.process_track`. If the client is gone, the
   worker does the same within minutes of the last byte (D-074, `watify.tracks.arrival`).

Both need the current terms accepted and an account that is not upload-banned (D-029,
D-043: 403 `terms-not-accepted`, 403 `upload-banned`). Each user may create
UPLOAD_DAILY_QUOTA tracks per rolling 24 hours.
"""

import re
from datetime import datetime
from typing import Annotated, Final, Literal
from uuid import UUID

from fastapi import APIRouter
from pydantic import AfterValidator, BaseModel, Field, StringConstraints

from watify.api.problems import problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Poster, Session, Track, track_answer
from watify.domain.tracks import Visibility, is_audio_content_type
from watify.storage import cover_upload_key, original_key
from watify.tracks import service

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
AudioContentType = Annotated[
    str,
    Field(
        max_length=129,
        description="The original's media type: audio/*, or "
        "application/ogg, video/mp4, video/webm; the PUT must send exactly this",
    ),
    AfterValidator(_audio_content_type),
]


class NewTrack(BaseModel):
    title: Title
    description: (
        Annotated[str, StringConstraints(strip_whitespace=True, max_length=5000)] | None
    ) = None
    tags: Annotated[list[Tag], Field(max_length=MAX_TAGS), AfterValidator(_unique_tags)] = Field(
        default_factory=list[str]
    )
    visibility: Visibility = Visibility.PUBLIC
    publish_when_ready: bool = Field(
        default=False,
        description="Publish the track as soon as it is processed, without a call to "
        "`POST /tracks/{id}/publish`. It stays `ready` if the account may no longer upload "
        "by then, or if a moderator had to clear it first.",
    )
    content_type: AudioContentType
    cover_content_type: Literal["image/jpeg", "image/png", "image/webp"] | None = Field(
        default=None, description="Ask for a cover upload URL too (at most 10 MB)"
    )


class UploadTarget(BaseModel):
    """Where to PUT the bytes: send exactly `headers`, before `expires_at`."""

    url: str
    method: Literal["PUT"] = "PUT"
    headers: dict[str, str]
    expires_at: datetime


class TrackDraft(BaseModel):
    track: Track
    upload: UploadTarget = Field(description="For the original audio file (at most 200 MB)")
    cover_upload: UploadTarget | None = Field(
        default=None, description="For the cover image, when `cover_content_type` was given"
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
    track = await service.create_draft(
        session,
        user.id,
        service.NewTrack(
            title=body.title,
            description=body.description or None,
            tags=body.tags,
            visibility=body.visibility,
            publish_when_ready=body.publish_when_ready,
            cover_expected=body.cover_content_type is not None,
        ),
        daily_quota=settings.upload_daily_quota,
        upload_url_expires_seconds=settings.upload_url_expires_seconds,
        active_model_version=settings.active_analyzer_version,
    )
    await session.commit()

    seconds = settings.upload_url_expires_seconds
    expires_at = track.upload_expires_at
    key = str(track.id)
    upload = UploadTarget(
        url=storage.presign_put(original_key(key), body.content_type, expires=seconds),
        headers={"Content-Type": body.content_type},
        expires_at=expires_at,
    )
    cover = None
    if body.cover_content_type is not None:
        cover = UploadTarget(
            url=storage.presign_put(cover_upload_key(key), body.cover_content_type, seconds),
            headers={"Content-Type": body.cover_content_type},
            expires_at=expires_at,
        )
    return TrackDraft(
        track=await track_answer(session, storage, settings, track, user.id),
        upload=upload,
        cover_upload=cover,
    )


@router.post(
    "/tracks/{track_id}/complete",
    summary="Finish an upload: check the file and start processing",
    description="Checks the uploaded original (at most 200 MB, an audio file), moves the "
    "track to `uploaded` and queues processing. A file over the limit or not audio is "
    "deleted and the track `rejected` (422). 409 while the file has not arrived, 410 "
    "once the upload URL expired without it. Calling it again after success answers "
    "the track as it is. Optional: once the file has arrived, the server does the same by "
    "itself within a few minutes; this call only makes it sooner.",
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
