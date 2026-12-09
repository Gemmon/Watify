"""For you: the taste profile, candidate blending and offline evaluation (#25, D-021, D-058).

Pure Python: the adapters in `watify.recs` read the rows, pass them here, and turn the
weights into vectors with numpy.

- Taste. Each like, completed listen and skipped listen of a track is a signal; its weight
  is the kind's weight (like 3, complete 1, skip -0.5) halved every `TASTE_HALF_LIFE`.
  A track's weight is the sum of its signals; the taste vector is the weighted mean of the
  tracks' unit embeddings, so only tracks with a positive total pull it towards them.
- Blend. Every For you candidate gets one relevance: its cosine similarity to the taste
  vector, plus a bonus when it is a new upload of a followed user, plus a small share of
  its popularity. MMR (`watify.domain.similar.mmr_rerank`) then picks the answer.
- Evaluation. Synthetic listeners with a few favourite neighbourhoods of the catalogue,
  their sessions split into what the recommender sees and what it should find
  (`python -m watify.recs.evaluate`).
"""

import math
import random
from collections.abc import Hashable, Iterable, Mapping, Sequence
from dataclasses import dataclass
from datetime import datetime, timedelta
from enum import StrEnum
from typing import Final

from watify.domain.listens import EndReason


class Signal(StrEnum):
    LIKE = "like"
    COMPLETE = EndReason.COMPLETE.value
    SKIP = EndReason.SKIP.value


SIGNAL_WEIGHTS: Final[dict[Signal, float]] = {
    Signal.LIKE: 3.0,
    Signal.COMPLETE: 1.0,
    Signal.SKIP: -0.5,
}
# A signal counts half as much after this long, a quarter after twice as long.
TASTE_HALF_LIFE: Final = timedelta(days=30)
# The taste vector is built from at most this many tracks, the heaviest by |weight|.
MAX_TASTE_TRACKS: Final = 500

# Tracks the user played this recently (or liked) are not recommended again.
RECENT_PLAYS: Final = timedelta(days=14)
# Uploads of followed users published this recently are For you candidates.
FOLLOWED_UPLOADS: Final = timedelta(days=30)

# For you also searches around each of the listener's latest liked or completed tracks (at
# most ANCHOR_TRACKS, each giving ANCHOR_CANDIDATES neighbours): a mean of several distinct
# interests can sit between them, near none (D-061).
ANCHOR_TRACKS: Final = 8
ANCHOR_CANDIDATES: Final = 25

# Relevance = TASTE_WEIGHT * similarity (the higher of: to the taste vector, to the nearest
#             anchor track; 0 without either)
#           + FOLLOWED_BONUS when a followed user uploaded it
#           + POPULAR_WEIGHT * popularity score (0 to 1).
TASTE_WEIGHT: Final = 1.0
FOLLOWED_BONUS: Final = 0.15
POPULAR_WEIGHT: Final = 0.1

DEFAULT_LIMIT: Final = 20
MAX_LIMIT: Final = 50
MIN_ONBOARDING_GENRES: Final = 3


class Shelf(StrEnum):
    FOR_YOU = "for_you"
    BECAUSE_YOU_LISTENED = "because_you_listened"
    POPULAR_IN_GENRES = "popular_in_genres"
    MORE_LIKE_THIS = "more_like_this"


class Source(StrEnum):
    """Why a track is on a shelf."""

    TASTE = "taste"  # near the listener's taste vector
    FOLLOWED = "followed"  # a recent upload of a followed user
    POPULAR = "popular"  # popular in the onboarding genres (or overall)
    SIMILAR = "similar"  # near a track the listener completed (or liked, in For you)


@dataclass(frozen=True)
class TasteSignal:
    track_id: Hashable
    kind: Signal
    at: datetime
    count: int = 1


def decay(age: timedelta, half_life: timedelta = TASTE_HALF_LIFE) -> float:
    """1 for a signal of now, 0.5 after one half-life; future times count as now."""
    if half_life <= timedelta(0):
        raise ValueError("half_life must be positive")
    return 0.5 ** (max(age, timedelta(0)) / half_life)


def taste_weights(
    signals: Iterable[TasteSignal], now: datetime, half_life: timedelta = TASTE_HALF_LIFE
) -> dict[Hashable, float]:
    """Each track's summed, recency-weighted signal weight."""
    weights: dict[Hashable, float] = {}
    for signal in signals:
        weight = SIGNAL_WEIGHTS[signal.kind] * signal.count * decay(now - signal.at, half_life)
        weights[signal.track_id] = weights.get(signal.track_id, 0.0) + weight
    return weights


