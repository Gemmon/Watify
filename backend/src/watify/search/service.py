"""Track and user search on the database (#22, D-020, D-049).

A track matches a query when any of three things holds, each answered by its own index:

1. **Words**: `search_document @@ websearch_to_tsquery(...)` (GIN `tracks_search_document_idx`),
   over title, artist (the uploader's display name), tags and the effective genre and style.
2. **Title typos**: the query is word-similar to the unaccented title (GIN trigram
   `tracks_title_unaccent_trgm_idx`).
3. **Artist typos**: the query is word-similar to the unaccented display name of the track's
   owner (GIN trigram `users_display_name_unaccent_trgm_idx`).

The three id sets are unioned, so a track found twice appears once, and the rest of the query
(visibility, filters, order, page) runs on that candidate set only. Relevance is

    1 (when the words match) + ts_rank(document, query, 32) + 0.5 * best word similarity

so every exact word match ranks above every typo-only match, and ts_rank and similarity
order within each group. `new` orders by `published_at`, `popular` by plays of 30 s or more
(`track_stats.play_count`); both end on the track id, so every order is total and a keyset
cursor (`watify.api.pagination`) is stable.

Filters use the effective value: the uploader's override (`track_overrides`) where set, else
the newest analysis of the active analyzer version. Genre and style match case-insensitively
and exactly (never as a substring); BPM is an inclusive range; the key comes from the analysis
only (there is no key override). Only published public tracks are searched, for everyone,
and `track_visible` removes blocked and banned owners. Browse (#23, D-055) reads the same
effective values: `genre_counts` and `bpm_bucket_counts` below use `_GENRE`, `_STYLE`,
`_BPM` and `_JOINS`.
"""

import re
from dataclasses import dataclass
from datetime import datetime
from enum import StrEnum
from typing import Any, Final
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.analysis.base import TOP_LEVEL_GENRES
from watify.api.pagination import CursorValue
from watify.tracks import service as tracks
from watify.visibility import profile_visible, track_visible, visibility_params

# pg_trgm's default word similarity threshold is 0.6, which a swapped pair of letters
# ("tehcno" for "techno": 3 trigrams of 11) never reaches; 0.25 does, and ranking puts the
# better matches first. It is set for the transaction, not the connection (pooler safe).
TYPO_THRESHOLD: Final = 0.25
USERS_LIMIT: Final = 5

KEY_PATTERN: Final = r"^\s*[A-Ga-g][#b]?(\s+([Mm][Aa][Jj][Oo][Rr]|[Mm][Ii][Nn][Oo][Rr]))?\s*$"
_ENHARMONIC: Final = {
    "c#": "db",
    "d#": "eb",
    "f#": "gb",
    "g#": "ab",
    "a#": "bb",
    "e#": "f",
    "b#": "c",
    "db": "c#",
    "eb": "d#",
    "gb": "f#",
    "ab": "g#",
    "bb": "a#",
    "fb": "e",
    "cb": "b",
}


class Sort(StrEnum):
    RELEVANCE = "relevance"
    NEW = "new"
    POPULAR = "popular"


@dataclass(frozen=True)
class KeyFilter:
    notes: tuple[str, ...]  # lower-case spellings of one pitch class: ("c#", "db")
    scale: str | None  # "major", "minor" or None for either


@dataclass(frozen=True)
class Filters:
    genre: str | None = None
    style: str | None = None
    bpm_min: float | None = None
    bpm_max: float | None = None
    key: KeyFilter | None = None
    owner_id: UUID | None = None  # one uploader's tracks (the profile page)


@dataclass(frozen=True)
class Hit:
    track: tracks.Track
    sort_key: CursorValue


@dataclass(frozen=True)
class UserHit:
    id: UUID
    display_name: str


def parse_key(value: str) -> KeyFilter:
    """`A`, `C#`, `Bb`, or with a scale (`A minor`); sharps and flats match both spellings.

    A flat is a lower-case `b` right after the letter, so `bb` is B flat and `B` is B.
    Raises ValueError for anything else.
    """
    stripped = value.strip()
    match = re.fullmatch(r"([A-Ga-g])([#b]?)(?:\s+(major|minor))?", stripped, re.IGNORECASE)
    if match is None or match.group(2) == "B":
        raise ValueError(f"not a musical key: {value!r}")
    note = match.group(1).lower() + match.group(2)
    spellings = [note]
    if other := _ENHARMONIC.get(note):
        spellings.append(other)
    scale = match.group(3)
    return KeyFilter(notes=tuple(spellings), scale=scale.lower() if scale else None)


