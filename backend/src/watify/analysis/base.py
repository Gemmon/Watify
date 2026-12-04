"""The analyzer interface and the rules that turn raw estimates into one result (D-045).

Everything here is plain Python and numpy, so it is unit-tested without Essentia.
"""

import math
from collections.abc import Sequence
from dataclasses import dataclass, field
from pathlib import Path
from typing import Final, Literal, Protocol

# The 15 top-level Discogs genres, spelled as the Genre Discogs400 labels spell them.
TOP_LEVEL_GENRES: Final = (
    "Blues",
    "Brass & Military",
    "Children's",
    "Classical",
    "Electronic",
    "Folk, World, & Country",
    "Funk / Soul",
    "Hip Hop",
    "Jazz",
    "Latin",
    "Non-Music",
    "Pop",
    "Reggae",
    "Rock",
    "Stage & Screen",
)
STYLE_SEPARATOR: Final = "---"  # Genre Discogs400 labels read "Electronic---Techno"
TOP_STYLES: Final = 3

type Scale = Literal["major", "minor"]


@dataclass(frozen=True)
class StyleScore:
    """One Discogs style with the model's score (mean activation over the audio)."""

    genre: str
    style: str
    score: float


@dataclass(frozen=True)
class AnalysisResult:
    """What an analyzer found; the columns of `track_analysis` plus the embedding."""

    bpm: float | None
    bpm_confidence: float | None
    octave_flag: bool
    key: str | None
    scale: Scale | None
    loudness_lufs: float | None
    styles: Sequence[StyleScore]  # top 3, best first
    embedding: Sequence[float] | None
    analysis_ms: int
    stage_ms: dict[str, int] = field(default_factory=dict[str, int])

    @property
    def top_genre(self) -> str | None:
        """The genre of the top style (D-045): grouping and the top style always agree."""
        return self.styles[0].genre if self.styles else None

    @property
    def top_style(self) -> str | None:
        return self.styles[0].style if self.styles else None


class Analyzer(Protocol):
    """An audio analyzer; rows are stored per (track, `name`, `model_version`) (D-005)."""

    @property
    def name(self) -> str: ...

    @property
    def model_id(self) -> str:
        """The model family, for example `discogs-effnet-bs64-1`; it picks the embedding table."""
        ...

    @property
    def model_version(self) -> str:
        """Compared with ACTIVE_ANALYZER_VERSION, which selects the rows reads use."""
        ...

    def analyze(self, path: Path) -> AnalysisResult:
        """Analyse an audio file any ffmpeg can decode; raise to have the job retried."""
        ...


# --- tempo --------------------------------------------------------------------------------

# Two estimates agree when they are within 4 % of each other (about ± 5 BPM at 128).
AGREEMENT: Final = 0.04
# RhythmExtractor2013's multifeature confidence runs from 0 to 5.32 (Essentia docs).
RHYTHM_CONFIDENCE_MAX: Final = 5.32


@dataclass(frozen=True)
class Tempo:
    bpm: float | None
    confidence: float | None
    octave_flag: bool


def _close(a: float, b: float) -> bool:
    return abs(a - b) <= AGREEMENT * max(a, b)


def _valid(bpm: float | None) -> float | None:
    """The BPM when it is a usable value (finite and positive), else None."""
    return bpm if bpm is not None and math.isfinite(bpm) and bpm > 0 else None


def combine_tempo(
    rhythm_bpm: float | None,
    rhythm_confidence: float | None,
    cnn_bpm: float | None,
    cnn_confidence: float | None,
) -> Tempo:
    """One BPM from RhythmExtractor2013 and TempoCNN (D-045).

    - They agree (within 4 %): RhythmExtractor2013's finer value, full confidence.
    - One is double the other: half or double time is suspected, so `octave_flag` is set
      and TempoCNN's value is kept (it is trained for the global tempo); half confidence.
    - Otherwise: the more confident of the two, a quarter of the confidence.
    Confidence is in [0, 1]: the mean of both estimators' normalised confidences.
    """
    rhythm_score = min(max((rhythm_confidence or 0.0) / RHYTHM_CONFIDENCE_MAX, 0.0), 1.0)
    cnn_score = min(max(cnn_confidence or 0.0, 0.0), 1.0)
    rhythm = _valid(rhythm_bpm)
    cnn = _valid(cnn_bpm)
    if rhythm is None or cnn is None:
        single, score = (rhythm, rhythm_score) if rhythm is not None else (cnn, cnn_score)
        if single is None:
            return Tempo(None, None, False)
        return Tempo(round(single, 1), round(score, 3), False)
    both = (rhythm_score + cnn_score) / 2
    if _close(rhythm, cnn):
        return Tempo(round(rhythm, 1), round(both, 3), False)
    if _close(rhythm, 2 * cnn) or _close(2 * rhythm, cnn):
        return Tempo(round(cnn, 1), round(both / 2, 3), True)
    best = rhythm if rhythm_score >= cnn_score else cnn
    return Tempo(round(best, 1), round(both / 4, 3), False)


