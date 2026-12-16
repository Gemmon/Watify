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

Creating, completing, editing and renewing need the current terms accepted and an account
that is not upload-banned (D-029, D-043: 403 `terms-not-accepted`, 403 `upload-banned`).
Each user may create UPLOAD_DAILY_QUOTA tracks per rolling 24 hours.
"""

import re
from datetime import datetime
from typing import Annotated, Final, Literal, Self
from uuid import UUID

from fastapi import APIRouter, Depends, Request
from pydantic import AfterValidator, BaseModel, Field, StringConstraints, model_validator
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.deps import CurrentUser, current_user
from watify.api.problems import problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Poster, Session, Track, track_answer
from watify.domain.tracks import Visibility, is_audio_content_type
from watify.settings import Settings
from watify.storage import Storage, cover_upload_key, original_key
from watify.tracks import editing, service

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
    """What the PUTs will send. The types may differ from those of `POST /tracks`."""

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
            details_pending=body.details_pending,
        ),
        daily_quota=settings.upload_daily_quota,
        upload_url_expires_seconds=settings.upload_url_expires_seconds,
        active_model_version=settings.active_analyzer_version,
    )
    await session.commit()

    return await _draft_answer(
        session, storage, settings, track, body.content_type, body.cover_content_type
    )


async def _draft_answer(
    session: AsyncSession,
    storage: Storage,
    settings: Settings,
    track: service.Track,
    content_type: str,
    cover_content_type: str | None,
) -> TrackDraft:
    """The draft with freshly signed links, which are credentials: never log them."""

    def target(key: str, media_type: str) -> UploadTarget:
        seconds = settings.upload_url_expires_seconds
        return UploadTarget(
            url=storage.presign_put(key, media_type, expires=seconds),
            headers={"Content-Type": media_type},
            expires_at=track.upload_expires_at,
        )

    key = str(track.id)
    return TrackDraft(
        track=await track_answer(session, storage, settings, track, track.owner_id),
        upload=target(original_key(key), content_type),
        cover_upload=target(cover_upload_key(key), cover_content_type)
        if cover_content_type is not None
        else None,
    )


@router.post(
    "/tracks/{track_id}/renew-upload",
    summary="Get new upload URLs for the same draft",
    description="For an upload whose URL expired, or that needs a cover URL it did not ask "
    "for. The draft stays the same and does not count towards the daily quota again. Earlier "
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
) -> TrackDraft:
    track = await editing.renew_upload(
        session,
        track_id,
        user.id,
        cover_expected=body.cover_content_type is not None,
        upload_url_expires_seconds=settings.upload_url_expires_seconds,
    )
    return await _draft_answer(
        session, storage, settings, track, body.content_type, body.cover_content_type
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
    summary="Discard an upload that has not ended",
    description="Owner only (404 for anyone else, and when repeated). Deletes a `draft` and "
    "what was sent for it, for a user who picked another file or none; stop the PUT first. "
    "Five discarded uploads in 24 hours do not count towards the daily quota, further ones "
    "do. Any other state answers 409.",
    operation_id="discardTrackUpload",
    responses=problem_responses(401, 404, 409),
)
async def discard_upload(
    track_id: UUID,
    user: Annotated[CurrentUser, Depends(current_user)],
    session: Session,
    storage: AppStorage,
) -> None:
    await editing.discard_draft(session, storage, track_id, user.id)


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
