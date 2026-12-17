"""The track processor (#10, D-018, D-041): ffprobe, loudness, AAC, peaks, cover.

`Transcoder.process` runs in a worker thread (`asyncio.to_thread`), because the worker
runs one job at a time on its event loop. In a temporary directory it:

1. downloads the original;
2. probes it with ffprobe: no audio stream, or longer than 20 minutes → `Rejected`;
3. decodes it once for two things (D-081): the loudness (ffmpeg `ebur128`, pass 1) and,
   through a pipe, one maximum per `PEAK_BLOCK` samples for the waveform (numpy, bounded
   memory);
4. encodes AAC-LC at 128 or 160 kbps (D-088), 48 kHz stereo `.m4a` with faststart, to -14 LUFS by
   one gain for the whole track and a limiter that holds down only the loudest peaks
   (pass 2, D-072), and writes `PEAK_BINS` peaks scaled by the same gain;
5. resizes an uploaded cover to WebP 512 and 256 (Pillow) and deletes `cover-original`;
6. uploads the stream, peaks and covers and returns them as `Ready`, with pass 1's
   integrated loudness of the whole original, which the analysis job stores (D-045) and
   the milliseconds each stage took.

The analysis is a job of its own, after the track is ready (D-051, `watify.tracks.analyze`).

Every key is fixed per track, so a retried job overwrites what an earlier attempt wrote.
ffmpeg and ffprobe are found on PATH (the worker image installs Debian's ffmpeg).
"""

import asyncio
import hashlib
import json
import math
import re
import shutil
import subprocess
import tempfile
import threading
import time
from collections.abc import Generator, Sequence
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import IO, Any, Final, Literal

import numpy as np
import structlog
from PIL import Image, ImageOps

from watify.domain.tracks import MAX_DURATION_MS, RejectReason, probe_rejection
from watify.storage import Storage, cover_key, peaks_key, stream_key
from watify.tracks.processing import (
    Outcome,
    Ready,
    Rejected,
    StoredFile,
    TrackToProcess,
    ms_since,
)

logger = structlog.stdlib.get_logger("watify.tracks")

TARGET_LUFS: Final = -14.0
# Sample-peak ceiling of the limiter, about -1.5 dBFS: room for what resampling on playback
# and the AAC encoder add. It is not a true-peak guarantee (D-072).
LIMITER_CEILING: Final = 0.84
# Below this the file is (near) silence: it is encoded as it is, not amplified.
QUIETEST_NORMALISED_LUFS: Final = -60.0
STREAM_BITRATE: Final = 160_000
LOW_STREAM_BITRATE: Final = 128_000
LOSSLESS_CODECS: Final = frozenset(
    {
        "flac",
        "alac",
        "wav",
        "aiff",
        "wavpack",
        "ape",
        "tta",
        "tak",
        "shorten",
        "mlp",
        "truehd",
        "wmalossless",
        "mp4als",
    }
)
STREAM_SAMPLE_RATE: Final = 48000

PEAK_BINS: Final = 1000
PEAK_SAMPLE_RATE: Final = 8000
PEAK_BLOCK: Final = 16  # samples per block maximum: 2 ms at 8 kHz
PEAK_DECIMALS: Final = 3
_PIPE_CHUNK: Final = PEAK_BLOCK * 4 * 4096  # float32 bytes per read

COVER_SIZES: Final = (512, 256)
COVER_QUALITY: Final = 82
# Covers are at most 10 MB; refuse pixel bombs well below Pillow's own limit.
MAX_COVER_PIXELS: Final = 50_000_000

FFMPEG_TIMEOUT_SECONDS: Final = 15 * 60

STREAM_CONTENT_TYPE: Final = "audio/mp4"
PEAKS_CONTENT_TYPE: Final = "application/json"
COVER_CONTENT_TYPE: Final = "image/webp"


class ToolMissingError(RuntimeError):
    """ffmpeg or ffprobe is not on PATH."""


