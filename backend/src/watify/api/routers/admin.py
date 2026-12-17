"""Moderation queue and admin actions (#26, D-029, D-043). Admin role only.

- `GET /admin/moderation`: open reports and tracks held for review, oldest first; with
  `state=resolved`, resolved reports newest first (where a moderator finds a target to
  restore).
- `POST /admin/moderation/{id}/actions`: remove, restore, warn, ban, clear a profile, or
  uphold a copyright strike. `{id}` is the id of the target (a queue item's `target_id`) and
  the body names its `target_type`. Every action is written to `moderation_actions` and
  `audit_log`, and resolves the target's open reports.

- `POST /admin/analysis/backfill`: start (or continue) the backfill of an analyzer version
  (#13, D-060): `analysis.backfill` analyses existing tracks from their streams in batches.

User directory and role management live in the admin users router.
"""

import asyncio
from datetime import datetime
from typing import Annotated, Literal
from uuid import UUID

import structlog
from fastapi import APIRouter, Depends, Query, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field, StringConstraints
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue
from watify.accounts.deps import CurrentUser, require_admin
from watify.analysis import backlog
from watify.analysis.registry import ANALYZERS
from watify.api.pagination import Page, PageParams, build_page, decode_cursor, page_params
from watify.api.problems import ProblemError, problem_responses
from watify.db import get_session
from watify.domain.moderation import ModAction, ReportReason, TargetType
from watify.moderation import actions
from watify.storage import Storage

router = APIRouter(tags=["admin"])
logger = structlog.stdlib.get_logger("watify.moderation")

Session = Annotated[AsyncSession, Depends(get_session)]
Admin = Annotated[CurrentUser, Depends(require_admin)]


class QueueItem(BaseModel):
    id: UUID = Field(description="The report id, or the track id for a held track")
    kind: Literal["report", "held_track"]
    created_at: datetime = Field(description="When reported, or when the track was held")
    target_type: TargetType
    target_id: UUID = Field(description="Pass as `{id}` to `POST /admin/moderation/{id}/actions`")
    target_owner_id: UUID | None = Field(description="Owner, author or the user; null if gone")
    target_label: str | None = Field(
        description="Track or playlist title, start of a comment, or a display name"
    )
    target_state: str | None = Field(
        description="Track status; `visible` or `removed` for comments and playlists; "
        "account status for users; null if the target is gone"
    )
    reason: ReportReason | None = Field(description="Reports only")
    details: str | None = Field(description="Reports only")
    reporter_id: UUID | None = Field(description="Reports only; null once the reporter left")
    hold_reason: str | None = Field(description="Held tracks only: why it was held")
    matched_track_id: UUID | None = Field(
        description="Held tracks only: the track it duplicates, when known"
    )


class ActionRequest(BaseModel):
    target_type: TargetType
    action: ModAction
    note: Annotated[str, StringConstraints(strip_whitespace=True, max_length=1000)] | None = None
    reason_for_user: (
        Annotated[str, StringConstraints(strip_whitespace=True, max_length=500)] | None
    ) = None
    days: int | None = Field(
        default=None, strict=True, ge=1, le=365, description="Required for suspend"
    )
    report_id: UUID | None = Field(
        default=None, description="The report this action answers, when there is one"
    )


class ActionResponse(BaseModel):
    action_id: UUID
    target_type: TargetType
    target_id: UUID
    resolved_reports: int = Field(description="Open reports on the target, now resolved")
    strike_count: int | None = Field(
        default=None, description="`uphold_copyright_strike`: the owner's upheld strikes"
    )
    upload_banned: bool | None = Field(
        default=None,
        description="`uphold_copyright_strike`: whether the owner can no longer upload",
    )


class ActionResult(ActionResponse):
    # These are the only values a request from the original contract can receive.
    action: Literal["remove", "restore", "clear_profile", "warn", "ban", "uphold_copyright_strike"]


class SuspendResult(ActionResponse):
    action: Literal["suspend"]


