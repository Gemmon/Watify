"""Comments on tracks, one level of replies (#21, D-009, D-029, D-054).

Each function runs in the caller's session; the caller commits. Every read goes through
`watify.visibility.comment_visible`, so hidden, removed and blocked content never leaves.
Moderators remove and restore comments through `watify.moderation.actions` (`removed_at`);
a comment its author or the track's owner deletes is deleted for good, and the open
reports on it are resolved, since there is nothing left to act on.
"""

from dataclasses import dataclass, field
from datetime import datetime
from typing import Any, Final
from uuid import UUID

from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.ratelimit import Limit, RateLimiter
from watify.api.problems import ProblemError
from watify.domain.comments import MAX_REPLIES_SHOWN, find_blocked_word
from watify.tracks import service as tracks
from watify.visibility import comment_visible, visibility_params

# Posts and edits share one budget per user: a burst of ten, then about two a minute.
COMMENT_PER_USER: Final = Limit("comment-user", 10, 300)

_COLUMNS: Final = (
    "c.id, c.track_id, c.parent_id, c.author_id, u.display_name AS author_display_name, "
    "c.body, c.created_at, c.edited_at, c.removed_at"
)
_FROM: Final = "FROM comments c JOIN users u ON u.id = c.author_id"


@dataclass
class Comment:
    id: UUID
    track_id: UUID
    parent_id: UUID | None
    author_id: UUID
    author_display_name: str
    body: str
    created_at: datetime
    edited_at: datetime | None
    removed: bool
    replies: list[Comment] = field(default_factory=lambda: list[Comment]())


def _comment(row: Any) -> Comment:
    return Comment(
        id=row.id,
        track_id=row.track_id,
        parent_id=row.parent_id,
        author_id=row.author_id,
        author_display_name=row.author_display_name,
        body=row.body,
        created_at=row.created_at,
        edited_at=row.edited_at,
        removed=row.removed_at is not None,
    )


def _not_found() -> ProblemError:
    return ProblemError(404, "No such comment.")


def _check_body(body: str, blocked_words: list[str]) -> None:
    if find_blocked_word(body, blocked_words) is not None:
        raise ProblemError(422, "This comment contains words that are not allowed here.")


# Only constants and a validated alias are interpolated; user values are bound.
# nosemgrep: avoid-sqlalchemy-text
_REPLIES_OF = text(
    f"SELECT {_COLUMNS} {_FROM} WHERE c.parent_id = ANY(:ids) AND {comment_visible('c')} "
    "ORDER BY c.created_at, c.id"
).bindparams(bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True))))


async def list_comments(
    session: AsyncSession,
    track_id: UUID,
    viewer_id: UUID | None,
    *,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[Comment]:
    """Top-level comments of a visible track, oldest first, each with its visible replies
    (at most `MAX_REPLIES_SHOWN`, oldest first); `limit` rows after the keyset `after`.
    A hidden comment hides its replies with it. 404 for a track the viewer may not see.
    """
    await tracks.visible_track(session, track_id, viewer_id)
    keyset = "AND (c.created_at, c.id) > (:after_at, :after_id) " if after else ""
    params: dict[str, Any] = {"track": track_id, "limit": limit, **visibility_params(viewer_id)}
    if after:
        params |= {"after_at": after[0], "after_id": after[1]}
    rows = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_COLUMNS} {_FROM} WHERE c.track_id = :track AND c.parent_id IS NULL "
                f"AND {comment_visible('c')} {keyset}"
                "ORDER BY c.created_at, c.id LIMIT :limit"
            ),
            params,
        )
    ).all()
    top = [_comment(row) for row in rows]
    by_id = {comment.id: comment for comment in top}
    if by_id:
        replies = await session.execute(
            _REPLIES_OF, {"ids": list(by_id), **visibility_params(viewer_id)}
        )
        for row in replies:
            parent = by_id.get(row.parent_id)
            if parent is not None and len(parent.replies) < MAX_REPLIES_SHOWN:
                parent.replies.append(_comment(row))
    return top


