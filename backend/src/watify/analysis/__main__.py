"""Self-test: load the active analyzer and analyse a generated 120 BPM click track.

    python -m watify.analysis

Prints the result as one JSON line and exits 1 unless the BPM is 120 ± 2 (or half or
double with the octave flag) and there is a genre and a 1280-d embedding. The worker image
runs it at build time, so an image whose analyzer cannot load or run is never built.
"""

import json
import sys
import tempfile
import wave
from dataclasses import asdict
from pathlib import Path
from typing import Final

import numpy as np

from watify.analysis.base import tempo_matches
from watify.analysis.registry import make_analyzer
from watify.settings import get_settings

SELF_TEST_BPM: Final = 120
SAMPLE_RATE: Final = 44100
SECONDS: Final = 20


def write_clicks(path: Path, bpm: int = SELF_TEST_BPM, seconds: int = SECONDS) -> Path:
    """A decaying 1 kHz burst of 15 ms on every beat, silence between (16-bit mono WAV)."""
    samples = np.zeros(seconds * SAMPLE_RATE, dtype=np.float32)
    burst = np.arange(int(0.015 * SAMPLE_RATE)) / SAMPLE_RATE
    click = np.sin(2 * np.pi * 1000 * burst) * (1 - burst / burst[-1])
    for beat in range(int(seconds * bpm / 60)):
        start = round(beat * 60 / bpm * SAMPLE_RATE)
        end = min(start + click.size, samples.size)
        samples[start:end] = click[: end - start]
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(SAMPLE_RATE)
        out.writeframes((samples * 0.7 * 32767).astype("<i2").tobytes())
    return path


def main() -> int:
    analyzer = make_analyzer(get_settings())
    with tempfile.TemporaryDirectory(prefix="watify-analysis-") as tmp:
        result = analyzer.analyze(write_clicks(Path(tmp) / "clicks.wav"))
    summary = asdict(result) | {"embedding": len(result.embedding or [])}
    names = {"analyzer": analyzer.name, "model_version": analyzer.model_version}
    print(json.dumps(names | summary))
    ok = tempo_matches(result, SELF_TEST_BPM) and result.top_genre and summary["embedding"] == 1280
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