def tool(name: str) -> str:
    path = shutil.which(name)
    if path is None:
        raise ToolMissingError(f"{name} is not installed (the worker image ships it).")
    return path


def _run(
    args: Sequence[str], *, timeout: float = FFMPEG_TIMEOUT_SECONDS
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        list(args),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        check=False,
    )


class UnusableAudioError(Exception):
    """ffmpeg could not read the file: it is not usable audio (`not_audio`)."""


def _check(result: subprocess.CompletedProcess[str], what: str) -> None:
    if result.returncode == 0:
        return
    tail = result.stderr.strip().splitlines()[-3:]
    if result.returncode > 0:
        # ffmpeg ran and refused the input; a signal (negative code) is ours, not the file's.
        raise UnusableAudioError(f"{what}: {' | '.join(tail)}")
    raise RuntimeError(f"{what} was killed ({result.returncode}): {' | '.join(tail)}")


# --- ffprobe ------------------------------------------------------------------------------


@dataclass(frozen=True)
class Probe:
    has_audio: bool
    duration_ms: int | None
    codec: str | None = None
    profile: str | None = None
    sample_rate: int | None = None
    channels: int | None = None
    bit_rate: int | None = None


def stream_bit_rate(codec: str | None, bit_rate: int | None) -> int:
    """Choose the AAC-LC target, keeping 128 kbps as the floor for lossy sources."""
    if codec is None or codec in LOSSLESS_CODECS or codec.startswith("pcm_"):
        return STREAM_BITRATE
    if bit_rate is None or bit_rate <= 0 or bit_rate >= STREAM_BITRATE:
        return STREAM_BITRATE
    return LOW_STREAM_BITRATE


def _number(value: object) -> float | None:
    try:
        number = float(str(value))
    except ValueError:
        return None
    return number if math.isfinite(number) else None


def probe(path: Path) -> Probe:
    """ffprobe the file; a file ffprobe cannot read has no audio."""
    result = _run(
        [
            tool("ffprobe"),
            "-v",
            "error",
            "-print_format",
            "json",
            "-show_format",
            "-show_streams",
            str(path),
        ],
        timeout=120,
    )
    if result.returncode != 0:
        return Probe(has_audio=False, duration_ms=None)
    data: dict[str, Any] = json.loads(result.stdout or "{}")
    streams: list[dict[str, Any]] = data.get("streams", [])
    audio = next((s for s in streams if s.get("codec_type") == "audio"), None)
    if audio is None:
        return Probe(has_audio=False, duration_ms=None)
    form: dict[str, Any] = data.get("format", {})
    seconds = _number(audio.get("duration")) or _number(form.get("duration"))
    rate = _number(audio.get("sample_rate"))
    channels = _number(audio.get("channels"))
    bit_rate = _number(audio.get("bit_rate"))
    if bit_rate is None and len(streams) == 1:
        # A container rate can approximate an audio-only stream. With other streams it
        # would include video, cover art or other audio.
        bit_rate = _number(form.get("bit_rate"))
    return Probe(
        has_audio=True,
        duration_ms=round(seconds * 1000) if seconds is not None else None,
        codec=audio.get("codec_name"),
        profile=audio.get("profile"),
        sample_rate=int(rate) if rate is not None else None,
        channels=int(channels) if channels is not None else None,
        bit_rate=int(bit_rate) if bit_rate is not None else None,
    )


# --- loudness -----------------------------------------------------------------------------


@dataclass(frozen=True)
class Loudness:
    """The pass-1 measurement (EBU R128)."""

    integrated: float  # LUFS; -inf for digital silence
    true_peak: float  # dBTP


# ebur128 reports its absolute gate when nothing was louder than it: silence.
_ABSOLUTE_GATE_LUFS: Final = -70.0
_SUMMARY = re.compile(
    r"I:\s+(?P<i>\S+) LUFS\s+Threshold:.*?Peak:\s+(?P<peak>\S+) dBFS",
    re.DOTALL,
)


