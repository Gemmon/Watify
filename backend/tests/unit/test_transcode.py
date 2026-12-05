"""Pure parts of the transcoder (#10): probe rules, loudnorm parsing, peak bins."""

import math

import numpy as np
import pytest

from tests.conftest import make_settings
from watify import queue
from watify.domain.tracks import MAX_DURATION_MS, RejectReason, probe_rejection
from watify.storage import Storage
from watify.tracks import transcode
from watify.tracks.processing import make_processor

LOUDNORM_STDERR = """
[Parsed_loudnorm_1 @ 0x5581]
{
	"input_i" : "-23.71",
	"input_tp" : "-4.39",
	"input_lra" : "2.30",
	"input_thresh" : "-33.89",
	"output_i" : "-14.07",
	"output_tp" : "-1.00",
	"output_lra" : "1.90",
	"output_thresh" : "-24.20",
	"normalization_type" : "dynamic",
	"target_offset" : "0.07"
}
"""


def test_probe_rejection() -> None:
    assert probe_rejection(False, 1000) is RejectReason.NOT_AUDIO
    assert probe_rejection(True, 0) is RejectReason.NOT_AUDIO
    assert probe_rejection(True, MAX_DURATION_MS + 1) is RejectReason.TOO_LONG
    assert probe_rejection(True, MAX_DURATION_MS) is None
    assert probe_rejection(True, None) is None


def test_parse_loudnorm_reads_the_last_json_block() -> None:
    measured = transcode.parse_loudnorm('{ "other": 1 }' + LOUDNORM_STDERR)
    assert measured.integrated == -23.71
    assert measured.true_peak == -4.39
    assert measured.target_offset == 0.07
    with pytest.raises(transcode.UnusableAudioError):
        transcode.parse_loudnorm("no json here")


def test_normalise_filter_uses_the_measurement_and_skips_silence() -> None:
    measured = transcode.parse_loudnorm(LOUDNORM_STDERR)
    loudnorm = transcode.normalise_filter(measured)
    assert loudnorm is not None
    assert loudnorm.startswith("loudnorm=I=-14.0:TP=-1.0:")
    assert "measured_I=-23.71" in loudnorm and "linear=true" in loudnorm
    silent = transcode.parse_loudnorm(LOUDNORM_STDERR.replace('"-23.71"', '"-inf"'))
    assert math.isinf(silent.integrated)
    assert transcode.normalise_filter(silent) is None


def test_reduce_peaks_gives_a_thousand_bins() -> None:
    blocks = np.linspace(0, 1, 50_000, dtype=np.float32)
    peaks = transcode.reduce_peaks(blocks)
    assert len(peaks) == 1000
    assert peaks[-1] == 1.0 and peaks == sorted(peaks)
    # Fewer blocks than bins: blocks repeat. Values are clipped to 1; nothing is silence.
    short = transcode.reduce_peaks(np.array([0.5, 2.0], dtype=np.float32), 4)
    assert short == [0.5, 0.5, 1.0, 1.0]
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
