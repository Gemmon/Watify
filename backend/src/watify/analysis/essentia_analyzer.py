"""`EssentiaAnalyzer`: the non-commercial analyzer (D-005, D-045). The only Essentia user.

Essentia's code is AGPL-3.0 and the Discogs-EffNet, Genre Discogs400 and TempoCNN weights
are CC BY-NC-SA 4.0, so Watify may use them only while it is non-commercial (D-005).
Every Essentia import lives in this module, behind the `Analyzer` protocol, so a
permissive analyzer can replace it without touching the rest of the worker. Essentia is
imported when the models load, not when this module is imported: the package (the
`analysis` dependency group) exists only on Linux x86_64 and macOS.

Per track, on the original file:

1. ffprobe the duration and plan the windows: the whole file up to 90 s, else 3 windows of 30 s
   spread over the track (`plan_windows`), which bounds the CPU time per track.
2. Per window, ffmpeg decodes once to 44.1 kHz mono; Essentia resamples that buffer to
   16 kHz (Discogs-EffNet) and 11,025 Hz (TempoCNN).
3. RhythmExtractor2013 (multifeature) and TempoCNN give two BPM estimates with confidences;
   KeyExtractor the key and scale; LoudnessEBUR128 the loudness; Discogs-EffNet the patch
   embeddings, which Genre Discogs400 scores against 400 Discogs styles.
4. Over all windows: the median BPM of each estimator, combined by `combine_tempo`; the key
   with the highest summed strength; the mean embedding (1280-d); the mean style scores,
   top 3 kept, the top-level genre being the top style's genre.
"""

import importlib
import json
import math
import os
import threading
import time
from collections.abc import Generator
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Final

import numpy as np
import structlog

from watify.analysis.audio import ANALYSIS_SAMPLE_RATE, Samples, decode_window, duration_seconds
from watify.analysis.base import (
    AnalysisResult,
    combine_tempo,
    mean_loudness,
    median,
    pick_key,
    plan_windows,
    top_styles,
)
from watify.analysis.models import (
    DISCOGS_EFFNET,
    GENRE_DISCOGS400,
    GENRE_DISCOGS400_LABELS,
    TEMPOCNN,
    problems,
)

logger = structlog.stdlib.get_logger("watify.analysis")

EFFNET_RATE: Final = 16000
TEMPOCNN_RATE: Final = 11025
# Shorter audio is zero-padded to this, so every model gets at least one full patch:
# Discogs-EffNet patches are 128 frames of 256 samples at 16 kHz (about 2 s), TempoCNN
# patches 256 frames of 512 samples at 11,025 Hz (about 11.9 s).
EFFNET_MIN_SECONDS: Final = 3.0
TEMPOCNN_MIN_SECONDS: Final = 12.0
# Windows shorter than this (the tail of a file that ends early) are skipped.
MIN_WINDOW_SECONDS: Final = 1.0


@dataclass(frozen=True)
class _Models:
    """Essentia algorithm instances, built once per process (loading takes about a second)."""

    rhythm: Any
    key: Any
    loudness: Any
    stereo: Any
    to_effnet_rate: Any
    to_tempocnn_rate: Any
    effnet: Any
    genre: Any
    tempocnn: Any
    labels: list[str]


def _padded(samples: Samples, rate: int, seconds: float) -> Samples:
    minimum = math.ceil(rate * seconds)
    if samples.size >= minimum:
        return samples
    return np.concatenate([samples, np.zeros(minimum - samples.size, dtype=np.float32)])


def _f32(values: Any) -> Any:
    """An Essentia output as a contiguous float32 array (Essentia takes and gives float32)."""
    return np.ascontiguousarray(values, dtype=np.float32)