def parse_ebur128(stderr: str) -> Loudness:
    """The summary ebur128 prints on stderr when the input ends."""
    found = _SUMMARY.search(stderr, max(stderr.rfind("Summary:"), 0))
    if found is None:
        raise UnusableAudioError("ebur128 printed no measurement")
    integrated = float(found["i"])
    return Loudness(
        integrated=integrated if integrated > _ABSOLUTE_GATE_LUFS else -math.inf,
        true_peak=float(found["peak"]),  # float() reads "-inf" too
    )


# Both passes see stereo, so the measurement is of what gets encoded (a mono file
# measured as mono and encoded as stereo would come out 3 LU louder).
STEREO: Final = "aformat=channel_layouts=stereo"


def normalise_gain_db(measured: Loudness) -> float | None:
    """The gain that brings the track to the target; None for silence, left as it is."""
    if not math.isfinite(measured.integrated) or measured.integrated < QUIETEST_NORMALISED_LUFS:
        return None
    return TARGET_LUFS - measured.integrated


def normalise_gain(measured: Loudness) -> float:
    """The same gain as a factor, for the waveform (1 for silence)."""
    gain = normalise_gain_db(measured)
    return 1.0 if gain is None else 10 ** (gain / 20)


def encode_filters(measured: Loudness) -> str:
    """Pass 2's filters: stereo, the gain, 48 kHz, then the limiter on what gets encoded.

    `level=disabled` keeps the limiter from raising the volume again, and `latency=1` takes
    its look-ahead delay back out, so the stream stays in step with the waveform.
    """
    gain = normalise_gain_db(measured)
    resample = f"aresample={STREAM_SAMPLE_RATE}"
    if gain is None:
        return f"{STEREO},{resample}"
    limiter = f"alimiter=limit={LIMITER_CEILING}:level=disabled:latency=1"
    return f"{STEREO},volume={gain:.2f}dB,{resample},{limiter}"


def encode_stream(
    source: Path, target: Path, measured: Loudness, bit_rate: int = STREAM_BITRATE
) -> None:
    """Pass 2: AAC-LC at the selected bitrate, 48 kHz stereo, faststart."""
    result = _run(
        [
            tool("ffmpeg"),
            "-hide_banner",
            "-nostdin",
            "-y",
            "-i",
            str(source),
            "-map",
            "0:a:0",
            "-map_metadata",
            "-1",
            "-af",
            encode_filters(measured),
            "-ar",
            str(STREAM_SAMPLE_RATE),
            "-ac",
            "2",
            "-c:a",
            "aac",
            "-profile:a",
            "aac_low",
            "-b:a",
            str(bit_rate),
            "-movflags",
            "+faststart",
            "-f",
            "mp4",
            str(target),
        ]
    )
    _check(result, "encoding")


# --- peaks --------------------------------------------------------------------------------


type Blocks = np.ndarray[Any, np.dtype[np.float32]]


def reduce_peaks(
    blocks: Blocks, bins: int = PEAK_BINS, gain: float = 1.0, ceiling: float = 1.0
) -> list[float]:
    """`bins` max-abs values in [0, `ceiling`] from per-block maxima (short files repeat blocks).

    The stream's waveform is the original's maxima times the gain, capped at the limiter's
    ceiling (D-072): an estimate of the stream, which is not decoded again.
    """
    if blocks.size == 0:
        return [0.0] * bins
    edges = np.linspace(0, blocks.size, bins + 1).astype(np.int64)[:-1]
    peaks = np.maximum.reduceat(blocks, np.minimum(edges, blocks.size - 1))
    return [round(float(v), PEAK_DECIMALS) for v in np.clip(peaks * gain, 0.0, ceiling)]


@dataclass(frozen=True)
class Measurement:
    """What one decode of the original gives: its loudness and per-block maxima."""

    loudness: Loudness
    blocks: Blocks


