"""For you, Because you listened and Popular in your genres (#25, D-021, D-058).

Every shelf leaves out the user's own tracks, tracks they may not see (`track_visible`:
blocked users either way, unpublished, private, removed) and tracks they played in the last
`RECENT_PLAYS` or liked; these filters sit inside each candidate query, so the kNN's
iterative scan cannot be starved by them.

- `for_you`: candidates from the kNN of the taste vector (`user_taste`), the kNN around
  each of the latest liked or completed tracks (anchors, D-061), recent uploads of followed
  users and popular tracks in the onboarding genres (overall without any); one relevance
  each (`watify.domain.recs.blend`, similarity being the higher of taste and nearest
  anchor), then MMR with the two-per-uploader cap. A new user without a taste vector or
  anchors gets the followed and popular candidates only.
- `because_you_listened`: More like this around the user's most recently completed track
  that has an embedding (the answer names it).
- `popular_in_genres`: most played first in the onboarding genres, two per uploader.
"""

from dataclasses import dataclass, field
from typing import Any, Final
from uuid import UUID

import numpy as np
from sqlalchemy import Row, text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.analysis.reads import EMBEDDING_TABLE
from watify.domain.recs import (
    ANCHOR_CANDIDATES,
    ANCHOR_TRACKS,
    FOLLOWED_UPLOADS,
    RECENT_PLAYS,
    Shelf,
    Source,
    blend,
    popularity_scores,
)
from watify.domain.similar import mmr_rerank
from watify.recs.similar import (
    EXCLUDE_CONDITION,
    Vector,
    decode_halfvec,
    knn_sql,
    nearest_candidates,
    rerank,
    run_knn,
    similarity_matrix,
)
from watify.search.service import EFFECTIVE_GENRE, EFFECTIVE_JOINS
from watify.visibility import VIEWER_PARAM, track_visible, visibility_params

# Candidates per source before blending.
FOLLOWED_CANDIDATES: Final = 50
POPULAR_CANDIDATES: Final = 100

TASTE_SQL: Final = knn_sql(
    "SELECT taste AS embedding FROM user_taste "
    "WHERE user_id = :user_id AND model_version = :model_version",
    EXCLUDE_CONDITION,
)


@dataclass(frozen=True)
class RecParams:
    model_version: str
    candidates: int  # taste kNN candidates (SIMILAR_CANDIDATES)
    ef_search: int  # SIMILAR_EF_SEARCH
    lam: float  # MMR lambda (SIMILAR_MMR_LAMBDA)


@dataclass(frozen=True)
class Recommendation:
    track_id: UUID
    sources: tuple[Source, ...]
    score: float  # the blended relevance MMR started from


@dataclass(frozen=True)
class ShelfAnswer:
    shelf: Shelf
    items: list[Recommendation]
    because: UUID | None = None  # because_you_listened: the completed track it is built on


@dataclass
class _Pooled:
    track_id: UUID
    owner_id: UUID
    vector: Vector | None
    sources: set[Source] = field(default_factory=set[Source])
    taste_similarity: float | None = None
    anchor_similarity: float | None = None

    @property
    def similarity(self) -> float | None:
        """The higher of the similarities to the taste vector and to the nearest anchor."""
        known = [x for x in (self.taste_similarity, self.anchor_similarity) if x is not None]
        return max(known) if known else None


_EXCLUDED = text(
    "SELECT track_id FROM listen_events WHERE user_id = :user AND occurred_at >= now() - :recent "
    "UNION SELECT track_id FROM likes WHERE user_id = :user"
)


async def excluded_tracks(session: AsyncSession, user_id: UUID) -> list[UUID]:
    """Tracks the user played in the last `RECENT_PLAYS` or liked."""
    rows = await session.execute(_EXCLUDED, {"user": user_id, "recent": RECENT_PLAYS})
    return list(rows.scalars())


async def onboarding_genres(session: AsyncSession, user_id: UUID) -> list[str]:
    rows = await session.execute(
        text("SELECT genre FROM onboarding_genres WHERE user_id = :user ORDER BY genre"),
        {"user": user_id},
    )
    return list(rows.scalars())


async def set_onboarding_genres(session: AsyncSession, user_id: UUID, genres: list[str]) -> None:
    """Replace the user's onboarding genres (already validated); the caller commits."""
    await session.execute(
        text(
            "DELETE FROM onboarding_genres WHERE user_id = :user "
            "AND genre <> ALL(CAST(:genres AS text[]))"
        ),
        {"user": user_id, "genres": genres},
    )
    await session.execute(
        text(
            "INSERT INTO onboarding_genres (user_id, genre) "
            "SELECT :user, g FROM unnest(CAST(:genres AS text[])) AS g "
            "ON CONFLICT (user_id, genre) DO NOTHING"
        ),
        {"user": user_id, "genres": genres},
    )