# --- SQL ----------------------------------------------------------------------------------

_UQ: Final = "immutable_unaccent(:q)"
_TSQUERY: Final = f"websearch_to_tsquery('simple', {_UQ})"

_CANDIDATES: Final = (
    "WITH candidates AS ("
    f"SELECT w.id FROM tracks w WHERE w.search_document @@ {_TSQUERY} "
    f"UNION SELECT f.id FROM tracks f WHERE {_UQ} <% immutable_unaccent(f.title) "
    "UNION SELECT a.id FROM tracks a WHERE a.owner_id IN ("
    f"SELECT fu.id FROM users fu WHERE {_UQ} <% immutable_unaccent(fu.display_name))"
    ") "
)

_RELEVANCE: Final = (
    f"(CASE WHEN t.search_document @@ {_TSQUERY} THEN 1.0 ELSE 0.0 END"
    f" + ts_rank(t.search_document, {_TSQUERY}, 32)"
    f" + 0.5 * greatest(word_similarity({_UQ}, immutable_unaccent(t.title)),"
    f" word_similarity({_UQ}, immutable_unaccent(u.display_name))))::float8"
)

_GENRE: Final = "coalesce(o.genre, a.top_genre)"
_STYLE: Final = "coalesce(o.style, a.top_style)"
_BPM: Final = "coalesce(o.bpm, a.bpm)"

_JOINS: Final = (
    "JOIN users u ON u.id = t.owner_id "
    "LEFT JOIN track_overrides o ON o.track_id = t.id "
    "LEFT JOIN LATERAL (SELECT ta.bpm, ta.key, ta.scale, ta.top_genre, ta.top_style "
    "FROM track_analysis ta WHERE ta.track_id = t.id AND ta.model_version = :model_version "
    "ORDER BY ta.created_at DESC LIMIT 1) a ON true "
    "LEFT JOIN track_stats s ON s.track_id = t.id "
)
# The effective genre and the joins it needs (`t` is the track; `:model_version` bound),
# for other read paths that filter by genre (For you, #25).
EFFECTIVE_GENRE: Final = _GENRE
EFFECTIVE_JOINS: Final = _JOINS


def effective_sort(sort: Sort, query: str | None) -> Sort:
    """Relevance needs a query; without one the list is newest first."""
    return Sort.NEW if sort is Sort.RELEVANCE and not query else sort


def cursor_types(sort: Sort) -> list[type]:
    """The Python types of a cursor for this sort (the sort key, then the track id)."""
    key_type: type = {Sort.RELEVANCE: float, Sort.NEW: datetime, Sort.POPULAR: int}[sort]
    return [key_type, UUID]


