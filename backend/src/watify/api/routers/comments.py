"""Comments on tracks (#21, D-009, D-029, D-054).

- Reading needs no account, only a track the caller may see. Comments of blocked users,
  removed comments and comments on hidden tracks are left out (`watify.visibility`).
- Posting and editing need the current terms accepted (403 `terms-not-accepted`), are
  rate limited per user, and are refused when the text holds a word of the configured filter.
- Replies go one level deep. The author or the track's owner may delete; moderators remove
  and restore through `/admin/moderation`, and anyone can report a comment (`POST /reports`).
"""

from datetime import datetime
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Response
from pydantic import BaseModel, Field, StringConstraints

from watify.accounts.deps import (
    CurrentUser,
    current_user,
    get_rate_limiter,
    optional_user,
    require_current_terms,
)
from watify.accounts.ratelimit import RateLimiter
from watify.api.pagination import Page, PageParams, build_page, decode_cursor, page_params
from watify.api.problems import problem_responses
from watify.api.routers.tracks import AppSettings, Session
from watify.comments import service
from watify.domain.comments import MAX_BODY_LENGTH

router = APIRouter(tags=["comments"])

Poster = Annotated[CurrentUser, Depends(require_current_terms)]
Signed = Annotated[CurrentUser, Depends(current_user)]
Viewer = Annotated[CurrentUser | None, Depends(optional_user)]
Limiter = Annotated[RateLimiter, Depends(get_rate_limiter)]

Body = Annotated[
    str, StringConstraints(strip_whitespace=True, min_length=1, max_length=MAX_BODY_LENGTH)
]


class Comment(BaseModel):
    id: UUID
    track_id: UUID
    parent_id: UUID | None = Field(description="Set on a reply, null on a first-level comment")
    author_id: UUID
    author_display_name: str
    body: str = Field(description="Plain text; clients must never render it as HTML")
    created_at: datetime
    edited_at: datetime | None
    removed: bool = Field(
        description="A moderator removed it; only its author still sees it, to read the status"
    )


class CommentThread(Comment):
    replies: list[Comment] = Field(description="Visible replies, oldest first")


class NewComment(BaseModel):
    body: Body
    parent_id: UUID | None = Field(
        default=None, description="A first-level comment of the same track, to reply to it"
    )


class CommentEdit(BaseModel):
    body: Body


def _comment(comment: service.Comment) -> Comment:
    return Comment.model_validate(comment, from_attributes=True)


def _thread(comment: service.Comment) -> CommentThread:
    return CommentThread(
        **_comment(comment).model_dump(), replies=[_comment(r) for r in comment.replies]
    )


@router.get(
    "/tracks/{track_id}/comments",
    summary="Comments on a track, oldest first, with their replies",
    description="First-level comments in keyset pages, each with its visible replies. "
    "404 for a track the caller may not see. Signed-out callers allowed.",
    operation_id="listComments",
    responses=problem_responses(400, 404),
)
async def list_comments(
    track_id: UUID,
    session: Session,
    viewer: Viewer,
    params: Annotated[PageParams, Depends(page_params)],
) -> Page[CommentThread]:
    after = decode_cursor(params.cursor, [datetime, UUID]) if params.cursor else None
    rows = await service.list_comments(
        session,
        track_id,
        viewer.id if viewer else None,
        limit=params.limit + 1,
        after=(after[0], after[1]) if after else None,
    )
    # The extra row only signals another page; its replies were fetched but are not sent.
    return build_page(
        [_thread(row) for row in rows], params.limit, key=lambda c: (c.created_at, c.id)
    )


@router.post(
    "/tracks/{track_id}/comments",
    status_code=201,
    summary="Comment on a track, or reply to a comment",
    description="Needs the current terms accepted. 404 for a track or parent the caller may "
    "not see; 422 for a reply to a reply, a parent on another track, or a word the filter "
    "refuses; 429 with `Retry-After` past the rate limit.",
    operation_id="createComment",
    responses=problem_responses(401, 403, 404, 422, 429),
)
async def create_comment(
    track_id: UUID,
    body: NewComment,
    session: Session,
    settings: AppSettings,
    limiter: Limiter,
    user: Poster,
) -> Comment:
    comment = await service.create_comment(
        session,
        limiter,
        settings.comment_blocked_words,
        user.id,
        track_id,
        body.body,
        body.parent_id,
    )
    await session.commit()
    return _comment(comment)


@router.patch(
    "/comments/{comment_id}",
    summary="Edit your own comment",
    description="Needs the current terms accepted and shares the posting rate limit. 403 for "
    "someone else's comment, 409 once a moderator removed it, 422 for a filtered word.",
    operation_id="editComment",
    responses=problem_responses(401, 403, 404, 409, 422, 429),
)
async def edit_comment(
    comment_id: UUID,
    body: CommentEdit,
    session: Session,
    settings: AppSettings,
    limiter: Limiter,
    user: Poster,
) -> Comment:
    comment = await service.edit_comment(
        session, limiter, settings.comment_blocked_words, user.id, comment_id, body.body
    )
    await session.commit()
    return _comment(comment)


@router.delete(
    "/comments/{comment_id}",
    status_code=204,
    summary="Delete a comment (its replies are hidden with it)",
    description="For its author and for the owner of the track it sits on. A soft delete: "
    "the comment and its replies disappear from every read, moderators still see it in the "
    "queue, and open reports on it stay open. Deleting again answers 204. 404 if the caller "
    "cannot see it, 403 for anyone else.",
    operation_id="deleteComment",
    responses=problem_responses(401, 403, 404),
)
async def delete_comment(comment_id: UUID, session: Session, user: Signed) -> Response:
    await service.delete_comment(session, user.id, comment_id)
    await session.commit()
    return Response(status_code=204)