@router.get(
    "/admin/moderation",
    summary="The moderation queue: open reports and held-for-review tracks",
    operation_id="listModerationQueue",
    responses=problem_responses(400, 401, 403),
)
async def list_queue(
    admin: Admin,
    session: Session,
    params: Annotated[PageParams, Depends(page_params)],
    state: Annotated[
        Literal["open", "resolved"],
        Query(
            description="`open` (default): reports to answer and held tracks; "
            "`resolved`: past reports"
        ),
    ] = "open",
) -> Page[QueueItem]:
    after = None
    if params.cursor is not None:
        at, item_id = decode_cursor(params.cursor, [datetime, UUID])
        after = (at, item_id)
    rows = await actions.queue_page(session, state, params.limit + 1, after)
    items = [QueueItem.model_validate(row, from_attributes=True) for row in rows]
    return build_page(items, params.limit, key=lambda i: (i.created_at, i.id))


@router.post(
    "/admin/moderation/{target_id}/actions",
    summary="Act on a track, comment, playlist or user",
    description="`remove` and `restore` apply to tracks, comments and playlists (restoring a held "
    "track clears the hold; `restore` on a user lifts a ban); `clear_profile` clears a user's "
    "bio and avatar; `warn` is recorded only; `ban` is permanent and `suspend` is timed; "
    "`uphold_copyright_strike` records a strike against the track's owner, removes the track, "
    "and bans uploads at the third strike. 422 when the action does not fit the target "
    "type, 404 for an unknown target, 409 when the target is not in a state the action needs.",
    operation_id="applyModerationAction",
    response_model=ActionResult,
    responses=problem_responses(401, 403, 404, 409, 422)
    | {201: {"model": SuspendResult, "description": "Suspension created"}},
)
async def apply_action(
    target_id: UUID,
    body: ActionRequest,
    admin: Admin,
    session: Session,
    request: Request,
) -> ActionResult | JSONResponse:
    result = await actions.apply_action(
        session,
        admin.id,
        body.target_type,
        target_id,
        body.action,
        note=body.note or None,
        report_id=body.report_id,
        reason_for_user=body.reason_for_user or None,
        days=body.days,
    )
    await session.commit()
    if result.avatar_key_to_delete is not None:
        storage: Storage = request.app.state.storage
        try:
            await asyncio.to_thread(storage.delete, result.avatar_key_to_delete)
        except Exception:
            # The profile is cleared already; a leftover object is cleaned up later.
            logger.exception("avatar delete failed", user_id=str(target_id))
    if result.action is ModAction.SUSPEND:
        suspension = SuspendResult.model_validate(result, from_attributes=True)
        return JSONResponse(suspension.model_dump(mode="json"), status_code=201)
    return ActionResult.model_validate(result, from_attributes=True)


class BackfillRequest(BaseModel):
    version: str = Field(
        min_length=1, max_length=32, description="The analyzer `model_version` to backfill"
    )
    batch_size: int = Field(
        default=backlog.DEFAULT_BATCH_SIZE,
        ge=1,
        le=backlog.MAX_BATCH_SIZE,
        description="Tracks analysed per job; the job queues the next one while tracks remain",
    )


class BackfillStarted(BaseModel):
    version: str
    batch_size: int
    remaining: int = Field(description="Tracks without an analysis or failure of the version")
    job_id: int | None = Field(description="The queued job; null when one already waits")


@router.post(
    "/admin/analysis/backfill",
    summary="Backfill an analyzer version over existing tracks",
    description="Queues `analysis.backfill`, which analyses tracks that have a stream and no "
    "row of `version` from their stream files, `batch_size` at a time, and queues itself "
    "again until none remain. Repeating the call resumes it; tracks already done are skipped. "
    "Reads keep showing `ACTIVE_ANALYZER_VERSION`; 422 for a version no analyzer has.",
    operation_id="startAnalysisBackfill",
    status_code=202,
    responses=problem_responses(401, 403, 422),
)
async def start_backfill(body: BackfillRequest, admin: Admin, session: Session) -> BackfillStarted:
    if body.version not in ANALYZERS:
        known = ", ".join(sorted(ANALYZERS))
        raise ProblemError(422, f"No analyzer has version {body.version!r} (known: {known}).")
    job_id = await queue.enqueue_and_wake(
        session,
        backlog.BACKFILL_ANALYSIS,
        {"version": body.version, "batch_size": body.batch_size},
        idempotency_key=body.version,
    )
    left = await backlog.remaining(session, body.version)
    await session.commit()
    logger.info(
        "analysis backfill requested",
        admin_id=str(admin.id),
        model_version=body.version,
        remaining=left,
    )
    return BackfillStarted(
        version=body.version, batch_size=body.batch_size, remaining=left, job_id=job_id
    )
