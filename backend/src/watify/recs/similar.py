"""More like this on the database (#24, D-021, D-050).

1. kNN: the `candidates` nearest embeddings (cosine) of the track's active-version
   embedding, through the HNSW index, with every filter inside the same scan: the active
   model version, not the track itself, not the caller's own tracks, and `track_visible`
   (published, public, owner active, no block either way). `hnsw.iterative_scan =
   relaxed_order` lets the index scan go on past `hnsw.ef_search` rows until enough rows
   pass the filters, so filtered-out neighbours cannot starve the answer (pgvector 0.8+;
   CI's `pgvector/pgvector:pg18` image and Neon ship it). `plan_cache_mode =
   force_custom_plan` plans every execution afresh, so a cached plan never carries over.
2. The candidates come back with their vectors (`halfvec_send`, 2 bytes a dimension);
   numpy turns them into pairwise cosine similarities.
3. `watify.domain.similar.mmr_rerank` picks the answer: MMR with the configured lambda
   and at most two tracks per uploader.

`SIMILAR_EF_SEARCH`, `SIMILAR_CANDIDATES` and `SIMILAR_MMR_LAMBDA` tune it; the benchmark
in `tests/integration/test_similar.py` measures recall and latency on 10,000 tracks.
"""

import math
from dataclasses import dataclass
from typing import Any, Final
from uuid import UUID

import numpy as np
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.domain.similar import PER_UPLOADER, mmr_rerank
from watify.tracks import service as tracks
from watify.visibility import VIEWER_PARAM, track_visible, visibility_params

# One embedding table per model family (D-014). Every analyzer so far writes Discogs-EffNet
# embeddings (1280-d); a new family adds its table here, chosen by the active version.
EMBEDDING_TABLE: Final = "track_embeddings_discogs_effnet"
HNSW_INDEX: Final = "track_embeddings_discogs_effnet_embedding_idx"

# The query vector is read once (a materialized CTE, an InitPlan below), so the ORDER BY
# compares against a constant and the planner can drive the scan from the HNSW index.
# Only constants and a validated alias are interpolated; every value is bound.
CANDIDATES_SQL: Final = f"""
WITH query AS MATERIALIZED (
    SELECT embedding FROM {EMBEDDING_TABLE}
    WHERE track_id = :track_id AND model_version = :model_version
)
SELECT e.track_id, t.owner_id,
       e.embedding <=> (SELECT embedding FROM query) AS distance,
       halfvec_send(e.embedding) AS vector
FROM {EMBEDDING_TABLE} e
JOIN tracks t ON t.id = e.track_id
WHERE EXISTS (SELECT 1 FROM query)
  AND e.model_version = :model_version
  AND e.track_id <> :track_id
  AND t.owner_id IS DISTINCT FROM :{VIEWER_PARAM}
  AND {track_visible("t")}
ORDER BY e.embedding <=> (SELECT embedding FROM query)
LIMIT :candidates
"""

# hnsw.* settings for this transaction only; values are bound. psycopg prepares a statement
# it has run five times, and Postgres may then reuse one generic plan for it, planned
# without the LIMIT and under the settings of whichever transaction built it: a plan built
# with `enable_indexscan = off` (exact) kept scanning every row when the index was wanted,
# and the reverse would make `exact` approximate. A custom plan per execution follows the
# settings of its own transaction.
_SET_SEARCH = text(
    "SELECT set_config('hnsw.ef_search', :ef_search, true), "
    "set_config('hnsw.iterative_scan', 'relaxed_order', true), "
    "set_config('plan_cache_mode', 'force_custom_plan', true)"
)
# A sequential scan gives the true neighbours (the benchmark's ground truth).
_SET_EXACT = text("SELECT set_config('enable_indexscan', 'off', true)")


@dataclass(frozen=True, eq=False)
class Candidate:
    track_id: UUID
    owner_id: UUID
    distance: float  # cosine distance to the track: 0 identical, 2 opposite
    vector: np.ndarray[Any, np.dtype[np.float32]]

    @property
    def similarity(self) -> float:
        return 1.0 - self.distance


