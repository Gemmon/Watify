"""Decoding for analysis: ffmpeg turns one window of any audio file into mono float32."""

import subprocess
from pathlib import Path
from typing import Any, Final

import numpy as np

from watify.tracks.transcode import FFMPEG_TIMEOUT_SECONDS, probe, tool

ANALYSIS_SAMPLE_RATE: Final = 44100  # RhythmExtractor2013 and KeyExtractor expect 44.1 kHz

type Samples = np.ndarray[Any, np.dtype[np.float32]]


def duration_seconds(path: Path) -> float | None:
    probed = probe(path)
    return probed.duration_ms / 1000 if probed.duration_ms is not None else None


def decode_window(
    path: Path, start: float, length: float | None, rate: int = ANALYSIS_SAMPLE_RATE
) -> Samples:
    """Mono float32 at `rate` from `start` seconds, for `length` seconds (None: to the end).

    A window is at most a few tens of seconds, so the samples are read in one go.
    """
    args = [tool("ffmpeg"), "-hide_banner", "-nostdin", "-loglevel", "error"]
    if start > 0:
        args += ["-ss", f"{start:.3f}"]
    if length is not None:
        args += ["-t", f"{length:.3f}"]
    args += ["-i", str(path), "-map", "0:a:0", "-ac", "1", "-ar", str(rate), "-f", "f32le", "-"]
    result = subprocess.run(args, capture_output=True, timeout=FFMPEG_TIMEOUT_SECONDS, check=False)
    if result.returncode != 0:
        tail = result.stderr.decode("utf-8", "replace").strip().splitlines()[-3:]
        raise RuntimeError(f"decoding for analysis failed ({result.returncode}): {tail}")
    usable = len(result.stdout) - len(result.stdout) % 4
    return np.frombuffer(result.stdout[:usable], dtype="<f4").astype(np.float32)
