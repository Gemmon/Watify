"""Follows and the new-uploads feed (#20, D-053)."""

from datetime import datetime
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Response
from pydantic import BaseModel, Field

from watify.accounts.deps import CurrentUser, current_user, optional_user
from watify.api.pagination import Page, PageParams, build_page, decode_cursor, page_params
from watify.api.problems import problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Session, Track, track_answers
from watify.follows import service

router = APIRouter(tags=["follows"])

User = Annotated[CurrentUser, Depends(current_user)]
Viewer = Annotated[CurrentUser | None, Depends(optional_user)]
Params = Annotated[PageParams, Depends(page_params)]


class Profile(BaseModel):
    id: UUID
    display_name: str
    followers: int
    following: int
    followed_by_me: bool = Field(description="False when signed out")


@router.get(
    "/users/{user_id}",
    summary="A user's public profile",
    description="Display name, follower and following counts (users the caller may see) and "
    "whether the caller follows them. Uploads are `GET /users/{id}/tracks`, public playlists "
    "`GET /users/{id}/playlists`. 404 for a user the caller may not see. Signed-out callers "
    "allowed.",
    operation_id="getUser",
    responses=problem_responses(404),
)
async def get_user(user_id: UUID, session: Session, viewer: Viewer) -> Profile:
    profile = await service.get_profile(session, user_id, viewer.id if viewer else None)
    return Profile(
        id=profile.id,
        display_name=profile.display_name,
        followers=profile.followers,
        following=profile.following,
        followed_by_me=profile.followed_by_me,
    )


@router.put(
    "/users/{user_id}/follow",
    status_code=204,
    summary="Follow a user",
    description="Idempotent: following a followed user changes nothing. 404 for a user "
    "the caller may not see (unknown, banned, deleted or blocked either way); 422 for "
    "yourself. Blocking a user ends follows between the two.",
    operation_id="followUser",
    responses=problem_responses(401, 404, 422),
)
async def follow_user(user_id: UUID, session: Session, user: User) -> Response:
    await service.follow(session, user.id, user_id)
    await session.commit()
    return Response(status_code=204)


@router.delete(
    "/users/{user_id}/follow",
    status_code=204,
    summary="Unfollow a user",
    description="Idempotent: 204 whether or not the user was followed.",
    operation_id="unfollowUser",
    responses=problem_responses(401),
)
async def unfollow_user(user_id: UUID, session: Session, user: User) -> Response:
    await service.unfollow(session, user.id, user_id)
    await session.commit()
    return Response(status_code=204)


class FollowedUser(BaseModel):
    id: UUID
    display_name: str
    followed_at: datetime


async def _list(
    direction: service.Direction, user_id: UUID, session: Session, viewer: Viewer, params: Params
) -> Page[FollowedUser]:
    viewer_id = viewer.id if viewer else None
    await service.require_visible_user(session, user_id, viewer_id)
    after = decode_cursor(params.cursor, [datetime, UUID]) if params.cursor else None
    rows = await service.list_follows(
        session,
        user_id,
        direction,
        viewer_id,
        limit=params.limit + 1,
        after=(after[0], after[1]) if after else None,
    )
    items = [
        FollowedUser(id=r.user_id, display_name=r.display_name, followed_at=r.followed_at)
        for r in rows
    ]
    return build_page(items, params.limit, key=lambda item: (item.followed_at, item.id))


@router.get(
    "/users/{user_id}/followers",
    summary="A user's followers, newest follow first",
    description="Users the caller blocked or who blocked the caller, and banned or deleted "
    "users, are left out. 404 for a user the caller may not see. Signed-out callers allowed.",
    operation_id="listFollowers",
    responses=problem_responses(400, 404),
)
async def list_followers(
    user_id: UUID, session: Session, viewer: Viewer, params: Params
) -> Page[FollowedUser]:
    return await _list(service.Direction.FOLLOWERS, user_id, session, viewer, params)


@router.get(
    "/users/{user_id}/following",
    summary="The users a user follows, newest follow first",
    description="Same visibility rules as the follower list.",
    operation_id="listFollowing",
    responses=problem_responses(400, 404),
)
async def list_following(
    user_id: UUID, session: Session, viewer: Viewer, params: Params
) -> Page[FollowedUser]:
    return await _list(service.Direction.FOLLOWING, user_id, session, viewer, params)


@router.get(
    "/me/feed",
    summary="New tracks of the users the caller follows, newest first",
    description="Published public tracks only, by `published_at` with keyset pagination. "
    "Tracks of blocked, banned or deleted users and tracks made private or removed are "
    "left out.",
    operation_id="getMyFeed",
    responses=problem_responses(400, 401),
)
async def get_my_feed(
    session: Session, storage: AppStorage, settings: AppSettings, user: User, params: Params
) -> Page[Track]:
    after = decode_cursor(params.cursor, [datetime, UUID]) if params.cursor else None
    rows = await service.feed(
        session, user.id, limit=params.limit + 1, after=(after[0], after[1]) if after else None
    )
    page = build_page(rows, params.limit, key=lambda row: (row.published_at, row.id))
    answers = await track_answers(session, storage, settings, page.items, user.id)
    return Page[Track](items=[answers[row.id] for row in page.items], next_cursor=page.next_cursor)
