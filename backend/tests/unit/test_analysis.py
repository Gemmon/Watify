"""The analyzer interface without Essentia (#11): combining rules, registry, models, purity."""

import ast
import hashlib
import importlib
import json
import subprocess
import sys
from dataclasses import replace
from pathlib import Path

import pytest

from tests.conftest import make_settings
from tests.fake_analyzer import FakeAnalyzer, fake_result
from watify.analysis import models
from watify.analysis.base import (
    TOP_LEVEL_GENRES,
    combine_tempo,
    mean_loudness,
    median,
    pick_key,
    plan_windows,
    tempo_matches,
    top_styles,
)
from watify.analysis.essentia_analyzer import EssentiaAnalyzer
from watify.analysis.registry import UnknownAnalyzerError, analyzer_for, make_analyzer
from watify.tracks.analyze import EMBEDDING_UPSERTS, analysis_record, vector_literal
from watify.tracks.transcode import Loudness, whole_loudness


def test_agreeing_estimates_keep_the_finer_bpm() -> None:
    tempo = combine_tempo(127.8, 4.0, 128.0, 0.9)
    assert tempo.bpm == 127.8 and not tempo.octave_flag
    assert tempo.confidence == pytest.approx((4.0 / 5.32 + 0.9) / 2, abs=1e-3)


def test_half_or_double_time_sets_the_octave_flag_and_keeps_tempocnn() -> None:
    doubled = combine_tempo(174.2, 3.0, 87.0, 0.8)
    assert doubled.bpm == 87.0 and doubled.octave_flag
    halved = combine_tempo(60.1, 3.0, 120.0, 0.8)
    assert halved.bpm == 120.0 and halved.octave_flag
    assert halved.confidence is not None and halved.confidence < 0.5


def test_disagreeing_estimates_take_the_more_confident_one() -> None:
    tempo = combine_tempo(100.0, 5.0, 150.0, 0.2)
    assert tempo.bpm == 100.0 and not tempo.octave_flag
    assert combine_tempo(100.0, 0.5, 150.0, 0.9).bpm == 150.0


def test_one_or_no_usable_estimate() -> None:
    assert combine_tempo(None, None, 90.0, 0.7).bpm == 90.0
    assert combine_tempo(0.0, 0.0, 90.0, 0.7).bpm == 90.0
    assert combine_tempo(140.0, 2.66, float("nan"), None).confidence == 0.5
    none = combine_tempo(0.0, 0.0, None, None)
    assert none.bpm is None and none.confidence is None and not none.octave_flag


def test_tempo_matches_is_the_acceptance_rule() -> None:
    assert tempo_matches(fake_result(bpm=121.9), 120)
    assert not tempo_matches(fake_result(bpm=122.5), 120)
    half = fake_result(bpm=87.0)
    assert not tempo_matches(half, 174)  # half time without the flag does not count
    flagged = replace(half, octave_flag=True)
    assert tempo_matches(flagged, 174) and tempo_matches(flagged, 43.5)
    assert not tempo_matches(replace(half, bpm=None), 87)


def test_median() -> None:
    assert median([3.0, 1.0, 2.0]) == 2.0
    assert median([4.0, 1.0, 2.0, 3.0]) == 2.5
    assert median([float("nan")]) is None


def test_pick_key_sums_strength_over_windows() -> None:
    estimates = [("A", "minor", 0.6), ("C", "major", 0.7), ("A", "minor", 0.5)]
    assert pick_key(estimates) == ("A", "minor")
    assert pick_key([("", "major", 0.9), ("D", "dorian", 1.0)]) == (None, None)


def test_top_styles_split_discogs_labels() -> None:
    labels = ["Rock---Punk", "Electronic---Techno", "Jazz---Bop", "Non-Music---Field Recording"]
    styles = top_styles(labels, [0.2, 0.9, 0.5, 0.1])
    assert [(s.genre, s.style, s.score) for s in styles] == [
        ("Electronic", "Techno", 0.9),
        ("Jazz", "Bop", 0.5),
        ("Rock", "Punk", 0.2),
    ]
    with pytest.raises(ValueError, match="unknown top-level genre"):
        top_styles(["Polka---Fast"], [1.0])
    with pytest.raises(ValueError, match="labels"):
        top_styles(labels, [1.0])


def test_result_top_genre_is_the_top_styles_genre() -> None:
    result = fake_result()
    assert (result.top_genre, result.top_style) == ("Electronic", "Techno")
    assert len(TOP_LEVEL_GENRES) == 15


def test_mean_loudness_averages_energy() -> None:
    assert mean_loudness([-10.0]) == -10.0
    mixed = mean_loudness([-10.0, -20.0])
    assert mixed is not None and -13.0 < mixed < -12.0
    assert mean_loudness([float("-inf")]) is None


