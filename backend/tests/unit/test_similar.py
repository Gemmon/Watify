"""MMR re-ranking and the per-uploader cap (#24, D-050)."""

import struct
import uuid

import numpy as np
import pytest

from tests.conftest import make_settings
from watify.domain.similar import PER_UPLOADER, mmr_rerank
from watify.recs import similar


def identity(n: int) -> list[list[float]]:
    return [[1.0 if i == j else 0.0 for j in range(n)] for i in range(n)]


def test_lambda_one_is_nearest_first() -> None:
    relevance = [0.9, 0.8, 0.7, 0.6]
    similarity = [[1.0] * 4 for _ in range(4)]  # all alike: no effect at lambda 1
    picked = mmr_rerank(relevance, similarity, ["a", "b", "c", "d"], lam=1.0, limit=3)
    assert picked == [0, 1, 2]


def test_ties_go_to_the_lower_index() -> None:
    picked = mmr_rerank([0.5, 0.5, 0.5], identity(3), ["a", "b", "c"], lam=1.0, limit=3)
    assert picked == [0, 1, 2]


def test_mmr_skips_a_near_duplicate() -> None:
    # 1 is almost the same as 0; 2 is a little less relevant but different.
    relevance = [0.95, 0.94, 0.90]
    similarity = [
        [1.0, 0.99, 0.10],
        [0.99, 1.0, 0.10],
        [0.10, 0.10, 1.0],
    ]
    uploaders = ["a", "b", "c"]
    assert mmr_rerank(relevance, similarity, uploaders, lam=1.0, limit=2) == [0, 1]
    assert mmr_rerank(relevance, similarity, uploaders, lam=0.7, limit=2) == [0, 2]


def test_lambda_zero_picks_the_most_different_after_the_first() -> None:
    relevance = [0.9, 0.8, 0.7]
    similarity = [
        [1.0, 0.2, 0.6],
        [0.2, 1.0, 0.1],
        [0.6, 0.1, 1.0],
    ]
    # The first pick has no redundancy, so lambda 0 scores every candidate 0: lowest index.
    assert mmr_rerank(relevance, similarity, ["a", "b", "c"], lam=0.0, limit=2) == [0, 1]


def test_mmr_score_matches_the_formula() -> None:
    relevance = [0.9, 0.85, 0.6]
    similarity = [
        [1.0, 0.8, 0.0],
        [0.8, 1.0, 0.0],
        [0.0, 0.0, 1.0],
    ]
    lam = 0.5
    # After 0: score(1) = 0.5 * 0.85 - 0.5 * 0.8 = 0.025; score(2) = 0.5 * 0.6 = 0.3.
    assert mmr_rerank(relevance, similarity, ["a", "b", "c"], lam=lam, limit=3) == [0, 2, 1]


def test_at_most_two_tracks_per_uploader() -> None:
    relevance = [0.99, 0.98, 0.97, 0.96, 0.5, 0.4]
    uploaders = ["a", "a", "a", "a", "b", "c"]
    picked = mmr_rerank(relevance, identity(6), uploaders, lam=1.0, limit=10)
    assert picked == [0, 1, 4, 5]
    assert PER_UPLOADER == 2


def test_the_cap_is_configurable_and_can_leave_fewer_than_the_limit() -> None:
    uploaders = ["a"] * 5
    picked = mmr_rerank([0.9] * 5, identity(5), uploaders, lam=0.7, limit=4, per_uploader=3)
    assert picked == [0, 1, 2]


def test_limit_zero_and_no_candidates() -> None:
    assert mmr_rerank([0.9], [[1.0]], ["a"], lam=0.7, limit=0) == []
    assert mmr_rerank([], [], [], lam=0.7, limit=10) == []


@pytest.mark.parametrize(
    ("relevance", "similarity", "uploaders", "lam", "limit", "per_uploader"),
    [
        ([0.9], [[1.0]], ["a", "b"], 0.7, 1, 2),
        ([0.9, 0.8], [[1.0], [1.0]], ["a", "b"], 0.7, 1, 2),
        ([0.9, 0.8], [[1.0, 0.0]], ["a", "b"], 0.7, 1, 2),
        ([0.9], [[1.0]], ["a"], 1.5, 1, 2),
        ([0.9], [[1.0]], ["a"], -0.1, 1, 2),
        ([0.9], [[1.0]], ["a"], 0.7, -1, 2),
        ([0.9], [[1.0]], ["a"], 0.7, 1, 0),
    ],
)
def test_bad_input_is_refused(
    relevance: list[float],
    similarity: list[list[float]],
    uploaders: list[str],
    lam: float,
    limit: int,
    per_uploader: int,
) -> None:
    with pytest.raises(ValueError):
        mmr_rerank(
            relevance, similarity, uploaders, lam=lam, limit=limit, per_uploader=per_uploader
        )


def test_settings_bound_lambda() -> None:
    assert make_settings().similar_mmr_lambda == 0.7
    with pytest.raises(ValueError):
        make_settings(similar_mmr_lambda=1.5)


def halfvec_binary(values: list[float]) -> bytes:
    """What pgvector's halfvec_send returns: int16 dim, int16 unused, big-endian halves."""
    return struct.pack(">hh", len(values), 0) + np.array(values, dtype=">f2").tobytes()


def test_halfvec_binary_is_decoded() -> None:
    decoded = similar.decode_halfvec(halfvec_binary([1.0, -0.5, 0.25]))
    assert decoded.tolist() == [1.0, -0.5, 0.25]


def candidate(owner: str, distance: float, vector: list[float]) -> similar.Candidate:
    return similar.Candidate(
        uuid.uuid4(), uuid.uuid5(uuid.NAMESPACE_URL, owner), distance, np.array(vector, "f4")
    )


def test_pairwise_similarity_is_cosine() -> None:
    a = candidate("a", 0.1, [1.0, 0.0])
    b = candidate("b", 0.2, [2.0, 0.0])
    c = candidate("c", 0.3, [0.0, 3.0])
    z = candidate("d", 0.4, [0.0, 0.0])
    matrix = similar.pairwise_similarity([a, b, c, z])
    assert matrix[0][1] == pytest.approx(1.0)
    assert matrix[0][2] == pytest.approx(0.0)
    assert matrix[3][3] == 0.0  # a zero vector is similar to nothing
    assert similar.pairwise_similarity([]) == []


def test_rerank_uses_mmr_and_the_cap() -> None:
    near = candidate("a", 0.05, [1.0, 0.0])
    twin = candidate("a", 0.06, [1.0, 0.01])
    third = candidate("a", 0.07, [1.0, 0.02])
    other = candidate("b", 0.30, [0.0, 1.0])
    picked = similar.rerank([near, twin, third, other], lam=1.0, limit=10)
    assert picked == [near, twin, other]
    assert near.similarity == pytest.approx(0.95)