def candidate_params(
    track_id: UUID, viewer_id: UUID | None, *, model_version: str, candidates: int
) -> dict[str, Any]:
    return {
        "track_id": track_id,
        "model_version": model_version,
        "candidates": candidates,
        **visibility_params(viewer_id),
    }


def decode_halfvec(data: bytes) -> np.ndarray[Any, np.dtype[np.float32]]:
    """A halfvec from `halfvec_send`: int16 dim, int16 unused, then big-endian halves."""
    return np.frombuffer(data, dtype=">f2", offset=4).astype(np.float32)


async def nearest_candidates(
    session: AsyncSession,
    track_id: UUID,
    viewer_id: UUID | None,
    *,
    model_version: str,
    candidates: int,
    ef_search: int,
    exact: bool = False,
) -> list[Candidate]:
    """The nearest visible neighbours, nearest first; empty when the track has no embedding
    of `model_version`. `exact` scans every row instead of the index (benchmarks only).

    Sets `hnsw.*` with SET LOCAL semantics: the caller's transaction keeps them until it
    ends.
    """
    await session.execute(_SET_SEARCH, {"ef_search": str(ef_search)})
    if exact:
        await session.execute(_SET_EXACT)
    rows = (
        await session.execute(
            # Only constants and a validated alias are interpolated; values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(CANDIDATES_SQL),
            candidate_params(
                track_id, viewer_id, model_version=model_version, candidates=candidates
            ),
        )
    ).all()
    found = [
        Candidate(
            row.track_id, row.owner_id, float(row.distance), decode_halfvec(bytes(row.vector))
        )
        for row in rows
        if row.distance is not None and math.isfinite(row.distance)
    ]
    # relaxed_order may return rows slightly out of order: sort, ties by id.
    found.sort(key=lambda c: (c.distance, str(c.track_id)))
    return found


def pairwise_similarity(candidates: list[Candidate]) -> list[list[float]]:
    """Cosine similarity of every pair of candidates."""
    if not candidates:
        return []
    vectors = np.stack([c.vector for c in candidates])
    norms = np.linalg.norm(vectors, axis=1, keepdims=True)
    unit = vectors / np.where(norms == 0, 1.0, norms)
    matrix: list[list[float]] = (unit @ unit.T).tolist()
    return matrix


def rerank(
    candidates: list[Candidate], *, lam: float, limit: int, per_uploader: int = PER_UPLOADER
) -> list[Candidate]:
    """MMR over the candidates with the per-uploader cap (`watify.domain.similar`)."""
    picked = mmr_rerank(
        [c.similarity for c in candidates],
        pairwise_similarity(candidates),
        [c.owner_id for c in candidates],
        lam=lam,
        limit=limit,
        per_uploader=per_uploader,
    )
    return [candidates[i] for i in picked]


@dataclass(frozen=True)
class SimilarTrack:
    track: tracks.Track
    similarity: float


async def similar_tracks(
    session: AsyncSession,
    track_id: UUID,
    viewer_id: UUID | None,
    *,
    model_version: str,
    candidates: int,
    ef_search: int,
    lam: float,
    limit: int,
) -> list[SimilarTrack]:
    """The answer of `GET /tracks/{id}/similar`; the caller checks the track is visible."""
    nearest = await nearest_candidates(
        session,
        track_id,
        viewer_id,
        model_version=model_version,
        candidates=candidates,
        ef_search=ef_search,
    )
    picked = rerank(nearest, lam=lam, limit=limit)
    if not picked:
        return []
    rows = (
        await session.execute(
            # Only the constant column list is interpolated; the ids are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(f"SELECT {tracks.TRACK_COLUMNS} FROM tracks t WHERE t.id = ANY(:ids)"),
            {"ids": [c.track_id for c in picked]},
        )
    ).all()
    by_id = {row.id: tracks.track_from_row(row) for row in rows}
    return [
        SimilarTrack(by_id[c.track_id], round(c.similarity, 4))
        for c in picked
        if c.track_id in by_id
    ]
