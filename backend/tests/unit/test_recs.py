"""For you rules that need no database (#25, D-058)."""

import random
from datetime import UTC, datetime, timedelta

import numpy as np
import pytest

from watify import queue
from watify.analysis.base import TOP_LEVEL_GENRES
from watify.domain import recs
from watify.domain.listens import RECS_SHELVES, EndReason
from watify.domain.recs import Listen, Signal, TasteSignal
from watify.recs import evaluate, impressions, taste
from watify.recs.similar import decode_halfvec

NOW = datetime(2026, 12, 7, tzinfo=UTC)


def test_the_shelves_are_the_listen_sources() -> None:
    assert tuple(shelf.value for shelf in recs.Shelf) == RECS_SHELVES


def test_signal_weights_are_the_plan() -> None:
    assert recs.SIGNAL_WEIGHTS == {Signal.LIKE: 3.0, Signal.COMPLETE: 1.0, Signal.SKIP: -0.5}


def test_decay_halves_every_half_life() -> None:
    assert recs.decay(timedelta(0)) == 1.0
    assert recs.decay(recs.TASTE_HALF_LIFE) == pytest.approx(0.5)
    assert recs.decay(2 * recs.TASTE_HALF_LIFE) == pytest.approx(0.25)
    assert recs.decay(-timedelta(days=3)) == 1.0  # a clock ahead counts as now
    with pytest.raises(ValueError, match="positive"):
        recs.decay(timedelta(days=1), timedelta(0))


def test_taste_weights_sum_recency_weighted_signals() -> None:
    month = recs.TASTE_HALF_LIFE
    weights = recs.taste_weights(
        [
            TasteSignal("a", Signal.LIKE, NOW),
            TasteSignal("a", Signal.COMPLETE, NOW - month),
            TasteSignal("b", Signal.COMPLETE, NOW, count=4),
            TasteSignal("c", Signal.SKIP, NOW),
            TasteSignal("c", Signal.SKIP, NOW - month, count=2),
        ],
        NOW,
    )
    assert weights["a"] == pytest.approx(3.0 + 0.5)
    assert weights["b"] == pytest.approx(4.0)
    assert weights["c"] == pytest.approx(-0.5 - 0.5)


def test_heaviest_keeps_the_largest_weights_either_sign() -> None:
    weights = {"a": 0.1, "b": -2.0, "c": 1.0, "d": 0.0}
    assert recs.heaviest(weights, 2) == {"b": -2.0, "c": 1.0}
    assert recs.heaviest(weights) == {"b": -2.0, "c": 1.0, "a": 0.1}


def test_weighted_mean_pulls_to_liked_and_away_from_skipped() -> None:
    x = np.array([1.0, 0.0, 0.0], dtype=np.float32)
    y = np.array([0.0, 10.0, 0.0], dtype=np.float32)  # length does not matter
    mean = taste.weighted_mean([3.0, -0.5], [x, y])
    assert mean is not None
    assert mean.tolist() == pytest.approx([3.0 / 3.5, -0.5 / 3.5, 0.0])
    assert taste.weighted_mean([-0.5], [x]) is None  # nothing positive
    assert taste.weighted_mean([1.0, 1.0], [x, -x]) is None  # cancels out
    zero = np.zeros(3, dtype=np.float32)
    assert taste.weighted_mean([1.0, 1.0], [zero, x]) is not None


def test_a_taste_vector_round_trips_as_halfvec_text() -> None:
    vector = np.array([0.5, -0.25, 1e-3], dtype=np.float32)
    assert taste.as_halfvec_text(vector) == "[0.5,-0.25,0.001]"
    # halfvec_send: dim, unused, then big-endian halves.
    data = np.array([3, 0], dtype=">i2").tobytes() + vector.astype(">f2").tobytes()
    assert decode_halfvec(data).tolist() == pytest.approx(vector.tolist(), rel=1e-3)


def test_popularity_scores_are_log_scaled_to_one() -> None:
    assert recs.popularity_scores([0, 9, 99]) == pytest.approx([0.0, 0.5, 1.0])
    assert recs.popularity_scores([0, 0]) == [0.0, 0.0]
    assert recs.popularity_scores([]) == []
    assert recs.popularity_scores([-3, 0]) == [0.0, 0.0]


def test_blend_adds_the_sources() -> None:
    assert recs.blend(0.8, followed=False, popularity=0.0) == pytest.approx(0.8)
    assert recs.blend(None, followed=True, popularity=1.0) == pytest.approx(
        recs.FOLLOWED_BONUS + recs.POPULAR_WEIGHT
    )
    # Taste dominates: a close track beats a popular track far from the taste.
    assert recs.blend(0.7, followed=False, popularity=0.0) > recs.blend(
        0.0, followed=True, popularity=1.0
    )


