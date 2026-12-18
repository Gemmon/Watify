import importlib
import wave
from pathlib import Path

import pytest

from tests.fixtures.generate import CLICK_BPMS, CLICK_SECONDS, SAMPLE_RATE, click_samples, generate
from watify.seed import CURRENT_TERMS_SQL, check_not_production, main


def test_production_is_refused() -> None:
    with pytest.raises(SystemExit):
        check_not_production("production", None, force=False)
    with pytest.raises(SystemExit):
        check_not_production("local", "main", force=False)
    check_not_production("local", "dev-kc", force=False)
    check_not_production("production", None, force=True)


@pytest.mark.parametrize("weak", ["short", "", "alllowercase1!", "NoDigitsHere!", "NoSymbol123"])
def test_a_weak_seed_password_is_refused_before_the_database(
    weak: str, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    # No database to reach: the refusal must come before Settings or the engine.
    monkeypatch.setenv("DATABASE_URL", "postgresql+psycopg://nobody@127.0.0.1:1/none")
    with pytest.raises(SystemExit) as refused:
        main(["--password", weak])
    assert refused.value.code == 2  # argparse's usage error
    error = capsys.readouterr().err
    assert "the seed password needs" in error
    if weak:
        assert weak not in error  # the password is never printed


def test_a_weak_seed_password_from_the_environment_is_refused(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("SEED_PASSWORD", "weakpass")
    with pytest.raises(SystemExit) as refused:
        main([])
    assert refused.value.code == 2


def test_the_seed_reads_the_same_current_terms_as_the_accounts_service() -> None:
    # watify.accounts.service imports watify.api.problems, and importing it first is circular.
    importlib.import_module("watify.api")
    service = importlib.import_module("watify.accounts.service")
    assert service.CURRENT_TERMS_SQL == CURRENT_TERMS_SQL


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
