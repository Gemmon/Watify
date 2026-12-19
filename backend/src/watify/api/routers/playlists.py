"""Playlists (#19, D-052).

Anyone may read a public playlist; an unlisted one opens for anyone with its link but is
listed nowhere (D-087); a private one is the owner's alone. Creating and changing
playlists needs accepted terms (D-009). Reports and blocks apply as for other content
(`watify.visibility`, D-029).
"""

from collections.abc import Sequence
from datetime import datetime
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Response
from pydantic import BaseModel, ConfigDict, Field, StringConstraints

from watify.accounts.deps import CurrentUser, current_user, optional_user, require_current_terms
from watify.api.pagination import Page, PageParams, build_page, decode_cursor, page_params
from watify.api.problems import problem_responses
from watify.api.routers.tracks import (
    MEDIA_URL_SECONDS,
    AppSettings,
    AppStorage,
    Session,
    Track,
    track_answers,
)
from watify.domain.playlists import PlaylistVisibility
from watify.playlists import service
from watify.storage import Storage

router = APIRouter(tags=["playlists"])

# Terms accepted: creating and changing playlists is posting (D-009).
Poster = Annotated[CurrentUser, Depends(require_current_terms)]
User = Annotated[CurrentUser, Depends(current_user)]
Viewer = Annotated[CurrentUser | None, Depends(optional_user)]
Title = Annotated[
    str, StringConstraints(strip_whitespace=True, min_length=1, max_length=service.MAX_TITLE)
]


class PlaylistCoverTrack(BaseModel):
    """One track on a playlist's cover. The URLs are presigned, and null when the track has no
    picture: clients then draw the art they generate from the track's id."""

    track_id: UUID
    cover_512_url: str | None = None
    cover_256_url: str | None = None
    cover_version: str | None = Field(
        default=None, description="As in a track's `media`: clients cache covers by it"
    )


class Playlist(BaseModel):
    id: UUID
    owner_id: UUID
    title: str
    visibility: PlaylistVisibility
    removed: bool = Field(
        description="A moderator removed it; only the owner still sees it, and cannot change it"
    )
    track_count: int = Field(description="Entries stored, including tracks the caller cannot see")
    covers: list[PlaylistCoverTrack] = Field(
        default_factory=list[PlaylistCoverTrack],
        max_length=service.COVER_TRACKS,
        description="The first three tracks the caller may see, in order, for the playlist's "
        "cover; fewer when the playlist has fewer",
    )
    created_at: datetime
    updated_at: datetime


class PlaylistEntry(BaseModel):
    position: int = Field(description="Stored position, 0-based; pass it to remove an entry")
    added_at: datetime
    track: Track


class PlaylistCreate(BaseModel):
    title: Title
    visibility: PlaylistVisibility = PlaylistVisibility.PUBLIC


class PlaylistUpdate(BaseModel):
    title: Title | None = None
    visibility: PlaylistVisibility | None = None


class AddTrack(BaseModel):
    track_id: UUID


class Added(BaseModel):
    position: int