def heaviest[T: Hashable](
    weights: Mapping[T, float], limit: int = MAX_TASTE_TRACKS
) -> dict[T, float]:
    """The `limit` tracks with the largest |weight| (ties by insertion order); zeros dropped."""
    ranked = sorted(
        ((track, weight) for track, weight in weights.items() if weight != 0.0),
        key=lambda item: -abs(item[1]),
    )
    return dict(ranked[:limit])


def popularity_scores(plays: Sequence[int]) -> list[float]:
    """log(1 + plays) scaled so the most played candidate scores 1 (all 0 without plays)."""
    logs = [math.log1p(max(p, 0)) for p in plays]
    top = max(logs, default=0.0)
    return [x / top if top > 0 else 0.0 for x in logs]


def blend(taste_similarity: float | None, *, followed: bool, popularity: float) -> float:
    """One relevance for a For you candidate from every source it came from."""
    return (
        TASTE_WEIGHT * (taste_similarity or 0.0)
        + (FOLLOWED_BONUS if followed else 0.0)
        + POPULAR_WEIGHT * popularity
    )


def clean_genres(genres: Iterable[str], known: Sequence[str]) -> list[str]:
    """The genres in the taxonomy's spelling and order, each once; ValueError for an unknown
    one or fewer than `MIN_ONBOARDING_GENRES`."""
    spelling = {genre.lower(): genre for genre in known}
    picked: set[str] = set()
    for genre in genres:
        canonical = spelling.get(genre.strip().lower())
        if canonical is None:
            raise ValueError(f"not a known genre: {genre!r}")
        picked.add(canonical)
    if len(picked) < MIN_ONBOARDING_GENRES:
        raise ValueError(f"pick at least {MIN_ONBOARDING_GENRES} different genres")
    return [genre for genre in known if genre in picked]


# --- offline evaluation -------------------------------------------------------------------


@dataclass(frozen=True)
class Listen[T: Hashable]:
    track_id: T
    reason: EndReason  # COMPLETE or SKIP


def synthetic_session[T: Hashable](
    rng: random.Random,
    neighbourhoods: Sequence[Sequence[T]],
    popular: Sequence[T],
    popular_weights: Sequence[float],
    *,
    length: int,
    taste_share: float,
    skip_share: float,
) -> list[Listen[T]]:
    """One listener's history, oldest first, every track at most once.

    With probability `taste_share` a listen is a track from one of the listener's favourite
    neighbourhoods, played to the end; otherwise a track drawn by popularity, skipped with
    probability `skip_share`. Shorter than `length` only when the tracks run out.
    """
    if not 0.0 <= taste_share <= 1.0 or not 0.0 <= skip_share <= 1.0:
        raise ValueError("shares are probabilities")
    favourites = list(dict.fromkeys(track for hood in neighbourhoods for track in hood))
    played: set[T] = set()
    listens: list[Listen[T]] = []
    attempts = 0
    while len(listens) < length and attempts < length * 50:
        attempts += 1
        if favourites and (rng.random() < taste_share or not popular):
            track, reason = rng.choice(favourites), EndReason.COMPLETE
        elif popular:
            track = rng.choices(popular, weights=popular_weights)[0]
            reason = EndReason.SKIP if rng.random() < skip_share else EndReason.COMPLETE
        else:
            break
        if track in played:
            continue
        played.add(track)
        listens.append(Listen(track, reason))
    return listens


def split_session[T: Hashable](
    listens: Sequence[Listen[T]], held_out: int
) -> tuple[list[Listen[T]], set[T]]:
    """(what the recommender sees, the completed tracks it should find): the last
    `held_out` listens are hidden, and of those only the completed ones are targets."""
    if held_out < 0:
        raise ValueError("held_out must be >= 0")
    cut = max(len(listens) - held_out, 0)
    targets = {listen.track_id for listen in listens[cut:] if listen.reason is EndReason.COMPLETE}
    return list(listens[:cut]), targets


@dataclass(frozen=True)
class HitRate:
    users: int  # listeners with at least one target
    hit_rate: float  # share of them with a target in their top k
    recall: float  # mean share of each one's targets found in the top k


def hit_rate[T: Hashable](
    recommended: Sequence[Sequence[T]], targets: Sequence[set[T]], k: int = 10
) -> HitRate:
    """hit-rate@k and recall@k over the listeners that have targets."""
    if len(recommended) != len(targets):
        raise ValueError("one recommendation list per listener")
    hits = 0
    recall = 0.0
    users = 0
    for recs, wanted in zip(recommended, targets, strict=True):
        if not wanted:
            continue
        users += 1
        found = len(set(recs[:k]) & wanted)
        hits += found > 0
        recall += found / len(wanted)
    if users == 0:
        return HitRate(0, 0.0, 0.0)
    return HitRate(users, hits / users, recall / users)