async def taste_vector(session: AsyncSession, user_id: UUID, model_version: str) -> Vector | None:
    data = (
        await session.execute(
            text(
                "SELECT halfvec_send(taste) FROM user_taste "
                "WHERE user_id = :user AND model_version = :model_version"
            ),
            {"user": user_id, "model_version": model_version},
        )
    ).scalar_one_or_none()
    return decode_halfvec(bytes(data)) if data is not None else None


_CANDIDATE_COLUMNS: Final = (
    "t.id AS track_id, t.owner_id, halfvec_send(e.embedding) AS vector, "
    "coalesce(s.play_count, 0) AS plays"
)
_EMBEDDING_JOIN: Final = (
    f"LEFT JOIN {EMBEDDING_TABLE} e ON e.track_id = t.id AND e.model_version = :model_version "
)

# Only constants and a validated alias are interpolated; every value is bound.
# nosemgrep: avoid-sqlalchemy-text
_FOLLOWED = text(
    f"SELECT {_CANDIDATE_COLUMNS} FROM follows f "
    "JOIN tracks t ON t.owner_id = f.followee_id "
    "LEFT JOIN track_stats s ON s.track_id = t.id "
    f"{_EMBEDDING_JOIN}"
    "WHERE f.follower_id = :user AND t.status = 'published' "
    "AND t.published_at >= now() - :window "
    f"AND t.id <> ALL(CAST(:exclude AS uuid[])) AND {track_visible('t')} "
    "ORDER BY t.published_at DESC, t.id DESC LIMIT :limit"
)


def _popular_sql(with_genres: bool) -> str:
    """The top `:limit` are picked first, and only they get their embedding: reading and
    encoding a vector for every visible track before the sort cost about 200 ms at 10,000
    tracks. The effective-genre joins are there only when a genre filter needs them."""
    if with_genres:
        joins = EFFECTIVE_JOINS
        genre = f"AND lower({EFFECTIVE_GENRE}) = ANY(CAST(:genres AS text[])) "
    else:
        joins, genre = "LEFT JOIN track_stats s ON s.track_id = t.id ", ""
    order = "p.plays DESC, p.likes DESC, p.published_at DESC, p.track_id DESC"
    return (
        "SELECT p.track_id, p.owner_id, p.plays, halfvec_send(e.embedding) AS vector FROM ("
        "SELECT t.id AS track_id, t.owner_id, t.published_at, "
        "coalesce(s.play_count, 0) AS plays, coalesce(s.like_count, 0) AS likes "
        f"FROM tracks t {joins}"
        "WHERE t.status = 'published' AND t.visibility = 'public' "
        f"AND t.owner_id IS DISTINCT FROM :{VIEWER_PARAM} "
        f"AND t.id <> ALL(CAST(:exclude AS uuid[])) AND {track_visible('t')} {genre}"
        f"ORDER BY {order.replace('p.', '')} LIMIT :limit) p "
        f"LEFT JOIN {EMBEDDING_TABLE} e "
        "ON e.track_id = p.track_id AND e.model_version = :model_version "
        f"ORDER BY {order}"
    )


_POPULAR_SQL: Final = {flag: _popular_sql(flag) for flag in (False, True)}


@dataclass(frozen=True)
class PopularTrack:
    track_id: UUID
    owner_id: UUID
    plays: int
    vector: Vector | None


def _popular(row: Row[Any]) -> PopularTrack:
    vector = decode_halfvec(bytes(row.vector)) if row.vector is not None else None
    return PopularTrack(row.track_id, row.owner_id, int(row.plays), vector)


async def popular_tracks(
    session: AsyncSession,
    user_id: UUID,
    *,
    genres: list[str],
    exclude: list[UUID],
    model_version: str,
    limit: int,
) -> list[PopularTrack]:
    """Most played first (then most liked, newest), in `genres` when any (effective genre,
    case-insensitive), never the user's own, excluded or hidden tracks."""
    params: dict[str, Any] = {
        "exclude": exclude,
        "model_version": model_version,
        "limit": limit,
        **visibility_params(user_id),
    }
    if genres:
        params["genres"] = [genre.lower() for genre in genres]
    rows = (
        await session.execute(
            # Only this module's constant SQL is run; values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(_POPULAR_SQL[bool(genres)]),
            params,
        )
    ).all()
    return [_popular(row) for row in rows]


async def _followed_uploads(
    session: AsyncSession, user_id: UUID, exclude: list[UUID], model_version: str
) -> list[PopularTrack]:
    rows = (
        await session.execute(
            _FOLLOWED,
            {
                "user": user_id,
                "window": FOLLOWED_UPLOADS,
                "exclude": exclude,
                "model_version": model_version,
                "limit": FOLLOWED_CANDIDATES,
                **visibility_params(user_id),
            },
        )
    ).all()
    return [_popular(row) for row in rows]


