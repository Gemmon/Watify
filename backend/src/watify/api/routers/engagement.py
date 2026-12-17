"""Likes and listen events (#18, D-042).

Listen events feed play counts and recommendations (plan.md § 7, § 9). A client sends
`start` and `end` events in batches, each with its own `client_event_id`; a resent batch
is not counted twice.
"""

from datetime import datetime
from typing import Annotated, Self
from uuid import UUID

from fastapi import APIRouter, Depends, Response
from pydantic import AwareDatetime, BaseModel, Field, model_validator

from watify.accounts.deps import CurrentUser, current_user
from watify.api.pagination import (
    Page,
    PageParams,
    build_page,
    decode_cursor,
    encode_cursor,
    page_params,
)
from watify.api.problems import problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Session, Track, track_answers
from watify.domain.listens import (
    MAX_BATCH,
    MAX_LISTENED_MS,
    SOURCE_PATTERN,
    EndReason,
    ListenEventType,
)
from watify.engagement import service
from watify.recs import taste

router = APIRouter(tags=["engagement"])

User = Annotated[CurrentUser, Depends(current_user)]

# End reasons that change a taste vector (`watify.domain.recs.SIGNAL_WEIGHTS`).
TASTE_REASONS = frozenset({EndReason.COMPLETE, EndReason.SKIP})


@router.put(
    "/tracks/{track_id}/like",
    status_code=204,
    summary="Like a track",
    description="Idempotent: liking a liked track changes nothing. 404 for a track the "
    "caller may not see.",
    operation_id="likeTrack",
    responses=problem_responses(401, 404),
)
async def like_track(
    track_id: UUID, session: Session, settings: AppSettings, user: User
) -> Response:
    await service.like(session, user.id, track_id)
    await taste.schedule_refresh(session, user.id, model_version=settings.active_analyzer_version)
    await session.commit()
    return Response(status_code=204)


@router.delete(
    "/tracks/{track_id}/like",
    status_code=204,
    summary="Remove a like",
    description="Idempotent: 204 whether or not the track was liked.",
    operation_id="unlikeTrack",
    responses=problem_responses(401),
)
async def unlike_track(
    track_id: UUID, session: Session, settings: AppSettings, user: User
) -> Response:
    await service.unlike(session, user.id, track_id)
    await taste.schedule_refresh(session, user.id, model_version=settings.active_analyzer_version)
    await session.commit()
    return Response(status_code=204)


class LikedTrack(BaseModel):
    track: Track
    liked_at: datetime


@router.get(
    "/me/likes",
    summary="The caller's liked tracks, newest like first",
    description="Tracks the caller may no longer see (unpublished, made private by "
    "another owner) are left out.",
    operation_id="listMyLikes",
    responses=problem_responses(400, 401),
)
async def list_my_likes(
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    user: User,
    params: Annotated[PageParams, Depends(page_params)],
) -> Page[LikedTrack]:
    after = decode_cursor(params.cursor, [datetime, UUID]) if params.cursor else None
    rows = await service.list_likes(
        session, user.id, limit=params.limit + 1, after=(after[0], after[1]) if after else None
    )
    page = build_page(rows, params.limit, key=lambda row: (row.liked_at, row.track.id))
    answers = await track_answers(
        session, storage, settings, (row.track for row in page.items), user.id
    )
    items = [
        LikedTrack(
            track=answers[row.track.id],
            liked_at=row.liked_at,
        )
        for row in page.items
    ]
    return Page(items=items, next_cursor=page.next_cursor)


class HistoryEntry(BaseModel):
    track: Track
    played_at: datetime = Field(description="Client time of the listen's `start`")