def _read_blocks(pipe: IO[bytes]) -> Blocks:
    """One max-abs value per `PEAK_BLOCK` float32 samples, read in bounded chunks."""
    maxima: list[Blocks] = []
    carry = b""
    block_bytes = PEAK_BLOCK * 4
    while chunk := pipe.read(_PIPE_CHUNK):
        data = carry + chunk
        usable = len(data) - len(data) % block_bytes
        carry = data[usable:]
        if usable:
            samples = np.frombuffer(data[:usable], dtype="<f4").reshape(-1, PEAK_BLOCK)
            maxima.append(np.abs(samples).max(axis=1))
    if len(carry) >= 4:
        tail = np.frombuffer(carry[: len(carry) - len(carry) % 4], dtype="<f4")
        maxima.append(np.array([np.abs(tail).max()], dtype=np.float32))
    return np.concatenate(maxima) if maxima else np.zeros(0, dtype=np.float32)


def measure(path: Path) -> Measurement:
    """Pass 1: decode the first audio stream once, for its loudness and its waveform.

    ebur128 measures what loudnorm's own first pass does in about a fifth of the time
    (D-081). The waveform is 8 kHz mono through a pipe; stderr goes to a file, so a chatty
    decoder cannot fill a second pipe and block.
    """
    graph = (
        f"[0:a:0]{STEREO},asplit=2[loud][wave];[loud]ebur128=peak=true:framelog=verbose[measured]"
    )
    command = [
        *(tool("ffmpeg"), "-hide_banner", "-nostdin", "-nostats", "-i", str(path)),
        *("-filter_complex", graph),
        *("-map", "[measured]", "-f", "null", "-"),
        *("-map", "[wave]", "-ac", "1", "-ar", str(PEAK_SAMPLE_RATE), "-f", "f32le", "pipe:1"),
    ]
    with (
        tempfile.TemporaryFile() as log,
        subprocess.Popen(command, stdout=subprocess.PIPE, stderr=log) as process,
    ):
        assert process.stdout is not None
        timer = threading.Timer(FFMPEG_TIMEOUT_SECONDS, process.kill)
        timer.start()
        try:
            blocks = _read_blocks(process.stdout)
            code = process.wait()
        finally:
            timer.cancel()
        log.seek(0)
        stderr = log.read().decode("utf-8", "replace")
    _check(subprocess.CompletedProcess(command, code, "", stderr), "loudness measurement")
    return Measurement(parse_ebur128(stderr), blocks)


# --- cover --------------------------------------------------------------------------------


def resize_cover(source: Path, out_dir: Path) -> dict[int, Path]:
    """Square WebP covers per `COVER_SIZES`, centre-cropped; {} for an unreadable image."""
    Image.MAX_IMAGE_PIXELS = MAX_COVER_PIXELS
    try:
        with Image.open(source) as opened:
            image = ImageOps.exif_transpose(opened).convert("RGB")
    except (OSError, ValueError, Image.DecompressionBombError) as error:
        logger.info("cover not readable; dropped", error=type(error).__name__)
        return {}
    written: dict[int, Path] = {}
    for size in COVER_SIZES:
        target = out_dir / f"cover-{size}.webp"
        ImageOps.fit(image, (size, size), Image.Resampling.LANCZOS).save(
            target, "WEBP", quality=COVER_QUALITY, method=4
        )
        written[size] = target
    return written


# --- the processor ------------------------------------------------------------------------


def whole_loudness(measured: Loudness) -> float | None:
    """Pass 1's integrated loudness, None for digital silence (-inf)."""
    return measured.integrated if math.isfinite(measured.integrated) else None


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        while chunk := file.read(1 << 20):
            digest.update(chunk)
    return digest.hexdigest()


class Stages:
    """Milliseconds per named stage, summed when a stage runs more than once."""

    def __init__(self) -> None:
        self.ms: dict[str, int] = {}

    @contextmanager
    def __call__(self, name: str) -> Generator[None]:
        started = time.perf_counter()
        try:
            yield
        finally:
            self.ms[name] = self.ms.get(name, 0) + ms_since(started)


