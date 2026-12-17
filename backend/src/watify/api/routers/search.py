"""Search with typo tolerance and filters (#22, D-020, D-049)."""

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, Field

from watify.accounts.deps import CurrentUser, optional_user
from watify.api.pagination import (
    CursorValue,
    Page,
    PageParams,
    decode_cursor,
    encode_cursor,
    page_params,
)
from watify.api.problems import ProblemError, problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Session, Track, track_answers
from watify.search import service
from watify.search.service import Sort

router = APIRouter(tags=["search"])

MAX_QUERY_LENGTH = 200


class SearchUser(BaseModel):
    id: UUID
    display_name: str


class SearchResults(BaseModel):
    tracks: Page[Track]
    users: list[SearchUser] = Field(
        description="Users whose display name matches `q`, best first (at most 5). Only on "
        "the first page of a search with `q`; empty on later pages and without `q`"
    )


@router.get(
    "/search",
    summary="Search tracks and users, with typo tolerance and filters",
    description="`q` matches title, artist, tags, genre and style, and tolerates typos "
    "(`tehcno` finds `techno`). The filters are exact on the effective value: the uploader's "
    "correction where there is one, else the analysis. Without `q`, the tracks are the "
    "filtered list, newest first. Only published public tracks are returned, and never those "
    "of users the caller blocked or who blocked the caller. Sorts: `relevance` (exact word "
    "matches before typo matches), `new`, `popular` (plays of 30 s or more).",
    operation_id="search",
    responses=problem_responses(400, 401, 422),
)
async def search(
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    viewer: Annotated[CurrentUser | None, Depends(optional_user)],
    params: Annotated[PageParams, Depends(page_params)],
    q: Annotated[
        str | None,
        Query(max_length=MAX_QUERY_LENGTH, description="Words to search for; typos are fine"),
    ] = None,
    genre: Annotated[
        str | None,
        Query(max_length=100, description="Exact genre, case-insensitive (`Electronic`)"),
    ] = None,
    style: Annotated[
        str | None,
        Query(max_length=100, description="Exact style, case-insensitive (`Techno`)"),
    ] = None,
    bpm_min: Annotated[
        float | None, Query(ge=1, le=400, description="Lowest BPM, inclusive")
    ] = None,
    bpm_max: Annotated[
        float | None, Query(ge=1, le=400, description="Highest BPM, inclusive")
    ] = None,
    key: Annotated[
        str | None,
        Query(
            max_length=20,
            pattern=service.KEY_PATTERN,
            description="Musical key from the analysis: `A`, `C#`, `Bb`, or with a scale "
            "(`A minor`); a sharp also matches its flat",
        ),
    ] = None,
    sort: Annotated[Sort, Query(description="Order of the tracks")] = Sort.RELEVANCE,
) -> SearchResults:
    if bpm_min is not None and bpm_max is not None and bpm_min > bpm_max:
        raise ProblemError(422, "bpm_min must not be greater than bpm_max.")
    query = (q or "").strip() or None
    sort = service.effective_sort(sort, query)
    after: tuple[CursorValue, UUID] | None = None
    if params.cursor:
        key_value, track_id = decode_cursor(params.cursor, service.cursor_types(sort))
        after = (key_value, track_id)
    viewer_id = viewer.id if viewer else None
    hits = await service.search_tracks(
        session,
        viewer_id=viewer_id,
        query=query,
        filters=service.Filters(
            genre=genre,
            style=style,
            bpm_min=bpm_min,
            bpm_max=bpm_max,
            key=service.parse_key(key) if key else None,
        ),
        sort=sort,
        after=after,
        limit=params.limit + 1,
        model_version=settings.active_analyzer_version,
    )
    page_hits = hits[: params.limit]
    answers = await track_answers(
        session, storage, settings, (hit.track for hit in page_hits), viewer_id
    )
    items = [answers[hit.track.id] for hit in page_hits]
    next_cursor = (
        encode_cursor((page_hits[-1].sort_key, page_hits[-1].track.id))
        if len(hits) > params.limit
        else None
    )
    users: list[SearchUser] = []
    if query and not params.cursor:
        users = [
            SearchUser(id=user.id, display_name=user.display_name)
            for user in await service.search_users(session, viewer_id=viewer_id, query=query)
        ]
    return SearchResults(tracks=Page[Track](items=items, next_cursor=next_cursor), users=users)
