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


def test_parse_ebur128_reads_the_summary() -> None:
    measured = transcode.parse_ebur128(EBUR128_STDERR)
    assert measured == transcode.Loudness(
        integrated=-23.7, true_peak=-4.4, lra=2.3, threshold=-33.9
    )
    with pytest.raises(transcode.UnusableAudioError):
        transcode.parse_ebur128("no summary here")


def test_normalise_filter_uses_the_measurement_and_skips_silence() -> None:
    measured = transcode.parse_ebur128(EBUR128_STDERR)
    loudnorm = transcode.normalise_filter(measured)
    assert loudnorm is not None
    assert loudnorm.startswith("loudnorm=I=-14.0:TP=-1.0:")
    assert "measured_I=-23.70" in loudnorm and "linear=true" in loudnorm
    assert transcode.normalise_gain(measured) == pytest.approx(10 ** (9.7 / 20))
    silent = transcode.parse_ebur128(SILENT_STDERR)
    assert math.isinf(silent.integrated)
    assert transcode.whole_loudness(silent) is None
    assert transcode.normalise_filter(silent) is None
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