class EssentiaAnalyzer:
    """Essentia with Discogs-EffNet, Genre Discogs400 and TempoCNN (version "1")."""

    name: str = "essentia"
    model_id: str = "discogs-effnet-bs64-1"
    model_version: str = "1"

    def __init__(self, models_dir: Path) -> None:
        self.models_dir = models_dir
        self._models: _Models | None = None
        self._lock = threading.Lock()

    def load(self) -> _Models:
        """Import Essentia and load the models, once; raise if a file is missing or wrong."""
        with self._lock:
            if self._models is None:
                self._models = self._load()
            return self._models

    def _load(self) -> _Models:
        found = problems(self.models_dir)
        if found:
            raise RuntimeError(f"analyzer models in {self.models_dir}: {'; '.join(found)}")
        os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "2")
        es: Any = importlib.import_module("essentia.standard")
        models = self.models_dir
        labels: list[str] = json.loads(
            (models / GENRE_DISCOGS400_LABELS.name).read_text(encoding="utf-8")
        )["classes"]
        return _Models(
            rhythm=es.RhythmExtractor2013(method="multifeature"),
            key=es.KeyExtractor(sampleRate=ANALYSIS_SAMPLE_RATE),
            loudness=es.LoudnessEBUR128(sampleRate=ANALYSIS_SAMPLE_RATE),
            stereo=es.StereoMuxer(),
            to_effnet_rate=es.Resample(
                inputSampleRate=ANALYSIS_SAMPLE_RATE, outputSampleRate=EFFNET_RATE
            ),
            to_tempocnn_rate=es.Resample(
                inputSampleRate=ANALYSIS_SAMPLE_RATE, outputSampleRate=TEMPOCNN_RATE
            ),
            effnet=es.TensorflowPredictEffnetDiscogs(
                graphFilename=str(models / DISCOGS_EFFNET.name), output="PartitionedCall:1"
            ),
            genre=es.TensorflowPredict2D(
                graphFilename=str(models / GENRE_DISCOGS400.name),
                input="serving_default_model_Placeholder",
                output="PartitionedCall:0",
            ),
            tempocnn=es.TempoCNN(graphFilename=str(models / TEMPOCNN.name)),
            labels=labels,
        )

    def analyze(self, path: Path) -> AnalysisResult:
        started = time.perf_counter()
        models = self.load()
        stage_ms: dict[str, int] = {}

        @contextmanager
        def stage(name: str) -> Generator[None]:
            began = time.perf_counter()
            yield
            stage_ms[name] = stage_ms.get(name, 0) + round((time.perf_counter() - began) * 1000)

        with self._lock:
            with stage("probe"):
                duration = duration_seconds(path)
            rhythm_bpms: list[float] = []
            rhythm_confidences: list[float] = []
            cnn_bpms: list[float] = []
            cnn_confidences: list[float] = []
            keys: list[tuple[str, str, float]] = []
            loudness: list[float] = []
            patches: list[Any] = []
            windows = plan_windows(duration)
            for start, length in windows:
                with stage("decode"):
                    audio = decode_window(path, start, length)
                if audio.size < MIN_WINDOW_SECONDS * ANALYSIS_SAMPLE_RATE and patches:
                    continue  # a short tail after full windows adds nothing
                audio = _padded(audio, ANALYSIS_SAMPLE_RATE, MIN_WINDOW_SECONDS)
                with stage("rhythm"):
                    bpm, _, confidence, _, _ = models.rhythm(audio)
                rhythm_bpms.append(float(bpm))
                rhythm_confidences.append(float(confidence))
                with stage("key"):
                    key, scale, strength = models.key(audio)
                keys.append((str(key), str(scale), float(strength)))
                with stage("loudness"):
                    _, _, integrated, _ = models.loudness(models.stereo(audio, audio))
                loudness.append(float(integrated))
                with stage("effnet"):
                    audio16 = _padded(
                        _f32(models.to_effnet_rate(audio)), EFFNET_RATE, EFFNET_MIN_SECONDS
                    )
                    patches.append(_f32(models.effnet(audio16)))
                with stage("tempocnn"):
                    audio11 = _padded(
                        _f32(models.to_tempocnn_rate(audio)), TEMPOCNN_RATE, TEMPOCNN_MIN_SECONDS
                    )
                    global_bpm, _, probabilities = models.tempocnn(audio11)
                cnn_bpms.append(float(global_bpm))
                cnn_confidences.append(float(np.asarray(probabilities).max(axis=-1).mean()))

            embeddings = np.concatenate(patches, axis=0)
            with stage("genre"):
                scores = _f32(models.genre(embeddings)).mean(axis=0)

        tempo = combine_tempo(
            median(rhythm_bpms),
            median(rhythm_confidences),
            median(cnn_bpms),
            median(cnn_confidences),
        )
        key, scale = pick_key(keys)
        embedding = embeddings.mean(axis=0)
        result = AnalysisResult(
            bpm=tempo.bpm,
            bpm_confidence=tempo.confidence,
            octave_flag=tempo.octave_flag,
            key=key,
            scale=scale,
            loudness_lufs=mean_loudness(loudness),
            styles=top_styles(models.labels, [float(s) for s in scores]),
            embedding=[float(v) for v in embedding],
            analysis_ms=round((time.perf_counter() - started) * 1000),
            stage_ms=stage_ms,
        )
        logger.info(
            "track analysed",
            analyzer=self.name,
            model_version=self.model_version,
            windows=len(windows),
            duration_s=duration,
            bpm=result.bpm,
            rhythm_bpm=median(rhythm_bpms),
            tempocnn_bpm=median(cnn_bpms),
            octave_flag=result.octave_flag,
            top_genre=result.top_genre,
            top_style=result.top_style,
            analysis_ms=result.analysis_ms,
            stage_ms=stage_ms,
        )
        return result