def test_plan_windows_bounds_long_tracks() -> None:
    assert plan_windows(None) == [(0.0, None)]
    assert plan_windows(90.0) == [(0.0, None)]
    windows = plan_windows(240.0)
    assert windows == [(25.0, 30.0), (105.0, 30.0), (185.0, 30.0)]
    tight = plan_windows(91.0)
    assert all(0 <= start <= 61.0 for start, _ in tight)
    assert sum(length or 0 for _, length in plan_windows(1200.0)) == 90.0


def test_the_registry_selects_by_active_analyzer_version(tmp_path: Path) -> None:
    analyzer = make_analyzer(make_settings(analyzer_models_dir=tmp_path))
    assert isinstance(analyzer, EssentiaAnalyzer)
    assert (analyzer.name, analyzer.model_id, analyzer.model_version) == (
        "essentia",
        "discogs-effnet-bs64-1",
        "1",
    )
    assert analyzer_for("1", tmp_path) is analyzer  # built once per process
    assert analyzer.model_id in EMBEDDING_UPSERTS
    with pytest.raises(UnknownAnalyzerError, match="'9'"):
        make_analyzer(make_settings(active_analyzer_version="9"))


def test_essentia_refuses_missing_models_before_importing_essentia(tmp_path: Path) -> None:
    with pytest.raises(RuntimeError, match="missing"):
        EssentiaAnalyzer(tmp_path).load()


def test_essentia_is_imported_only_by_the_analyzer_module() -> None:
    """D-005: every Essentia import stays inside `watify.analysis.essentia_analyzer`."""
    package = importlib.import_module("watify")
    assert package.__file__ is not None
    root = Path(package.__file__).parent
    allowed = root / "analysis" / "essentia_analyzer.py"
    for path in root.rglob("*.py"):
        for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
            if isinstance(node, ast.Import):
                names = [alias.name for alias in node.names]
            elif isinstance(node, ast.ImportFrom) and node.module:
                names = [node.module]
            elif isinstance(node, ast.Call) and ast.unparse(node.func).endswith(
                ("import_module", "__import__")
            ):
                names = [ast.unparse(arg).strip("'\"") for arg in node.args[:1]]
            else:
                continue
            uses = any(name.split(".")[0] == "essentia" for name in names)
            assert not uses or path == allowed, path


def test_the_self_test_imports_without_the_api_modules() -> None:
    """`python -m watify.analysis` runs alone in the image build: no circular import."""
    code = "import watify.analysis.__main__, watify.analysis.essentia_analyzer, sys; "
    code += "assert 'watify.tracks.service' not in sys.modules"
    result = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True)
    assert result.returncode == 0, result.stderr


def test_model_files_are_checked_against_their_pinned_hashes(tmp_path: Path) -> None:
    assert len(models.problems(tmp_path)) == len(models.MODEL_FILES)
    assert models.main(["--check", str(tmp_path)]) == 1
    wrong = tmp_path / models.TEMPOCNN.name
    wrong.write_bytes(b"x" * models.TEMPOCNN.size)
    assert f"{models.TEMPOCNN.name}: does not match its pinned SHA-256" in models.problems(tmp_path)
    assert models.sha256_of(wrong) == hashlib.sha256(wrong.read_bytes()).hexdigest()
    assert models.main([]) == 2


def test_the_analysis_records_the_analyzer_and_the_whole_originals_loudness(
    tmp_path: Path,
) -> None:
    fake = FakeAnalyzer()
    original = tmp_path / "original"
    measured = Loudness(-11.25, true_peak=-0.5, lra=6.0, threshold=-21.0, target_offset=0)
    record = analysis_record(fake, original, whole_loudness(measured), {"download": 7})
    assert fake.seen == [original]
    assert (record.analyzer, record.model_id, record.model_version) == (
        "fake",
        "discogs-effnet-bs64-1",
        "1",
    )
    assert record.result.loudness_lufs == -11.25
    assert record.stage_ms == {"download": 7}
    # Silence measures -inf: nothing stored, so the analyzer's own estimate stays.
    silent = Loudness(float("-inf"), float("-inf"), 0.0, -70.0, 0.0)
    assert whole_loudness(silent) is None
    record = analysis_record(fake, original, whole_loudness(silent))
    assert record.result.loudness_lufs == fake_result().loudness_lufs


def test_vector_literal_is_pgvector_text() -> None:
    assert vector_literal([0.5, 1, -0.25]) == "[0.5,1.0,-0.25]"
    assert json.loads(vector_literal(fake_result().embedding or [])) == pytest.approx(
        list(fake_result().embedding or [])
    )