class Transcoder:
    """The `TrackProcessor` of the worker (returned by `make_processor`)."""

    def __init__(self, storage: Storage) -> None:
        self.storage = storage

    async def process(self, track: TrackToProcess) -> Outcome:
        return await asyncio.to_thread(self.process_sync, track)

    def process_sync(self, track: TrackToProcess) -> Outcome:
        with tempfile.TemporaryDirectory(prefix="watify-track-") as tmp:
            return self._process_in(track, Path(tmp))

    def _process_in(self, track: TrackToProcess, work: Path) -> Outcome:
        key = str(track.track_id)
        log = logger.bind(track_id=key)
        original = work / "original"
        stage = Stages()
        with stage("download"):
            if not self.storage.download_file(track.original_key, original):
                raise FileNotFoundError(f"the original of track {key} is missing")

        with stage("probe"):
            probed = probe(original)
        reason = probe_rejection(probed.has_audio, probed.duration_ms)
        if reason is not None:
            log.info("track rejected by ffprobe", reason=reason.value)
            return Rejected(reason)

        stream = work / "stream.m4a"
        bit_rate = stream_bit_rate(probed.codec, probed.bit_rate)
        try:
            with stage("measure"):
                measurement = measure(original)
            measured = measurement.loudness
            with stage("encode"):
                encode_stream(original, stream, measured, bit_rate)
        except UnusableAudioError as error:
            log.info("ffmpeg could not read the track", error=str(error))
            return Rejected(RejectReason.NOT_AUDIO)
        with stage("probe"):
            encoded = probe(stream)
        duration_ms = encoded.duration_ms if probed.duration_ms is None else probed.duration_ms
        if not encoded.has_audio or not duration_ms:
            return Rejected(RejectReason.NOT_AUDIO)
        if duration_ms > MAX_DURATION_MS:
            return Rejected(RejectReason.TOO_LONG)

        peaks = work / "peaks.json"
        with stage("peaks"):
            bins = reduce_peaks(
                measurement.blocks, gain=normalise_gain(measured), ceiling=LIMITER_CEILING
            )
            peaks.write_text(json.dumps(bins, separators=(",", ":")), "utf-8")

        with stage("upload"):
            files = [
                self._upload(
                    stream, "stream", stream_key(key), STREAM_CONTENT_TYPE, bit_rate=bit_rate
                ),
                self._upload(peaks, "peaks", peaks_key(key), PEAKS_CONTENT_TYPE),
            ]
        with stage("covers"):
            files += self._covers(track, work)
        log.info(
            "track transcoded",
            duration_ms=duration_ms,
            input_lufs=measured.integrated,
            stream_bit_rate=bit_rate,
            stream_bytes=files[0].size_bytes,
        )
        return Ready(
            duration_ms=duration_ms,
            files=files,
            original_loudness_lufs=whole_loudness(measured),
            stage_ms=stage.ms,
        )

    def _upload(
        self,
        path: Path,
        kind: Literal["stream", "peaks", "cover"],
        storage_key: str,
        content_type: str,
        variant: str | None = None,
        *,
        bit_rate: int | None = None,
    ) -> StoredFile:
        self.storage.upload_file(path, storage_key, content_type)
        return StoredFile(
            kind,
            storage_key,
            variant=variant,
            size_bytes=path.stat().st_size,
            sha256=sha256_of(path),
            bit_rate=bit_rate,
        )

    def _covers(self, track: TrackToProcess, work: Path) -> list[StoredFile]:
        """Resize the uploaded cover, then delete it; an earlier attempt's covers count."""
        key = str(track.track_id)
        uploaded = work / "cover-original"
        if self.storage.download_file(track.cover_upload_key, uploaded):
            files = [
                self._upload(path, "cover", cover_key(key, size), COVER_CONTENT_TYPE, str(size))
                for size, path in resize_cover(uploaded, work).items()
            ]
            self.storage.delete(track.cover_upload_key)
            return files
        # A retry after the upload was already resized and deleted.
        return [
            StoredFile("cover", cover_key(key, size), variant=str(size), size_bytes=found)
            for size in COVER_SIZES
            if (found := self.storage.head(cover_key(key, size))) is not None
        ]