def test_onboarding_genres_are_cleaned() -> None:
    got = recs.clean_genres(["rock", " Jazz ", "ELECTRONIC", "Rock"], TOP_LEVEL_GENRES)
    assert got == ["Electronic", "Jazz", "Rock"]  # taxonomy order, each once
    with pytest.raises(ValueError, match="at least 3"):
        recs.clean_genres(["Rock", "rock", "Jazz"], TOP_LEVEL_GENRES)
    with pytest.raises(ValueError, match="not a known genre"):
        recs.clean_genres(["Rock", "Jazz", "Polka"], TOP_LEVEL_GENRES)


def test_a_synthetic_session_mixes_favourites_and_popular_tracks() -> None:
    rng = random.Random(1)
    hoods = [[f"f{i}" for i in range(50)], [f"g{i}" for i in range(50)]]
    popular = [f"p{i}" for i in range(100)]
    weights = [1000.0 if i < 5 else 1.0 for i in range(100)]
    listens = recs.synthetic_session(
        rng, hoods, popular, weights, length=40, taste_share=0.75, skip_share=0.5
    )
    assert len(listens) == 40
    assert len({listen.track_id for listen in listens}) == 40  # every track once
    favourite = [x for x in listens if x.track_id[0] in "fg"]
    assert all(x.reason is EndReason.COMPLETE for x in favourite)
    assert 20 <= len(favourite) <= 38
    others = [x for x in listens if x.track_id.startswith("p")]
    assert others and {x.track_id for x in others} & {f"p{i}" for i in range(5)}


def test_a_synthetic_session_stops_when_tracks_run_out() -> None:
    rng = random.Random(2)
    only_favourites = recs.synthetic_session(
        rng, [["a", "b"]], [], [], length=5, taste_share=0.5, skip_share=0.5
    )
    assert sorted(x.track_id for x in only_favourites) == ["a", "b"]
    assert recs.synthetic_session(rng, [], [], [], length=3, taste_share=1, skip_share=0) == []
    with pytest.raises(ValueError, match="probabilities"):
        recs.synthetic_session(rng, [], [], [], length=3, taste_share=2, skip_share=0)


def test_the_last_listens_are_held_out_and_only_completions_are_targets() -> None:
    listens = [
        Listen("a", EndReason.COMPLETE),
        Listen("b", EndReason.COMPLETE),
        Listen("c", EndReason.SKIP),
        Listen("d", EndReason.COMPLETE),
    ]
    history, targets = recs.split_session(listens, 2)
    assert [x.track_id for x in history] == ["a", "b"]
    assert targets == {"d"}
    assert recs.split_session(listens, 10) == ([], {"a", "b", "d"})
    with pytest.raises(ValueError, match=">= 0"):
        recs.split_session(listens, -1)


def test_hit_rate_and_recall_over_listeners_with_targets() -> None:
    result = recs.hit_rate(
        [["a", "b"], ["c"], ["x"], ["y"]],
        [{"b", "z"}, {"q"}, set(), {"y"}],
        k=10,
    )
    assert result.users == 3
    assert result.hit_rate == pytest.approx(2 / 3)
    assert result.recall == pytest.approx((0.5 + 0 + 1) / 3)
    assert recs.hit_rate([["a", "b"]], [{"b"}], k=1).hit_rate == 0.0
    assert recs.hit_rate([], []) == recs.HitRate(0, 0.0, 0.0)
    with pytest.raises(ValueError, match="one recommendation list"):
        recs.hit_rate([["a"]], [])


def test_the_report_passes_only_when_for_you_beats_popularity() -> None:
    def report(for_you: float, popular: float) -> evaluate.Report:
        return evaluate.Report(
            catalogue=10_000,
            users=200,
            methods=[
                evaluate.Method("For you", recs.HitRate(190, for_you, 0.1), 20.0, 30.0),
                evaluate.Method("No MMR", recs.HitRate(190, 0.9, 0.3), 20.0, 30.0),
                evaluate.Method("Popularity baseline", recs.HitRate(190, popular, 0.05), 5, 9),
            ],
            shelves=[impressions.ShelfStats("for_you", 40, 2, 3)],
            coverage=0.1,
        )

    good = report(0.4, 0.1)
    assert good.passed
    text = good.markdown()
    assert "| For you | 190 | 0.400 |" in text
    assert "| for_you | 40 | 2 | 3 | 0.075 |" in text
    assert "beats the popularity baseline" in text
    assert not report(0.1, 0.1).passed
    assert "FAILED" in report(0.1, 0.2).markdown()
    assert impressions.ShelfStats("x", 0, 0, 0).click_through_rate == 0.0


def test_the_recs_tasks_are_registered() -> None:
    assert queue.find_task(taste.REFRESH_TASTE).queue == queue.QUEUE
    assert "recs.nightly" in {job.kind for job in queue.PERIODIC_JOBS}