@router.get(
    "/me/history",
    summary="The caller's listening history, newest first",
    description="One entry per listen the caller started; starts of the same track in a "
    "row are one entry, at the latest. Covers the last 180 days, after which raw listen "
    "events are rolled up. Private to the caller. Tracks the caller may no longer see are "
    "left out.",
    operation_id="listMyHistory",
    responses=problem_responses(400, 401),
)
async def list_my_history(
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    user: User,
    params: Annotated[PageParams, Depends(page_params)],
) -> Page[HistoryEntry]:
    after = decode_cursor(params.cursor, [datetime, int]) if params.cursor else None
    rows = await service.list_history(
        session, user.id, limit=params.limit + 1, after=(after[0], after[1]) if after else None
    )
    shown = rows[: params.limit]
    last = shown[-1] if len(rows) > params.limit and shown else None
    answers = await track_answers(session, storage, settings, (row.track for row in shown), user.id)
    items = [HistoryEntry(track=answers[row.track.id], played_at=row.played_at) for row in shown]
    return Page[HistoryEntry](
        items=items,
        next_cursor=encode_cursor((last.played_at, last.listen_id)) if last else None,
    )


class ListenEvent(BaseModel):
    client_event_id: UUID = Field(
        description="Idempotency key, a fresh UUID per event; sent again, it is ignored"
    )
    track_id: UUID
    event: ListenEventType
    position_ms: int = Field(ge=0, description="Playback position when the event happened")
    listened_ms: int | None = Field(
        default=None,
        ge=0,
        le=MAX_LISTENED_MS,
        description="`end` only: milliseconds actually played in this listen; "
        "30000 or more counts as a play",
    )
    reason: EndReason | None = Field(default=None, description="`end` only: why the listen ended")
    source: str = Field(
        pattern=SOURCE_PATTERN,
        description="Where the listener found the track: search, playlist, "
        "recs:<shelf> (for_you, because_you_listened, popular_in_genres, more_like_this), "
        "feed or track",
    )
    occurred_at: AwareDatetime = Field(description="Client time of the event")

    @model_validator(mode="after")
    def _end_fields(self) -> Self:
        if self.event is ListenEventType.END:
            if self.listened_ms is None or self.reason is None:
                raise ValueError("an end event needs listened_ms and reason")
        elif self.listened_ms is not None or self.reason is not None:
            raise ValueError("a start event carries no listened_ms or reason")
        return self


class ListenBatch(BaseModel):
    events: list[ListenEvent] = Field(min_length=1, max_length=MAX_BATCH)


class ListenBatchResult(BaseModel):
    accepted: int = Field(description="Events stored by this request")
    duplicates: int = Field(description="Events already stored (same `client_event_id`)")
    ignored: int = Field(description="Events for tracks the caller may not see")


@router.post(
    "/listens",
    summary="Record a batch of listen events",
    description=f"Up to {MAX_BATCH} `start` and `end` events, no periodic progress events. "
    "Safe to resend: events are keyed by `client_event_id` per user, so a resent batch "
    "is not counted twice. A `start` with no `end` after 24 hours is closed by the "
    "nightly job. A batch with a completed or skipped listen queues a refresh of the "
    "caller's taste (For you).",
    operation_id="recordListens",
    responses=problem_responses(401, 422),
)
async def record_listens(
    body: ListenBatch, session: Session, settings: AppSettings, user: User
) -> ListenBatchResult:
    result = await service.record_events(
        session,
        user.id,
        [
            service.ListenInput(
                client_event_id=e.client_event_id,
                track_id=e.track_id,
                event=e.event.value,
                position_ms=e.position_ms,
                listened_ms=e.listened_ms,
                reason=e.reason.value if e.reason else None,
                source=e.source,
                occurred_at=e.occurred_at,
            )
            for e in body.events
        ],
    )
    if result.accepted and any(e.reason in TASTE_REASONS for e in body.events):
        await taste.schedule_refresh(
            session, user.id, model_version=settings.active_analyzer_version
        )
    await session.commit()
    return ListenBatchResult(
        accepted=result.accepted, duplicates=result.duplicates, ignored=result.ignored
    )
