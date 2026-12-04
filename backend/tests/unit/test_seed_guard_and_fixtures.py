import wave
from pathlib import Path

import pytest

from tests.fixtures.generate import CLICK_BPMS, CLICK_SECONDS, SAMPLE_RATE, click_samples, generate
from watify.seed import check_not_production


def test_production_is_refused() -> None:
    with pytest.raises(SystemExit):
        check_not_production("production", None, force=False)
    with pytest.raises(SystemExit):
        check_not_production("local", "main", force=False)
    check_not_production("local", "dev-kc", force=False)
    check_not_production("production", None, force=True)


@pytest.mark.parametrize("bpm", CLICK_BPMS)
def test_click_track_has_the_beats_of_its_bpm(bpm: int) -> None:
    samples = click_samples(bpm)
    onsets = 0
    last_loud = -10_000
    for i, sample in enumerate(samples):
        if abs(sample) > 5000:
            if i - last_loud > 1000:
                onsets += 1
            last_loud = i
    expected = int(CLICK_SECONDS * bpm / 60)
    assert abs(onsets - expected) <= 1


def test_generate_writes_the_fixture_files(tmp_path: Path) -> None:
    files = generate(tmp_path)
    for bpm in CLICK_BPMS:
        with wave.open(str(files[f"click_{bpm}bpm.wav"])) as clip:
            assert clip.getframerate() == SAMPLE_RATE
            assert clip.getnframes() == CLICK_SECONDS * SAMPLE_RATE
    with wave.open(str(files["long_20min.wav"])) as long:
        assert long.getnframes() / long.getframerate() > 20 * 60
