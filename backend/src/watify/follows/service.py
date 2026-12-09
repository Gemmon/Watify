"""Follow, unfollow, follower lists and the feed (#20, D-053).

Each function runs in the caller's session; the caller commits. Blocking ends follows in
both directions (`moderation.reports.block_user`), and every read here still applies the
visibility conditions, so a follow that survives (for example a banned followee) never
shows in a list or the feed.
"""

from dataclasses import dataclass
from datetime import datetime
from enum import StrEnum
from typing import Any
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.api.problems import ProblemError
from watify.tracks import service as tracks
from watify.visibility import profile_visible, track_visible, visibility_params


class Direction(StrEnum):
    FOLLOWERS = "followers"
    FOLLOWING = "following"


async def require_visible_user(
    session: AsyncSession, user_id: UUID, viewer_id: UUID | None
) -> None:
    """404 unless the profile of `user_id` is visible to the viewer (unknown, banned,
    deleted and blocked users look the same)."""
    found = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(f"SELECT 1 FROM users u WHERE u.id = :id AND {profile_visible('u')}"),
            {"id": user_id, **visibility_params(viewer_id)},
        )
    ).first()
    if found is None:
        raise ProblemError(404, "User not found.")


@dataclass(frozen=True)
class Profile:
    id: UUID
    display_name: str
    followers: int
    following: int
    followed_by_me: bool


async def get_profile(session: AsyncSession, user_id: UUID, viewer_id: UUID | None) -> Profile:
    """The public profile of a visible user; 404 like any hidden user."""
    await require_visible_user(session, user_id, viewer_id)
    row = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "SELECT u.id, u.display_name, "
                "(SELECT count(*) FROM follows f JOIN users fu ON fu.id = f.follower_id "
                f"WHERE f.followee_id = u.id AND {profile_visible('fu')}) AS followers, "
                "(SELECT count(*) FROM follows f JOIN users fu ON fu.id = f.followee_id "
                f"WHERE f.follower_id = u.id AND {profile_visible('fu')}) AS following, "
                "EXISTS (SELECT 1 FROM follows f WHERE f.followee_id = u.id "
                "AND f.follower_id = :visibility_viewer_id) AS followed_by_me "
                "FROM users u WHERE u.id = :id"
            ),
            {"id": user_id, **visibility_params(viewer_id)},
        )
    ).one()
    return Profile(row.id, row.display_name, row.followers, row.following, row.followed_by_me)


async def follow(session: AsyncSession, follower_id: UUID, followee_id: UUID) -> None:
    """Follow a visible user; following twice changes nothing."""
    if follower_id == followee_id:
        raise ProblemError(422, "You cannot follow yourself.")
    await require_visible_user(session, followee_id, follower_id)
    await session.execute(
        text(
            "INSERT INTO follows (follower_id, followee_id) VALUES (:follower, :followee) "
            "ON CONFLICT (follower_id, followee_id) DO NOTHING"
        ),
        {"follower": follower_id, "followee": followee_id},
    )


async def unfollow(session: AsyncSession, follower_id: UUID, followee_id: UUID) -> None:
    """Stop following; never fails for a missing follow, and works on a user gone from view."""
    await session.execute(
        text("DELETE FROM follows WHERE follower_id = :follower AND followee_id = :followee"),
        {"follower": follower_id, "followee": followee_id},
    )


@dataclass(frozen=True)
class FollowEntry:
    user_id: UUID
    display_name: str
    followed_at: datetime


async def list_follows(
    session: AsyncSession,
    user_id: UUID,
    direction: Direction,
    viewer_id: UUID | None,
    *,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[FollowEntry]:
    """Followers of the user, or the users they follow, newest follow first; only users
    the viewer may see; `limit` rows."""
    if direction is Direction.FOLLOWERS:
        subject, other = "f.followee_id", "f.follower_id"
    else:
        subject, other = "f.follower_id", "f.followee_id"
    keyset = f"AND (f.created_at, {other}) < (:after_at, :after_id)" if after else ""
    params: dict[str, Any] = {"user": user_id, "limit": limit, **visibility_params(viewer_id)}
    if after:
        params |= {"after_at": after[0], "after_id": after[1]}
    rows = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "SELECT u.id, u.display_name, f.created_at FROM follows f "
                f"JOIN users u ON u.id = {other} "
                f"WHERE {subject} = :user AND {profile_visible('u')} {keyset} "
                f"ORDER BY f.created_at DESC, {other} DESC LIMIT :limit"
            ),
            params,
        )
    ).all()
    return [FollowEntry(r.id, r.display_name, r.created_at) for r in rows]


async def feed(
    session: AsyncSession,
    user_id: UUID,
    *,
    limit: int,
    after: tuple[datetime, UUID] | None,
) -> list[tracks.Track]:
    """Published tracks of the users `user_id` follows, newest first; `limit` rows."""
    keyset = "AND (t.published_at, t.id) < (:after_at, :after_id)" if after else ""
    params: dict[str, Any] = {"user": user_id, "limit": limit, **visibility_params(user_id)}
    if after:
        params |= {"after_at": after[0], "after_id": after[1]}
    rows = (
        await session.execute(
            # Only constants and fixed code choices are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {tracks.TRACK_COLUMNS} FROM follows f "
                "JOIN tracks t ON t.owner_id = f.followee_id "
                "WHERE f.follower_id = :user AND t.status = 'published' "
                f"AND t.published_at IS NOT NULL AND {track_visible('t')} {keyset} "
                "ORDER BY t.published_at DESC, t.id DESC LIMIT :limit"
            ),
            params,
        )
    ).all()
    return [tracks.track_from_row(row) for row in rows]
