"""Moderation queue and admin actions (#26, D-029, D-043). Admin role only.

- `GET /admin/moderation`: open reports and tracks held for review, oldest first; with
  `state=resolved`, resolved reports newest first (where a moderator finds a target to
  restore).
- `POST /admin/moderation/{id}/actions`: remove, restore, warn, ban, clear a profile, or
  uphold a copyright strike. `{id}` is the id of the target (a queue item's `target_id`) and
  the body names its `target_type`. Every action is written to `moderation_actions` and
  `audit_log`, and resolves the target's open reports.

No endpoint grants the admin role: `python -m watify.admin promote <email>` does.
"""

import asyncio
from datetime import datetime
from typing import Annotated, Literal
from uuid import UUID

import structlog
from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, Field, StringConstraints
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.deps import CurrentUser, require_admin
from watify.api.pagination import Page, PageParams, build_page, decode_cursor, page_params
from watify.api.problems import problem_responses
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
    report_id: UUID | None = Field(
        default=None, description="The report this action answers, when there is one"
    )


class ActionResult(BaseModel):
    action_id: UUID
    action: ModAction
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
    "bio and avatar; `warn` is recorded only; `ban` bans a user's account; "
    "`uphold_copyright_strike` records a strike against the track's owner, removes the track, "
    "and bans uploads at the third strike. 422 when the action does not fit the target "
    "type, 404 for an unknown target, 409 when the target is not in a state the action needs.",
    operation_id="applyModerationAction",
    responses=problem_responses(401, 403, 404, 409, 422),
)
async def apply_action(
    target_id: UUID,
    body: ActionRequest,
    admin: Admin,
    session: Session,
    request: Request,
) -> ActionResult:
    result = await actions.apply_action(
        session,
        admin.id,
        body.target_type,
        target_id,
        body.action,
        note=body.note or None,
        report_id=body.report_id,
    )
    await session.commit()
    if result.avatar_key_to_delete is not None:
        storage: Storage = request.app.state.storage
        try:
            await asyncio.to_thread(storage.delete, result.avatar_key_to_delete)
        except Exception:
            # The profile is cleared already; a leftover object is cleaned up later.
            logger.exception("avatar delete failed", user_id=str(target_id))
    return ActionResult.model_validate(result, from_attributes=True)