class Reorder(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    from_: int = Field(alias="from", ge=0, description="Position of the entry to move")
    to: int = Field(ge=0, description="Position it takes; entries between shift by one")


async def _answers(
    session: Session,
    storage: Storage,
    playlists: Sequence[service.Playlist],
    viewer_id: UUID | None,
) -> list[Playlist]:
    """Already-authorized playlists with their covers, which take one query for all of them."""
    covers = await service.cover_tracks(session, [item.id for item in playlists], viewer_id)

    def url(key: str | None) -> str | None:
        return storage.presign_get(key, expires=MEDIA_URL_SECONDS) if key else None

    return [
        Playlist(
            id=playlist.id,
            owner_id=playlist.owner_id,
            title=playlist.title,
            visibility=playlist.visibility,
            removed=playlist.removed,
            track_count=playlist.track_count,
            covers=[
                PlaylistCoverTrack(
                    track_id=cover.track_id,
                    cover_512_url=url(cover.key_512),
                    cover_256_url=url(cover.key_256),
                    cover_version=cover.version,
                )
                for cover in covers.get(playlist.id, [])
            ],
            created_at=playlist.created_at,
            updated_at=playlist.updated_at,
        )
        for playlist in playlists
    ]


async def _answer(
    session: Session, storage: Storage, playlist: service.Playlist, viewer_id: UUID | None
) -> Playlist:
    return (await _answers(session, storage, [playlist], viewer_id))[0]


@router.post(
    "/playlists",
    status_code=201,
    summary="Create a playlist",
    description="Public unless `visibility` says `unlisted` or `private`. Needs accepted terms.",
    operation_id="createPlaylist",
    responses=problem_responses(401, 403, 422),
)
async def create_playlist(
    body: PlaylistCreate, session: Session, storage: AppStorage, user: Poster
) -> Playlist:
    playlist = await service.create(session, user.id, body.title, body.visibility)
    answer = await _answer(session, storage, playlist, user.id)
    await session.commit()
    return answer


async def _page(
    session: Session,
    storage: Storage,
    owner_id: UUID,
    viewer_id: UUID | None,
    params: PageParams,
) -> Page[Playlist]:
    after = decode_cursor(params.cursor, [datetime, UUID]) if params.cursor else None
    rows = await service.list_owned(
        session,
        owner_id,
        viewer_id,
        limit=params.limit + 1,
        after=(after[0], after[1]) if after else None,
    )
    page = build_page(rows, params.limit, key=lambda row: (row.created_at, row.id))
    return Page(
        items=await _answers(session, storage, page.items, viewer_id),
        next_cursor=page.next_cursor,
    )


@router.get(
    "/me/playlists",
    summary="The caller's playlists, newest first",
    operation_id="listMyPlaylists",
    responses=problem_responses(400, 401),
)
async def list_my_playlists(
    session: Session,
    storage: AppStorage,
    user: User,
    params: Annotated[PageParams, Depends(page_params)],
) -> Page[Playlist]:
    return await _page(session, storage, user.id, user.id, params)


@router.get(
    "/users/{user_id}/playlists",
    summary="A user's public playlists, newest first",
    description="Unlisted and private ones only for the user themself. Empty for a user "
    "the caller cannot see (blocked either way, banned).",
    operation_id="listUserPlaylists",
    responses=problem_responses(400),
)
async def list_user_playlists(
    user_id: UUID,
    session: Session,
    storage: AppStorage,
    viewer: Viewer,
    params: Annotated[PageParams, Depends(page_params)],
) -> Page[Playlist]:
    return await _page(session, storage, user_id, viewer.id if viewer else None, params)


@router.get(
    "/playlists/{playlist_id}",
    summary="Read a playlist",
    description="An unlisted playlist opens for anyone with its id. 404 for a private playlist "
    "of someone else, a removed one, and when either side blocked the other.",
    operation_id="getPlaylist",
    responses=problem_responses(404),
)
async def get_playlist(
    playlist_id: UUID, session: Session, storage: AppStorage, viewer: Viewer
) -> Playlist:
    viewer_id = viewer.id if viewer else None
    playlist = await service.visible(session, playlist_id, viewer_id)
    return await _answer(session, storage, playlist, viewer_id)


@router.get(
    "/playlists/{playlist_id}/tracks",
    summary="A playlist's tracks in order",
    description="Tracks the caller may not see (unpublished, private, blocked) are left out, "
    "so `position` can skip numbers.",
    operation_id="listPlaylistTracks",
    responses=problem_responses(400, 404),
)
async def list_playlist_tracks(
    playlist_id: UUID,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    viewer: Viewer,
    params: Annotated[PageParams, Depends(page_params)],
) -> Page[PlaylistEntry]:
    viewer_id = viewer.id if viewer else None
    await service.visible(session, playlist_id, viewer_id)
    after = decode_cursor(params.cursor, [int]) if params.cursor else None
    rows = await service.list_entries(
        session,
        playlist_id,
        viewer_id,
        limit=params.limit + 1,
        after=after[0] if after else None,
    )
    page = build_page(rows, params.limit, key=lambda row: (row.position,))
    answers = await track_answers(
        session, storage, settings, (row.track for row in page.items), viewer_id
    )
    items = [
        PlaylistEntry(
            position=row.position,
            added_at=row.added_at,
            track=answers[row.track.id],
        )
        for row in page.items
    ]
    return Page(items=items, next_cursor=page.next_cursor)


@router.patch(
    "/playlists/{playlist_id}",
    summary="Rename a playlist or change its visibility",
    description="Owner only; 404 for anyone else, 403 once a moderator removed it.",
    operation_id="updatePlaylist",
    responses=problem_responses(401, 403, 404, 422),
)
async def update_playlist(
    playlist_id: UUID,
    body: PlaylistUpdate,
    session: Session,
    storage: AppStorage,
    user: Poster,
) -> Playlist:
    playlist = await service.update(
        session, playlist_id, user.id, title=body.title, visibility=body.visibility
    )
    answer = await _answer(session, storage, playlist, user.id)
    await session.commit()
    return answer


@router.delete(
    "/playlists/{playlist_id}",
    status_code=204,
    summary="Delete a playlist",
    description="Owner only. A playlist a moderator removed cannot be deleted (403).",
    operation_id="deletePlaylist",
    responses=problem_responses(401, 403, 404),
)
async def delete_playlist(playlist_id: UUID, session: Session, user: User) -> Response:
    await service.delete(session, playlist_id, user.id)
    await session.commit()
    return Response(status_code=204)


@router.post(
    "/playlists/{playlist_id}/tracks",
    status_code=201,
    summary="Add a track at the end",
    description="The track must be visible to the caller. The same track may be added "
    "again. At most 500 tracks (409).",
    operation_id="addPlaylistTrack",
    responses=problem_responses(401, 403, 404, 409, 422),
)
async def add_playlist_track(
    playlist_id: UUID, body: AddTrack, session: Session, user: Poster
) -> Added:
    position = await service.add_track(session, playlist_id, user.id, body.track_id)
    await session.commit()
    return Added(position=position)


@router.delete(
    "/playlists/{playlist_id}/tracks/{position}",
    status_code=204,
    summary="Remove the entry at a position",
    description="Later entries move up by one, so positions stay contiguous.",
    operation_id="removePlaylistTrack",
    responses=problem_responses(401, 403, 404),
)
async def remove_playlist_track(
    playlist_id: UUID, position: int, session: Session, user: User
) -> Response:
    await service.remove_position(session, playlist_id, user.id, position)
    await session.commit()
    return Response(status_code=204)


@router.post(
    "/playlists/{playlist_id}/reorder",
    status_code=204,
    summary="Move an entry to another position",
    description="One transaction; positions stay contiguous. 422 for a position outside "
    "the playlist.",
    operation_id="reorderPlaylist",
    responses=problem_responses(401, 403, 404, 422),
)
async def reorder_playlist(
    playlist_id: UUID, body: Reorder, session: Session, user: Poster
) -> Response:
    await service.reorder(session, playlist_id, user.id, body.from_, body.to)
    await session.commit()
    return Response(status_code=204)