def build_search_sql(
    sort: Sort, *, with_query: bool, filters: Filters, with_cursor: bool
) -> tuple[str, dict[str, Any]]:
    """The tracks query and the bound parameters its filters need.

    Only constants are interpolated into the SQL; every user value is a bound parameter.
    """
    key_expr = {
        Sort.RELEVANCE: _RELEVANCE,
        Sort.NEW: "t.published_at",
        Sort.POPULAR: "coalesce(s.play_count, 0)",
    }[sort]
    conditions = ["t.status = 'published'", "t.visibility = 'public'", track_visible("t")]
    params: dict[str, Any] = {}
    if filters.genre is not None:
        conditions.append(f"lower({_GENRE}) = lower(CAST(:genre AS text))")
        params["genre"] = filters.genre
    if filters.style is not None:
        conditions.append(f"lower({_STYLE}) = lower(CAST(:style AS text))")
        params["style"] = filters.style
    if filters.bpm_min is not None:
        conditions.append(f"{_BPM} >= CAST(:bpm_min AS real)")
        params["bpm_min"] = filters.bpm_min
    if filters.bpm_max is not None:
        conditions.append(f"{_BPM} <= CAST(:bpm_max AS real)")
        params["bpm_max"] = filters.bpm_max
    if filters.owner_id is not None:
        conditions.append("t.owner_id = :owner_id")
        params["owner_id"] = filters.owner_id
    if filters.key is not None:
        names = [f":key_note_{i}" for i in range(len(filters.key.notes))]
        conditions.append(f"lower(a.key) IN ({', '.join(names)})")
        params |= {f"key_note_{i}": note for i, note in enumerate(filters.key.notes)}
        if filters.key.scale is not None:
            conditions.append("a.scale = :key_scale")
            params["key_scale"] = filters.key.scale
    source = "candidates c JOIN tracks t ON t.id = c.id " if with_query else "tracks t "
    inner = (
        f"SELECT {tracks.TRACK_COLUMNS}, {key_expr} AS sort_key FROM {source}{_JOINS}"
        f"WHERE {' AND '.join(conditions)}"
    )
    keyset = "WHERE (r.sort_key, r.id) < (:cursor_key, :cursor_id) " if with_cursor else ""
    sql = (
        (_CANDIDATES if with_query else "")
        + f"SELECT r.* FROM ({inner}) r {keyset}"
        + "ORDER BY r.sort_key DESC, r.id DESC LIMIT :limit"
    )
    return sql, params


def prepare_search(
    *,
    viewer_id: UUID | None,
    query: str | None,
    filters: Filters,
    sort: Sort,
    after: tuple[CursorValue, UUID] | None,
    limit: int,
    model_version: str,
) -> tuple[str, dict[str, Any]]:
    """The tracks query for a search and every parameter it binds."""
    sort = effective_sort(sort, query)
    sql, params = build_search_sql(
        sort, with_query=bool(query), filters=filters, with_cursor=after is not None
    )
    params |= {"model_version": model_version, "limit": limit, **visibility_params(viewer_id)}
    if query:
        params["q"] = query
    if after is not None:
        params |= {"cursor_key": after[0], "cursor_id": after[1]}
    return sql, params


async def search_tracks(
    session: AsyncSession,
    *,
    viewer_id: UUID | None,
    query: str | None,
    filters: Filters,
    sort: Sort,
    after: tuple[CursorValue, UUID] | None,
    limit: int,
    model_version: str,
) -> list[Hit]:
    """`limit` tracks of the page after `after`, best first, with each track's sort key."""
    sql, params = prepare_search(
        viewer_id=viewer_id,
        query=query,
        filters=filters,
        sort=sort,
        after=after,
        limit=limit,
        model_version=model_version,
    )
    if query:
        await _set_typo_threshold(session)
    rows = (
        await session.execute(
            # Only constants and fixed fragments are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(sql),
            params,
        )
    ).all()
    return [Hit(track=tracks.track_from_row(row), sort_key=row.sort_key) for row in rows]


async def search_users(
    session: AsyncSession, *, viewer_id: UUID | None, query: str, limit: int = USERS_LIMIT
) -> list[UserHit]:
    """Users whose display name is word-similar to the query, best match first."""
    await _set_typo_threshold(session)
    rows = (
        await session.execute(
            # Only constants and a validated alias are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "SELECT u.id, u.display_name FROM users u "
                f"WHERE {_UQ} <% immutable_unaccent(u.display_name) AND {profile_visible('u')} "
                f"ORDER BY word_similarity({_UQ}, immutable_unaccent(u.display_name)) DESC, "
                "u.display_name, u.id LIMIT :limit"
            ),
            {"q": query, "limit": limit, **visibility_params(viewer_id)},
        )
    ).all()
    return [UserHit(id=row.id, display_name=row.display_name) for row in rows]


async def _set_typo_threshold(session: AsyncSession) -> None:
    await session.execute(
        text("SELECT set_config('pg_trgm.word_similarity_threshold', :value, true)"),
        {"value": str(TYPO_THRESHOLD)},
    )


# --- browse (#23, D-055) ------------------------------------------------------------------

