"""More like this: diversify nearest neighbours with MMR and a per-uploader cap (#24, D-021, D-050).

The database finds the candidates (the nearest neighbours of a track's embedding that the
caller may see); this module picks the answer from them. Pure Python: the adapter passes
each candidate's similarity to the track and the candidates' pairwise similarities.

Maximal marginal relevance (Carbonell and Goldstein, 1998) picks, one at a time, the
candidate with the best

    lambda * relevance(c) - (1 - lambda) * max(similarity(c, s) for s already picked)

so lambda = 1 is plain nearest-neighbour order and lower values trade relevance for
variety. A candidate whose uploader already has `per_uploader` picks is never picked.
"""

from collections.abc import Hashable, Sequence
from typing import Final

DEFAULT_LIMIT: Final = 10
MAX_LIMIT: Final = 20
# At most this many tracks of one uploader in an answer (plan.md § 9).
PER_UPLOADER: Final = 2


def mmr_rerank(
    relevance: Sequence[float],
    similarity: Sequence[Sequence[float]],
    uploaders: Sequence[Hashable],
    *,
    lam: float,
    limit: int,
    per_uploader: int = PER_UPLOADER,
) -> list[int]:
    """Indices of the picked candidates, in answer order.

    - `relevance[i]`: candidate i's similarity to the track (cosine similarity, higher is
      closer).
    - `similarity[i][j]`: the similarity of candidates i and j.
    - `uploaders[i]`: who uploaded candidate i.

    Ties go to the lower index, so candidates given in nearest-first order keep that
    order when lambda is 1. Fewer than `limit` come back when the cap or the candidates
    run out.
    """
    count = len(relevance)
    if len(similarity) != count or len(uploaders) != count:
        raise ValueError("relevance, similarity and uploaders must have one entry per candidate")
    if any(len(row) != count for row in similarity):
        raise ValueError("similarity must be a square matrix")
    if not 0.0 <= lam <= 1.0:
        raise ValueError(f"lambda must be in [0, 1], not {lam}")
    if limit < 0 or per_uploader < 1:
        raise ValueError("limit must be >= 0 and per_uploader >= 1")

    picked: list[int] = []
    taken: dict[Hashable, int] = {}
    # The highest similarity of each candidate to anything picked so far.
    redundancy = [float("-inf")] * count
    remaining = set(range(count))
    while remaining and len(picked) < limit:
        best: int | None = None
        best_score = float("-inf")
        for i in sorted(remaining):
            if taken.get(uploaders[i], 0) >= per_uploader:
                continue
            penalty = redundancy[i] if picked else 0.0
            score = lam * relevance[i] - (1.0 - lam) * penalty
            if best is None or score > best_score:
                best, best_score = i, score
        if best is None:
            break
        picked.append(best)
        remaining.discard(best)
        taken[uploaders[best]] = taken.get(uploaders[best], 0) + 1
        row = similarity[best]
        for i in remaining:
            if row[i] > redundancy[i]:
                redundancy[i] = row[i]
    return picked
