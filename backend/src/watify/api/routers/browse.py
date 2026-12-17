"""Genre and BPM browse (#23, D-020, D-055): the genre tree, BPM buckets and filtered tracks.

All three read the effective genre, style and BPM (the uploader's correction, else the
analysis) through `watify.search.service`, the code search filters with.
"""

import time
from enum import StrEnum
from typing import Annotated, Final
from uuid import UUID

from fastapi import APIRouter, Depends, Query, Request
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
from watify.follows.service import require_visible_user
from watify.search import service
from watify.search.service import Sort

router = APIRouter(tags=["browse"])

# The genre tree is the same for every viewer, so it is kept in the API process for this long;
# a correction made through this process clears it at once.
GENRES_CACHE_SECONDS: Final = 60.0


class BrowseSort(StrEnum):
    NEW = "new"
    POPULAR = "popular"


class StyleCount(BaseModel):
    style: str
    track_count: int


class GenreCount(BaseModel):
    genre: str
    track_count: int
    styles: list[StyleCount] = Field(description="Styles with at least one track, most first")


class Genres(BaseModel):
    genres: list[GenreCount] = Field(description="The 15 top-level genres, in taxonomy order")


class BpmBucket(BaseModel):
    label: str
    bpm_min: float | None = Field(description="Pass as `bpm_min` to list the bucket; null if open")
    bpm_max: float | None = Field(description="Pass as `bpm_max` to list the bucket; null if open")
    track_count: int


class BpmBuckets(BaseModel):
    buckets: list[BpmBucket]


@router.get(
    "/genres",
    summary="The 15 top-level genres with their styles and track counts",
    description="Counts are of published public tracks by effective genre and style (the "
    "uploader's correction, else the analysis). Cached for a minute; the same for everyone.",
    operation_id="listGenres",
)
async def list_genres(request: Request, session: Session, settings: AppSettings) -> Genres:
    version = settings.active_analyzer_version
    cached = request.app.state.genres_cache
    if cached is not None and cached[0] > time.monotonic() and cached[1] == version:
        genres: list[service.GenreCount] = cached[2]
    else:
        genres = await service.genre_counts(session, version)
        request.app.state.genres_cache = (time.monotonic() + GENRES_CACHE_SECONDS, version, genres)
    return Genres(
        genres=[
            GenreCount(
                genre=g.genre,
                track_count=g.track_count,
                styles=[StyleCount(style=s.style, track_count=s.track_count) for s in g.styles],
            )
            for g in genres
        ]
    )


GenreParam = Annotated[
    str | None, Query(max_length=100, description="Exact genre, case-insensitive")
]
StyleParam = Annotated[
    str | None, Query(max_length=100, description="Exact style, case-insensitive")
]


@router.get(
    "/bpm-buckets",
    summary="Track counts per BPM bucket",
    description="Under 80, 80-99, 100-119, 120-139, 140-159 and 160+ by effective BPM, "
    "optionally within a genre and style. Counts what the caller may see. List a bucket with "
    "`GET /tracks?bpm_min=&bpm_max=` using its bounds. A track with the octave flag is "
    "counted at its stored BPM only; clients show the half or double value next to it.",
    operation_id="listBpmBuckets",
    responses=problem_responses(401),
)
async def list_bpm_buckets(
    session: Session,
    settings: AppSettings,
    viewer: Annotated[CurrentUser | None, Depends(optional_user)],
    genre: GenreParam = None,
    style: StyleParam = None,
) -> BpmBuckets:
    counts = await service.bpm_bucket_counts(
        session,
        viewer_id=viewer.id if viewer else None,
        genre=genre,
        style=style,
        model_version=settings.active_analyzer_version,
    )
    return BpmBuckets(
        buckets=[
            BpmBucket(
                label=c.label, bpm_min=c.bpm_min, bpm_max=c.bpm_max, track_count=c.track_count
            )
            for c in counts
        ]
    )


@router.get(
    "/tracks",
    summary="Published tracks by genre, style and BPM range",
    description="The filtered list without a text query: exact genre and style, inclusive "
    "BPM range, all on the effective values (the uploader's correction, else the analysis). "
    "Only published public tracks, never those of users the caller blocked or who blocked "
    "the caller. Sorts: `new` (published, newest first) or `popular` (plays of 30 s or more).",
    operation_id="listTracks",
    responses=problem_responses(400, 401, 422),
)
async def list_tracks(
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    viewer: Annotated[CurrentUser | None, Depends(optional_user)],
    params: Annotated[PageParams, Depends(page_params)],
    genre: GenreParam = None,
    style: StyleParam = None,
    bpm_min: Annotated[
        float | None, Query(ge=1, le=400, description="Lowest BPM, inclusive")
    ] = None,
    bpm_max: Annotated[
        float | None, Query(ge=1, le=400, description="Highest BPM, inclusive")
    ] = None,
    sort: Annotated[BrowseSort, Query(description="Order of the tracks")] = BrowseSort.NEW,
) -> Page[Track]:
    if bpm_min is not None and bpm_max is not None and bpm_min > bpm_max:
        raise ProblemError(422, "bpm_min must not be greater than bpm_max.")
    order = Sort(sort.value)
    after: tuple[CursorValue, UUID] | None = None
    if params.cursor:
        key_value, track_id = decode_cursor(params.cursor, service.cursor_types(order))
        after = (key_value, track_id)
    viewer_id = viewer.id if viewer else None
    hits = await service.search_tracks(
        session,
        viewer_id=viewer_id,
        query=None,
        filters=service.Filters(genre=genre, style=style, bpm_min=bpm_min, bpm_max=bpm_max),
        sort=order,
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
    return Page[Track](items=items, next_cursor=next_cursor)


@router.get(
    "/users/{user_id}/tracks",
    summary="A user's published tracks, newest first or most played first",
    description="The uploads on a profile page: published public tracks of one user, as in "
    "`GET /tracks`. 404 for a user the caller may not see. Signed-out callers allowed.",
    operation_id="listUserTracks",
    responses=problem_responses(400, 404),
)
async def list_user_tracks(
    user_id: UUID,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    viewer: Annotated[CurrentUser | None, Depends(optional_user)],
    params: Annotated[PageParams, Depends(page_params)],
    sort: Annotated[BrowseSort, Query(description="Order of the tracks")] = BrowseSort.NEW,
) -> Page[Track]:
    viewer_id = viewer.id if viewer else None
    await require_visible_user(session, user_id, viewer_id)
    order = Sort(sort.value)
    after: tuple[CursorValue, UUID] | None = None
    if params.cursor:
        key_value, track_id = decode_cursor(params.cursor, service.cursor_types(order))
        after = (key_value, track_id)
    hits = await service.search_tracks(
        session,
        viewer_id=viewer_id,
        query=None,
        filters=service.Filters(owner_id=user_id),
        sort=order,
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
    return Page[Track](items=items, next_cursor=next_cursor)
