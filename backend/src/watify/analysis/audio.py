"""Decoding for analysis: ffmpeg turns one window of any audio file into mono float32.

Self-contained (no import of `watify.tracks`), so `python -m watify.analysis` and a future
backfill can run it without loading the API's modules.
"""

import json
import math
import shutil
import subprocess
from pathlib import Path
from typing import Any, Final

import numpy as np

ANALYSIS_SAMPLE_RATE: Final = 44100  # RhythmExtractor2013 and KeyExtractor expect 44.1 kHz
TIMEOUT_SECONDS: Final = 5 * 60

type Samples = np.ndarray[Any, np.dtype[np.float32]]


def _tool(name: str) -> str:
    path = shutil.which(name)
    if path is None:
        raise RuntimeError(f"{name} is not installed (the worker image ships it).")
    return path


def duration_seconds(path: Path) -> float | None:
    """The file's duration from ffprobe; None when it does not say."""
    result = subprocess.run(
        [_tool("ffprobe"), "-v", "error", "-print_format", "json", "-show_format", str(path)],
        capture_output=True,
        timeout=120,
        check=False,
    )
    if result.returncode != 0:
        return None
    try:
        seconds = float(json.loads(result.stdout or b"{}").get("format", {}).get("duration"))
    except TypeError, ValueError:
        return None
    return seconds if math.isfinite(seconds) and seconds > 0 else None


def decode_window(
    path: Path, start: float, length: float | None, rate: int = ANALYSIS_SAMPLE_RATE
) -> Samples:
    """Mono float32 at `rate` from `start` seconds, for `length` seconds (None: to the end).

    A window is at most a few tens of seconds, so the samples are read in one go.
    """
    args = [_tool("ffmpeg"), "-hide_banner", "-nostdin", "-loglevel", "error"]
    if start > 0:
        args += ["-ss", f"{start:.3f}"]
    if length is not None:
        args += ["-t", f"{length:.3f}"]
    args += ["-i", str(path), "-map", "0:a:0", "-ac", "1", "-ar", str(rate), "-f", "f32le", "-"]
    result = subprocess.run(args, capture_output=True, timeout=TIMEOUT_SECONDS, check=False)
    if result.returncode != 0:
        tail = result.stderr.decode("utf-8", "replace").strip().splitlines()[-3:]
        raise RuntimeError(f"decoding for analysis failed ({result.returncode}): {tail}")
    usable = len(result.stdout) - len(result.stdout) % 4
    return np.frombuffer(result.stdout[:usable], dtype="<f4").astype(np.float32)
