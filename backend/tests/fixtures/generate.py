"""Generate audio fixtures with the standard library only (no ffmpeg, no committed binaries).

    uv run python -m tests.fixtures.generate [OUT_DIR]

Writes click tracks at known BPMs, a music-like chord loop at 120 BPM, a sine and a noise
clip, and a long file for rejection
tests into OUT_DIR (default `tests/fixtures/generated/`, git-ignored). When ffmpeg is on
PATH (the worker image, CI's backend job) it also writes `click_120bpm_reencoded.mp3`, a
128 kbps MP3 copy of the 120 BPM click track for duplicate tests (#12).
"""

import math
import random
import shutil
import struct
import subprocess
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


CHORD_HZ = (220.0, 261.63, 329.63)  # A minor


def music_samples(bpm: int = 120, seconds: int = CLICK_SECONDS) -> list[int]:
    """A sustained A minor chord that swells on every beat, with a soft click on top.

    Music-like for the transcoder: about 10 dB between peak and loudness, so -14 LUFS
    is reachable under the -1 dBTP ceiling (the bare click tracks are far spikier).
    """
    clicks = click_samples(bpm, seconds)
    beat = 60.0 / bpm
    samples: list[int] = []
    for i in range(seconds * SAMPLE_RATE):
        t = i / SAMPLE_RATE
        envelope = 0.75 + 0.25 * math.exp(-(t % beat) / 0.1)
        chord = sum(math.sin(2 * math.pi * hz * t) for hz in CHORD_HZ) / len(CHORD_HZ)
        samples.append(int(14000 * envelope * chord + 0.05 * clicks[i]))
    return samples


def generate(out_dir: Path = DEFAULT_OUT) -> dict[str, Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    files: dict[str, Path] = {}
    for bpm in CLICK_BPMS:
        name = f"click_{bpm}bpm.wav"
        files[name] = _write(out_dir / name, click_samples(bpm))
    files["music_120bpm.wav"] = _write(out_dir / "music_120bpm.wav", music_samples())
    tone = [
        int(16000 * math.sin(2 * math.pi * 440 * i / SAMPLE_RATE)) for i in range(5 * SAMPLE_RATE)
    ]
    files["sine_440hz.wav"] = _write(out_dir / "sine_440hz.wav", tone)
    rng = random.Random(7)
    noise = [rng.randint(-12000, 12000) for _ in range(5 * SAMPLE_RATE)]
    files["noise.wav"] = _write(out_dir / "noise.wav", noise)
    # Over-length file (20 minutes and 1 second of silence at 4 kHz) for duration-limit
    # rejection tests: 20 minutes exactly still passes.
    long_rate = 4000
    long_samples = [0] * ((20 * 60 + 1) * long_rate)
    files["long_20min.wav"] = _write(out_dir / "long_20min.wav", long_samples, long_rate)
    mp3 = reencode_mp3(files["click_120bpm.wav"], out_dir / MP3_COPY)
    if mp3 is not None:
        files[MP3_COPY] = mp3
    return files


MP3_COPY = "click_120bpm_reencoded.mp3"


def reencode_mp3(source: Path, target: Path) -> Path | None:
    """A 128 kbps MP3 copy made with ffmpeg; None when ffmpeg is not installed."""
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        return None
    subprocess.run(
        [
            ffmpeg,
            "-hide_banner",
            "-loglevel",
            "error",
            "-nostdin",
            "-y",
            "-i",
            str(source),
            "-c:a",
            "libmp3lame",
            "-b:a",
            "128k",
            str(target),
        ],
        check=True,
    )
    return target


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_OUT
    for written in generate(target).values():
        print(written)