def tempo_matches(result: AnalysisResult, expected: float, tolerance: float = 2.0) -> bool:
    """The acceptance rule of #11: BPM within ± `tolerance` of `expected`, or half or double
    of it (within the same tolerance once doubled or halved) with `octave_flag` set."""
    if result.bpm is None:
        return False
    if abs(result.bpm - expected) <= tolerance:
        return True
    halved_or_doubled = min(abs(2 * result.bpm - expected), abs(result.bpm / 2 - expected))
    return result.octave_flag and halved_or_doubled <= tolerance


def median(values: Sequence[float]) -> float | None:
    ordered = sorted(v for v in values if math.isfinite(v))
    if not ordered:
        return None
    middle = len(ordered) // 2
    if len(ordered) % 2:
        return ordered[middle]
    return (ordered[middle - 1] + ordered[middle]) / 2


# --- key, styles, loudness ----------------------------------------------------------------


def pick_key(estimates: Sequence[tuple[str, str, float]]) -> tuple[str | None, Scale | None]:
    """The (key, scale) with the highest summed strength over the analysed windows."""
    totals: dict[tuple[str, Scale], float] = {}
    for key, scale, strength in estimates:
        if scale not in ("major", "minor") or not key or not math.isfinite(strength):
            continue
        pair: tuple[str, Scale] = (key, "major" if scale == "major" else "minor")
        totals[pair] = totals.get(pair, 0.0) + max(strength, 0.0)
    if not totals:
        return None, None
    key, scale = max(totals, key=lambda pair: totals[pair])
    return key, scale


def top_styles(
    labels: Sequence[str], scores: Sequence[float], count: int = TOP_STYLES
) -> list[StyleScore]:
    """The best `count` styles of `Genre---Style` labels, best first."""
    if len(labels) != len(scores):
        raise ValueError(f"{len(labels)} labels but {len(scores)} scores")
    order = sorted(range(len(scores)), key=lambda i: scores[i], reverse=True)[:count]
    styles: list[StyleScore] = []
    for i in order:
        genre, _, style = labels[i].partition(STYLE_SEPARATOR)
        if genre not in TOP_LEVEL_GENRES:
            raise ValueError(f"unknown top-level genre in label {labels[i]!r}")
        styles.append(StyleScore(genre, style or genre, round(float(scores[i]), 4)))
    return styles


def mean_loudness(values: Sequence[float]) -> float | None:
    """Energy mean of integrated loudness values (LUFS); None when none is finite."""
    finite = [v for v in values if math.isfinite(v)]
    if not finite:
        return None
    energy = sum(10 ** ((v + 0.691) / 10) for v in finite) / len(finite)
    return round(-0.691 + 10 * math.log10(energy), 2)


# --- windows ------------------------------------------------------------------------------

WINDOW_SECONDS: Final = 30.0
WINDOW_COUNT: Final = 3


def plan_windows(
    duration_s: float | None, *, window_s: float = WINDOW_SECONDS, count: int = WINDOW_COUNT
) -> list[tuple[float, float | None]]:
    """(start, length) pairs to analyse; length None means to the end of the file.

    Up to `count` times `window_s` the whole file is analysed; longer tracks get `count`
    windows centred at 1/6, 3/6 and 5/6 of the track (for 3), which caps the CPU time.
    """
    if duration_s is None or duration_s <= count * window_s:
        return [(0.0, None)]
    windows: list[tuple[float, float | None]] = []
    for n in range(count):
        centre = duration_s * (2 * n + 1) / (2 * count)
        start = min(max(centre - window_s / 2, 0.0), duration_s - window_s)
        windows.append((round(start, 3), window_s))
    return windows
