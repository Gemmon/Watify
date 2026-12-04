"""A fake `Analyzer` for pipeline and storage tests: no Essentia, no models, no ffmpeg."""

from dataclasses import dataclass, field
from pathlib import Path

from watify.analysis.base import AnalysisResult, StyleScore

EMBEDDING_DIMENSIONS = 1280


def fake_result(bpm: float = 124.0, *, embedding: bool = True) -> AnalysisResult:
    return AnalysisResult(
        bpm=bpm,
        bpm_confidence=0.9,
        octave_flag=False,
        key="A",
        scale="minor",
        loudness_lufs=-9.5,
        styles=(
            StyleScore("Electronic", "Techno", 0.81),
            StyleScore("Electronic", "Minimal", 0.42),
            StyleScore("Electronic", "Tech House", 0.2),
        ),
        embedding=[(i % 7) / 7 for i in range(EMBEDDING_DIMENSIONS)] if embedding else None,
        analysis_ms=1234,
    )


@dataclass
class FakeAnalyzer:
    name: str = "fake"
    model_id: str = "discogs-effnet-bs64-1"
    model_version: str = "1"
    result: AnalysisResult = field(default_factory=fake_result)
    seen: list[Path] = field(default_factory=list[Path])

    def analyze(self, path: Path) -> AnalysisResult:
        self.seen.append(path)
        return self.result