async def _get_visible(session: AsyncSession, comment_id: UUID, viewer_id: UUID) -> Comment:
    row = (
        await session.execute(
            # Only constants and a validated alias are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(f"SELECT {_COLUMNS} {_FROM} WHERE c.id = :id AND {comment_visible('c')}"),
            {"id": comment_id, **visibility_params(viewer_id)},
        )
    ).first()
    if row is None:
        raise _not_found()
    return _comment(row)


async def create_comment(
    session: AsyncSession,
    limiter: RateLimiter,
    blocked_words: list[str],
    user_id: UUID,
    track_id: UUID,
    body: str,
    parent_id: UUID | None,
) -> Comment:
    """Post a comment, or a reply when `parent_id` names a visible top-level comment of the
    same track. 404 for an unseen track or parent, 422 for a reply to a reply, a parent on
    another track or a filtered word, 429 over the rate limit.
    """
    await tracks.visible_track(session, track_id, user_id)
    limiter.check(COMMENT_PER_USER, str(user_id))
    _check_body(body, blocked_words)
    if parent_id is not None:
        parent = await _get_visible(session, parent_id, user_id)
        if parent.removed:
            raise _not_found()
        if parent.track_id != track_id:
            raise ProblemError(422, "The comment you reply to is on another track.")
        if parent.parent_id is not None:
            raise ProblemError(422, "Replies go one level deep: reply to the first comment.")
    comment_id: UUID = (
        await session.execute(
            text(
                "INSERT INTO comments (track_id, author_id, parent_id, body) "
                "VALUES (:track, :author, :parent, :body) RETURNING id"
            ),
            {"track": track_id, "author": user_id, "parent": parent_id, "body": body},
        )
    ).scalar_one()
    return await _get_visible(session, comment_id, user_id)


async def edit_comment(
    session: AsyncSession,
    limiter: RateLimiter,
    blocked_words: list[str],
    user_id: UUID,
    comment_id: UUID,
    body: str,
) -> Comment:
    """Change the text of the caller's own comment. 404 if they cannot see it, 403 for
    someone else's, 409 once a moderator removed it, 422 for a filtered word.
    """
    comment = await _get_visible(session, comment_id, user_id)
    if comment.author_id != user_id:
        raise ProblemError(403, "You can only edit your own comments.")
    if comment.removed:
        raise ProblemError(409, "A moderator removed this comment; it cannot be edited.")
    limiter.check(COMMENT_PER_USER, str(user_id))
    _check_body(body, blocked_words)
    await session.execute(
        text("UPDATE comments SET body = :body, edited_at = now() WHERE id = :id"),
        {"body": body, "id": comment_id},
    )
    return await _get_visible(session, comment_id, user_id)


async def delete_comment(session: AsyncSession, user_id: UUID, comment_id: UUID) -> None:
    """Delete a comment (and its replies) for good: its author, or the owner of the track
    it sits on, may. 404 if the caller cannot see it, 403 for anyone else. Open reports on
    the comment and its replies are resolved.
    """
    row = (
        await session.execute(
            # Only constants and a validated alias are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "SELECT c.author_id, t.owner_id FROM comments c JOIN tracks t ON t.id = c.track_id "
                f"WHERE c.id = :id AND {comment_visible('c')} FOR UPDATE OF c"
            ),
            {"id": comment_id, **visibility_params(user_id)},
        )
    ).first()
    if row is None:
        raise _not_found()
    if user_id not in (row.author_id, row.owner_id):
        raise ProblemError(403, "Only the author or the track's owner can delete a comment.")
    await session.execute(
        text(
            "UPDATE reports SET status = 'resolved', resolved_at = now() "
            "WHERE target_type = 'comment' AND status = 'open' AND target_id IN "
            "(SELECT id FROM comments WHERE id = :id OR parent_id = :id)"
        ),
        {"id": comment_id},
    )
    await session.execute(text("DELETE FROM comments WHERE id = :id"), {"id": comment_id})
