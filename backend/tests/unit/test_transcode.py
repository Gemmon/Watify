"""Pure parts of the transcoder (#10): probe rules, loudness parsing, peak bins."""

import math

import numpy as np
import pytest

from tests.conftest import make_settings
from watify import queue
from watify.domain.tracks import MAX_DURATION_MS, RejectReason, probe_rejection
from watify.storage import Storage
from watify.tracks import transcode
from watify.tracks.processing import make_processor

EBUR128_STDERR = """
  Duration: 00:04:00.00, bitrate: 1411 kb/s
[Parsed_ebur128_2 @ 0x5581] Summary:

  Integrated loudness:
    I:         -23.7 LUFS
    Threshold: -33.9 LUFS

  Loudness range:
    LRA:         2.3 LU
    Threshold: -43.8 LUFS
    LRA low:   -25.1 LUFS
    LRA high:  -22.8 LUFS

  True peak:
    Peak:       -4.4 dBFS
"""
SILENT_STDERR = EBUR128_STDERR.replace("-23.7", "-70.0").replace("-4.4", "-inf")


def test_probe_rejection() -> None:
    assert probe_rejection(False, 1000) is RejectReason.NOT_AUDIO
    assert probe_rejection(True, 0) is RejectReason.NOT_AUDIO
    assert probe_rejection(True, MAX_DURATION_MS + 1) is RejectReason.TOO_LONG
    assert probe_rejection(True, MAX_DURATION_MS) is None
    assert probe_rejection(True, None) is None


@pytest.mark.parametrize(
    ("codec", "source_rate", "target_rate"),
    [
        ("mp3", 96_000, 128_000),
        ("mp3", 128_000, 128_000),
        ("aac", 159_999, 128_000),
        ("aac", 160_000, 160_000),
        ("mp3", 192_000, 160_000),
        ("opus", 32_000, 128_000),
        ("vorbis", 112_000, 128_000),
        ("wmav2", 112_000, 128_000),
        ("flac", 100_000, 160_000),
        ("alac", 100_000, 160_000),
        ("pcm_s16le", 100_000, 160_000),
        ("pcm_s24be", 100_000, 160_000),
        ("wav", 100_000, 160_000),
        ("aiff", 100_000, 160_000),
        ("wavpack", 100_000, 160_000),
        ("ape", 100_000, 160_000),
        ("mp3", None, 160_000),
        ("mp3", 0, 160_000),
        ("mp3", -1, 160_000),
        (None, 96_000, 160_000),
    ],
)
def test_stream_bit_rate(codec: str | None, source_rate: int | None, target_rate: int) -> None:
    assert transcode.stream_bit_rate(codec, source_rate) == target_rate


def test_parse_ebur128_reads_the_summary() -> None:
    measured = transcode.parse_ebur128(EBUR128_STDERR)
    assert measured == transcode.Loudness(integrated=-23.7, true_peak=-4.4)
    with pytest.raises(transcode.UnusableAudioError):
        transcode.parse_ebur128("no summary here")


def test_one_gain_and_a_limiter_reach_the_target_and_silence_is_left_alone() -> None:
    measured = transcode.parse_ebur128(EBUR128_STDERR)
    assert transcode.encode_filters(measured) == (
        "aformat=channel_layouts=stereo,volume=9.70dB,aresample=48000,"
        "alimiter=limit=0.84:level=disabled:latency=1"
    )
    assert transcode.normalise_gain(measured) == pytest.approx(10 ** (9.7 / 20))
    silent = transcode.parse_ebur128(SILENT_STDERR)
    assert math.isinf(silent.integrated)
    assert transcode.whole_loudness(silent) is None
    assert transcode.encode_filters(silent) == "aformat=channel_layouts=stereo,aresample=48000"
    assert transcode.normalise_gain(silent) == 1.0


def test_an_upload_is_made_playable_before_tracks_are_analysed() -> None:
    process = queue.find_task("tracks.process_track").priority
    analyse = queue.find_task("tracks.analyze_track").priority
    backfill = queue.find_task("analysis.backfill").priority
    assert process > analyse > backfill


def test_reduce_peaks_gives_a_thousand_bins() -> None:
    blocks = np.linspace(0, 1, 50_000, dtype=np.float32)
    peaks = transcode.reduce_peaks(blocks)
    assert len(peaks) == 1000
    assert peaks[-1] == 1.0 and peaks == sorted(peaks)
    # Fewer blocks than bins: blocks repeat. Values are clipped to 1; nothing is silence.
    short = transcode.reduce_peaks(np.array([0.5, 2.0], dtype=np.float32), 4)
    assert short == [0.5, 0.5, 1.0, 1.0]
    assert transcode.reduce_peaks(np.array([0.2, 0.8], dtype=np.float32), 2, gain=2) == [0.4, 1.0]
    assert transcode.reduce_peaks(np.zeros(0, dtype=np.float32), 3) == [0.0, 0.0, 0.0]
    # A quiet master with a large gain stops at the limiter's ceiling, as the stream does.
    loud = transcode.reduce_peaks(
        np.array([0.1, 0.5], dtype=np.float32), 2, gain=3.16, ceiling=0.84
    )
    assert loud == [0.316, 0.84]


def test_the_worker_has_a_processor_and_the_periodic_jobs() -> None:
    settings = make_settings()
    assert isinstance(make_processor(settings, Storage(settings)), transcode.Transcoder)
    kinds = {job.kind for job in queue.PERIODIC_JOBS}
    assert {
        "tracks.requeue_uploaded",
        "tracks.requeue_unanalysed",
        "tracks.delete_expired_originals",
    } <= kinds
    for kind in kinds:
        assert queue.find_task(kind).name == kind


def test_a_missing_tool_is_reported(monkeypatch: pytest.MonkeyPatch) -> None:
    def which(name: str) -> None:
        del name

    monkeypatch.setattr(transcode.shutil, "which", which)
    with pytest.raises(transcode.ToolMissingError):
        transcode.tool("ffmpeg")