async def _plays(session: AsyncSession, ids: list[UUID]) -> dict[UUID, int]:
    rows = await session.execute(
        text("SELECT track_id, play_count FROM track_stats WHERE track_id = ANY(:ids)"),
        {"ids": ids},
    )
    return {row.track_id: int(row.play_count) for row in rows}


# Only constants and a validated alias are interpolated; every value is bound.
# nosemgrep: avoid-sqlalchemy-text
_ANCHORS = text(
    f"""
    SELECT a.track_id, halfvec_send(e.embedding) AS vector FROM (
      SELECT x.track_id, max(x.at) AS at FROM (
        SELECT track_id, created_at AS at FROM likes WHERE user_id = :user
        UNION ALL
        SELECT track_id, occurred_at FROM listen_events
         WHERE user_id = :user AND event = 'end' AND reason = 'complete'
        UNION ALL
        SELECT track_id, day::timestamptz FROM listen_daily
         WHERE user_id = :user AND completions > 0
      ) x
      JOIN tracks t ON t.id = x.track_id
      WHERE EXISTS (SELECT 1 FROM {EMBEDDING_TABLE} h
                    WHERE h.track_id = x.track_id AND h.model_version = :model_version)
        AND {track_visible("t")}
      GROUP BY x.track_id
      ORDER BY max(x.at) DESC, x.track_id LIMIT :limit
    ) a
    JOIN {EMBEDDING_TABLE} e ON e.track_id = a.track_id AND e.model_version = :model_version
    ORDER BY a.at DESC, a.track_id
    """
)


async def anchor_tracks(
    session: AsyncSession, user_id: UUID, model_version: str
) -> list[tuple[UUID, Vector]]:
    """The user's latest liked or completed visible tracks with an embedding, newest first."""
    rows = (
        await session.execute(
            _ANCHORS,
            {
                "user": user_id,
                "model_version": model_version,
                "limit": ANCHOR_TRACKS,
                **visibility_params(user_id),
            },
        )
    ).all()
    return [(row.track_id, decode_halfvec(bytes(row.vector))) for row in rows]


def _cosine(a: Vector, b: Vector) -> float:
    norms = float(np.linalg.norm(a) * np.linalg.norm(b))
    return float(a @ b) / norms if norms else 0.0


async def for_you(
    session: AsyncSession, user_id: UUID, params: RecParams, *, limit: int
) -> ShelfAnswer:
    exclude = await excluded_tracks(session, user_id)
    taste = await taste_vector(session, user_id, params.model_version)
    pool: dict[UUID, _Pooled] = {}

    def add(track_id: UUID, owner_id: UUID, vector: Vector | None, source: Source) -> _Pooled:
        entry = pool.setdefault(track_id, _Pooled(track_id, owner_id, vector))
        entry.sources.add(source)
        return entry

    if taste is not None:
        found = await run_knn(
            session,
            TASTE_SQL,
            {
                "user_id": user_id,
                "model_version": params.model_version,
                "candidates": params.candidates,
                "exclude": exclude,
                **visibility_params(user_id),
            },
            ef_search=params.ef_search,
        )
        for c in found:
            add(c.track_id, c.owner_id, c.vector, Source.TASTE).taste_similarity = c.similarity
    anchors = await anchor_tracks(session, user_id, params.model_version)
    # An anchor is never recommended back by another anchor's search.
    around = [*exclude, *(track_id for track_id, _ in anchors)]
    for track_id, _ in anchors:
        for c in await nearest_candidates(
            session,
            track_id,
            user_id,
            model_version=params.model_version,
            candidates=ANCHOR_CANDIDATES,
            ef_search=params.ef_search,
            exclude=around,
        ):
            add(c.track_id, c.owner_id, c.vector, Source.SIMILAR)
    for row in await _followed_uploads(session, user_id, exclude, params.model_version):
        add(row.track_id, row.owner_id, row.vector, Source.FOLLOWED)
    genres = await onboarding_genres(session, user_id)
    for row in await popular_tracks(
        session,
        user_id,
        genres=genres,
        exclude=exclude,
        model_version=params.model_version,
        limit=POPULAR_CANDIDATES,
    ):
        add(row.track_id, row.owner_id, row.vector, Source.POPULAR)
    if not pool:
        return ShelfAnswer(Shelf.FOR_YOU, [])

    entries = list(pool.values())
    if taste is not None:
        for entry in entries:
            if entry.taste_similarity is None and entry.vector is not None:
                entry.taste_similarity = _cosine(taste, entry.vector)
    if anchors:
        with_vector = [e for e in entries if e.vector is not None]
        if with_vector:
            nearest = np.max(
                np.asarray(
                    similarity_matrix(
                        [
                            *(v for _, v in anchors),
                            *(e.vector for e in with_vector if e.vector is not None),
                        ]
                    )
                )[len(anchors) :, : len(anchors)],
                axis=1,
            )
            for entry, value in zip(with_vector, nearest.tolist(), strict=True):
                entry.anchor_similarity = float(value)
    plays = await _plays(session, [e.track_id for e in entries])
    popularity = popularity_scores([plays.get(e.track_id, 0) for e in entries])
    relevance = [
        blend(e.similarity, followed=Source.FOLLOWED in e.sources, popularity=p)
        for e, p in zip(entries, popularity, strict=True)
    ]
    # Best first, so MMR's ties go to the more relevant candidate.
    order = sorted(range(len(entries)), key=lambda i: (-relevance[i], str(entries[i].track_id)))
    entries = [entries[i] for i in order]
    relevance = [relevance[i] for i in order]
    dims = next((e.vector.shape[0] for e in entries if e.vector is not None), 1)
    zero = np.zeros(dims, dtype=np.float32)
    picked = mmr_rerank(
        relevance,
        similarity_matrix([e.vector if e.vector is not None else zero for e in entries]),
        [e.owner_id for e in entries],
        lam=params.lam,
        limit=limit,
    )
    return ShelfAnswer(
        Shelf.FOR_YOU,
        [
            Recommendation(
                entries[i].track_id,
                tuple(s for s in Source if s in entries[i].sources),
                round(relevance[i], 4),
            )
            for i in picked
        ],
    )


