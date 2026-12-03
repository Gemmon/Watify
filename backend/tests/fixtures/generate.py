"""Generate audio fixtures with the standard library only (no ffmpeg, no committed binaries).

    uv run python -m tests.fixtures.generate [OUT_DIR]

Writes click tracks at known BPMs, a sine and a noise clip, and a long file for rejection
tests into OUT_DIR (default `tests/fixtures/generated/`, git-ignored). The MP3 copy for
duplicate tests needs ffmpeg and is made by the worker tests that use it.
"""

import math
import random
import struct
import sys
import wave
from pathlib import Path

SAMPLE_RATE = 22050
CLICK_BPMS = (90, 120, 128, 174)
CLICK_SECONDS = 30
CLICK_MS = 15
DEFAULT_OUT = Path(__file__).parent / "generated"


def _write(path: Path, samples: list[int], rate: int = SAMPLE_RATE) -> Path:
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(rate)
        out.writeframes(struct.pack(f"<{len(samples)}h", *samples))
    return path


def click_samples(bpm: int, seconds: int = CLICK_SECONDS) -> list[int]:
    """A decaying 1 kHz burst on every beat, silence between."""
    total = seconds * SAMPLE_RATE
    samples = [0] * total
    burst = SAMPLE_RATE * CLICK_MS // 1000
    beat = 60.0 / bpm
    for n in range(int(seconds / beat)):
        start = round(n * beat * SAMPLE_RATE)
        for i in range(min(burst, total - start)):
            envelope = 1.0 - i / burst
            tone = math.sin(2 * math.pi * 1000 * i / SAMPLE_RATE)
            samples[start + i] = int(24000 * envelope * tone)
    return samples


def generate(out_dir: Path = DEFAULT_OUT) -> dict[str, Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    files: dict[str, Path] = {}
    for bpm in CLICK_BPMS:
        name = f"click_{bpm}bpm.wav"
        files[name] = _write(out_dir / name, click_samples(bpm))
    tone = [
        int(16000 * math.sin(2 * math.pi * 440 * i / SAMPLE_RATE)) for i in range(5 * SAMPLE_RATE)
    ]
    files["sine_440hz.wav"] = _write(out_dir / "sine_440hz.wav", tone)
    rng = random.Random(7)
    noise = [rng.randint(-12000, 12000) for _ in range(5 * SAMPLE_RATE)]
    files["noise.wav"] = _write(out_dir / "noise.wav", noise)
    # Over-length file (20 minutes of silence at 4 kHz) for duration-limit rejection tests.
    long_rate = 4000
    long_samples = [0] * (20 * 60 * long_rate)
    files["long_20min.wav"] = _write(out_dir / "long_20min.wav", long_samples, long_rate)
    return files


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_OUT
    for written in generate(target).values():
        print(written)
