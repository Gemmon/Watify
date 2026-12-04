"""Reports and blocks (#26, D-029): the safety tools every user has.

- `POST /reports` files a report on a track, comment, playlist or user profile the caller
  can see. Terms acceptance is not needed: a report is not posting.
- `PUT /users/{id}/block` and `DELETE /users/{id}/block` block and unblock; a block hides
  content both ways through `watify.visibility` and ends follows between the two.
- `GET /me/blocks` lists the users the caller blocked, so a client can offer to unblock.

Moderators work through `/admin/moderation` (`watify.api.routers.admin`).
"""

from datetime import datetime
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Response
from pydantic import BaseModel, Field, StringConstraints
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.deps import CurrentUser, current_user
from watify.api.pagination import Page, PageParams, build_page, decode_cursor, page_params
from watify.api.problems import problem_responses
from watify.db import get_session
from watify.domain.moderation import ReportReason, TargetType
from watify.moderation import reports

router = APIRouter(tags=["moderation"])

Session = Annotated[AsyncSession, Depends(get_session)]
Signed = Annotated[CurrentUser, Depends(current_user)]


class NewReport(BaseModel):
    target_type: TargetType = Field(description="`user` reports the profile")
    target_id: UUID
    reason: ReportReason
    details: Annotated[str, StringConstraints(strip_whitespace=True, max_length=2000)] | None = None


class Report(BaseModel):
    id: UUID
    target_type: TargetType
    target_id: UUID
    reason: ReportReason
    details: str | None
    status: str = Field(description="`open` until a moderator acts, then `resolved`")
    created_at: datetime


class BlockedUser(BaseModel):
    user_id: UUID
    display_name: str
    blocked_at: datetime


@router.post(
    "/reports",
    status_code=201,
    summary="Report a track, comment, playlist or user profile",
    description="The target must be visible to the caller (404 otherwise); reporting your own "
    "content answers 422. Reporting a target again while the earlier report is open "
    "answers 200 with that report instead of adding one. Moderators see the report in "
    "`GET /admin/moderation`.",
    operation_id="createReport",
    responses=problem_responses(401, 404, 422),
)
async def create_report(
    body: NewReport, user: Signed, session: Session, response: Response
) -> Report:
    report, created = await reports.create_report(
        session, user.id, body.target_type, body.target_id, body.reason, body.details or None
    )
    await session.commit()
    if not created:
        response.status_code = 200
    return Report.model_validate(report, from_attributes=True)


@router.put(
    "/users/{user_id}/block",
    status_code=204,
    summary="Block a user",
    description="Hides their content from you and yours from them, and ends follows between "
    "you. Blocking someone you already blocked changes nothing.",
    operation_id="blockUser",
    responses=problem_responses(401, 404, 422),
)
async def block_user(user_id: UUID, user: Signed, session: Session) -> Response:
    await reports.block_user(session, user.id, user_id)
    await session.commit()
    return Response(status_code=204)


@router.delete(
    "/users/{user_id}/block",
    status_code=204,
    summary="Unblock a user",
    description="Unblocking someone you did not block changes nothing.",
    operation_id="unblockUser",
    responses=problem_responses(401),
)
async def unblock_user(user_id: UUID, user: Signed, session: Session) -> Response:
    await reports.unblock_user(session, user.id, user_id)
    await session.commit()
    return Response(status_code=204)


@router.get(
    "/me/blocks",
    summary="The users you blocked, newest first",
    operation_id="listBlockedUsers",
    responses=problem_responses(400, 401),
)
async def list_blocks(
    user: Signed, session: Session, params: Annotated[PageParams, Depends(page_params)]
) -> Page[BlockedUser]:
    after = None
    if params.cursor is not None:
        at, uid = decode_cursor(params.cursor, [datetime, UUID])
        after = (at, uid)
    rows = await reports.list_blocks(session, user.id, params.limit + 1, after)
    items = [BlockedUser.model_validate(row, from_attributes=True) for row in rows]
    return build_page(items, params.limit, key=lambda b: (b.blocked_at, b.user_id))
