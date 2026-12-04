"""The Essentia analyzer on the fixtures (#11 Done when).

- Click tracks at 90, 120, 128 and 174 BPM: BPM within ± 2, or half or double with the
  octave flag set (`tempo_matches`).
- Each CC0 genre fixture listed in `tests/fixtures/LICENSES.md` gets the top-level genre
  recorded for it there.
- Every result names its analyzer, model id and model version, and carries a 1280-d
  embedding and 3 styles.

Needs essentia-tensorflow (`uv sync --group analysis`, Linux x86_64 or macOS), the model
files in ANALYZER_MODELS_DIR (`python -m watify.analysis.models DIR`) and ffmpeg. CI's
backend job has all three and sets WATIFY_REQUIRE_INTEGRATION=1, so these tests can never
quietly skip there.
"""

import importlib.util
import re
import shutil
import wave
from pathlib import Path

import pytest

from tests.conftest import make_settings
from tests.fixtures.generate import CLICK_BPMS, SAMPLE_RATE, click_samples
from watify.analysis import models
from watify.analysis.base import TOP_LEVEL_GENRES, AnalysisResult, Analyzer, tempo_matches
from watify.analysis.registry import make_analyzer

FIXTURES = Path(__file__).parent.parent / "fixtures"
LICENSES = FIXTURES / "LICENSES.md"
# A row of the fixture table: | `cc0/file.ogg` | source | licence | Expected genre |
_ROW = re.compile(
    r"^\|\s*`(?P<file>cc0/[^`]+)`\s*\|(?P<source>[^|]+)\|(?P<licence>[^|]+)\|"
    r"\s*(?P<genre>[^|]+?)\s*\|\s*$"
)


def genre_fixtures() -> list[tuple[str, str, str]]:
    """(file, licence, expected genre) for every CC0 clip in LICENSES.md."""
    rows: list[tuple[str, str, str]] = []
    for line in LICENSES.read_text(encoding="utf-8").splitlines():
        match = _ROW.match(line)
        if match:
            rows.append((match["file"], match["licence"].strip(), match["genre"]))
    return rows


def _models_dir() -> Path:
    return make_settings().analyzer_models_dir


def _missing() -> str | None:
    if importlib.util.find_spec("essentia") is None:
        return "needs essentia-tensorflow (uv sync --group analysis; Linux x86_64 or macOS)"
    if models.problems(_models_dir()):
        return f"needs the model files in {_models_dir()} (python -m watify.analysis.models DIR)"
    if shutil.which("ffmpeg") is None or shutil.which("ffprobe") is None:
        return "needs ffmpeg and ffprobe on PATH"
    return None


@pytest.fixture(scope="module")
def analyzer() -> Analyzer:
    missing = _missing()
    if missing:
        pytest.skip(missing)
    return make_analyzer(make_settings())


def write_wav(path: Path, samples: list[int]) -> Path:
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(SAMPLE_RATE)
        out.writeframes(b"".join(s.to_bytes(2, "little", signed=True) for s in samples))
    return path


def report(request: pytest.FixtureRequest, line: str) -> None:
    """Print a result in the test log, past pytest's output capture."""
    reporter = request.config.pluginmanager.get_plugin("terminalreporter")
    if reporter is not None:
        reporter.write_line(line)


def summary(result: AnalysisResult) -> str:
    styles = ", ".join(f"{s.genre}---{s.style} {s.score:.2f}" for s in result.styles)
    return (
        f"bpm={result.bpm} octave_flag={result.octave_flag} confidence={result.bpm_confidence} "
        f"key={result.key} {result.scale} top_genre={result.top_genre} styles=[{styles}] "
        f"analysis_ms={result.analysis_ms} stages={result.stage_ms}"
    )


def check_complete(analyzer: Analyzer, result: AnalysisResult) -> None:
    assert analyzer.name and analyzer.model_id and analyzer.model_version
    assert result.embedding is not None and len(result.embedding) == 1280
    assert len(result.styles) == 3
    assert result.top_genre in TOP_LEVEL_GENRES
    assert result.analysis_ms > 0
    assert result.scale in ("major", "minor", None)


def test_the_fixture_table_lists_cc0_clips_that_exist() -> None:
    rows = genre_fixtures()
    assert len({genre for _, _, genre in rows}) >= 3, "at least three top-level genres"
    for file, licence, genre in rows:
        assert (FIXTURES / file).is_file(), file
        assert "CC0" in licence, file
        assert genre in TOP_LEVEL_GENRES, genre


@pytest.mark.parametrize("bpm", CLICK_BPMS)
def test_click_track_bpm(
    analyzer: Analyzer, tmp_path: Path, bpm: int, request: pytest.FixtureRequest
) -> None:
    # The click tracks of tests/fixtures/generate.py: 30 s, a 15 ms burst on every beat.
    result = analyzer.analyze(write_wav(tmp_path / f"click_{bpm}bpm.wav", click_samples(bpm)))
    report(request, f"click {bpm} BPM: {summary(result)}")
    assert tempo_matches(result, bpm), summary(result)
    check_complete(analyzer, result)


def test_a_long_track_is_analysed_on_bounded_windows(
    analyzer: Analyzer, tmp_path: Path, request: pytest.FixtureRequest
) -> None:
    path = write_wav(tmp_path / "click_128bpm_long.wav", click_samples(128, seconds=150))
    result = analyzer.analyze(path)
    report(request, f"click 128 BPM, 150 s: {summary(result)}")
    assert tempo_matches(result, 128), summary(result)
    check_complete(analyzer, result)


@pytest.mark.parametrize(("file", "expected"), [(f, g) for f, _, g in genre_fixtures()])
def test_cc0_clip_gets_its_recorded_genre(
    analyzer: Analyzer, file: str, expected: str, request: pytest.FixtureRequest
) -> None:
    result = analyzer.analyze(FIXTURES / file)
    report(request, f"{file} (expected {expected}): {summary(result)}")
    check_complete(analyzer, result)
    assert result.top_genre == expected, summary(result)