# Only constants and a validated alias are interpolated; every value is bound.
# nosemgrep: avoid-sqlalchemy-text
_LAST_COMPLETED = text(
    f"""
    SELECT x.track_id FROM (
      SELECT track_id, max(occurred_at) AS at FROM listen_events
       WHERE user_id = :user AND event = 'end' AND reason = 'complete' GROUP BY track_id
      UNION ALL
      SELECT track_id, max(day)::timestamptz FROM listen_daily
       WHERE user_id = :user AND completions > 0 GROUP BY track_id
    ) x
    JOIN tracks t ON t.id = x.track_id
    WHERE EXISTS (SELECT 1 FROM {EMBEDDING_TABLE} e
                  WHERE e.track_id = x.track_id AND e.model_version = :model_version)
      AND {track_visible("t")}
    ORDER BY x.at DESC, x.track_id LIMIT 1
    """
)


async def because_you_listened(
    session: AsyncSession, user_id: UUID, params: RecParams, *, limit: int
) -> ShelfAnswer:
    because = (
        await session.execute(
            _LAST_COMPLETED,
            {"user": user_id, "model_version": params.model_version, **visibility_params(user_id)},
        )
    ).scalar_one_or_none()
    if because is None:
        return ShelfAnswer(Shelf.BECAUSE_YOU_LISTENED, [])
    exclude = await excluded_tracks(session, user_id)
    nearest = await nearest_candidates(
        session,
        because,
        user_id,
        model_version=params.model_version,
        candidates=params.candidates,
        ef_search=params.ef_search,
        exclude=exclude,
    )
    picked = rerank(nearest, lam=params.lam, limit=limit)
    return ShelfAnswer(
        Shelf.BECAUSE_YOU_LISTENED,
        [Recommendation(c.track_id, (Source.SIMILAR,), round(c.similarity, 4)) for c in picked],
        because=because,
    )


async def popular_in_genres(
    session: AsyncSession, user_id: UUID, params: RecParams, *, limit: int
) -> ShelfAnswer:
    exclude = await excluded_tracks(session, user_id)
    found = await popular_tracks(
        session,
        user_id,
        genres=await onboarding_genres(session, user_id),
        exclude=exclude,
        model_version=params.model_version,
        limit=max(POPULAR_CANDIDATES, limit * 5),
    )
    scores = popularity_scores([p.plays for p in found])
    # Lambda 1: most played first, only the per-uploader cap applies.
    picked = mmr_rerank(
        scores,
        [[0.0] * len(found) for _ in found],
        [p.owner_id for p in found],
        lam=1.0,
        limit=limit,
    )
    return ShelfAnswer(
        Shelf.POPULAR_IN_GENRES,
        [Recommendation(found[i].track_id, (Source.POPULAR,), round(scores[i], 4)) for i in picked],
    )


SHELVES: Final = {
    Shelf.FOR_YOU: for_you,
    Shelf.BECAUSE_YOU_LISTENED: because_you_listened,
    Shelf.POPULAR_IN_GENRES: popular_in_genres,
}


async def recommend(
    session: AsyncSession, user_id: UUID, shelf: Shelf, params: RecParams, *, limit: int
) -> ShelfAnswer:
    """The shelf's tracks for the user, best first (ids only; the caller loads the rows)."""
    return await SHELVES[shelf](session, user_id, params, limit=limit)