# BPM buckets for the browse page (plan.md § 8): (label, lowest, highest), both inclusive. BPM
# has one decimal (the analyzer rounds, overrides are rounded on write), so 99.9 and 100 meet.
BPM_BUCKETS: Final[tuple[tuple[str, float | None, float | None], ...]] = (
    ("Under 80", None, 79.9),
    ("80-99", 80.0, 99.9),
    ("100-119", 100.0, 119.9),
    ("120-139", 120.0, 139.9),
    ("140-159", 140.0, 159.9),
    ("160+", 160.0, None),
)


@dataclass(frozen=True)
class StyleCount:
    style: str
    track_count: int


@dataclass(frozen=True)
class GenreCount:
    genre: str
    track_count: int
    styles: list[StyleCount]


@dataclass(frozen=True)
class BucketCount:
    label: str
    bpm_min: float | None
    bpm_max: float | None
    track_count: int


async def genre_counts(session: AsyncSession, model_version: str) -> list[GenreCount]:
    """All 15 top-level genres in taxonomy order, each with its styles (most tracks first).

    Counts are of published public tracks of active owners (the same for every viewer, so the
    answer can be cached), by effective genre and style. A genre or style is matched
    case-insensitively; values outside the 15 genres are not listed.
    """
    rows = (
        await session.execute(
            # Only constants and a validated alias are interpolated; user values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {_GENRE} AS genre, {_STYLE} AS style, count(*) AS n "
                f"FROM tracks t {_JOINS}"
                f"WHERE t.status = 'published' AND t.visibility = 'public' "
                f"AND {track_visible('t')} AND {_GENRE} IS NOT NULL "
                "GROUP BY 1, 2"
            ),
            {"model_version": model_version, **visibility_params(None)},
        )
    ).all()
    canonical = {genre.lower(): genre for genre in TOP_LEVEL_GENRES}
    totals: dict[str, int] = dict.fromkeys(TOP_LEVEL_GENRES, 0)
    styles: dict[str, dict[str, int]] = {genre: {} for genre in TOP_LEVEL_GENRES}
    spelling: dict[tuple[str, str], str] = {}
    for row in rows:
        genre = canonical.get(row.genre.lower())
        if genre is None:
            continue
        totals[genre] += row.n
        if row.style is not None:
            shown = spelling.setdefault((genre, row.style.lower()), row.style)
            styles[genre][shown] = styles[genre].get(shown, 0) + row.n
    return [
        GenreCount(
            genre=genre,
            track_count=totals[genre],
            styles=[
                StyleCount(style, count)
                for style, count in sorted(styles[genre].items(), key=lambda s: (-s[1], s[0]))
            ],
        )
        for genre in TOP_LEVEL_GENRES
    ]


async def bpm_bucket_counts(
    session: AsyncSession,
    *,
    viewer_id: UUID | None,
    genre: str | None,
    style: str | None,
    model_version: str,
) -> list[BucketCount]:
    """Visible tracks per BPM bucket by effective BPM, optionally within a genre and style."""
    conditions = ["t.status = 'published'", "t.visibility = 'public'", track_visible("t")]
    params: dict[str, Any] = {"model_version": model_version, **visibility_params(viewer_id)}
    if genre is not None:
        conditions.append(f"lower({_GENRE}) = lower(CAST(:genre AS text))")
        params["genre"] = genre
    if style is not None:
        conditions.append(f"lower({_STYLE}) = lower(CAST(:style AS text))")
        params["style"] = style
    columns: list[str] = []
    for i, (_, low, high) in enumerate(BPM_BUCKETS):
        bounds = [f"{_BPM} >= CAST({low} AS real)"] if low is not None else []
        if high is not None:
            bounds.append(f"{_BPM} <= CAST({high} AS real)")
        columns.append(f"count(*) FILTER (WHERE {' AND '.join(bounds)}) AS b{i}")
    row = (
        await session.execute(
            # Only constants (bucket bounds, fixed fragments) are interpolated; user values
            # are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                f"SELECT {', '.join(columns)} FROM tracks t {_JOINS}"
                f"WHERE {' AND '.join(conditions)}"
            ),
            params,
        )
    ).one()
    return [
        BucketCount(label, low, high, int(row[i]))
        for i, (label, low, high) in enumerate(BPM_BUCKETS)
    ]
