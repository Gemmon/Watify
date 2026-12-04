"""Which analyzer runs: the one whose `model_version` is ACTIVE_ANALYZER_VERSION (D-033).

A new analyzer gets a new version here; the backfill (#13) runs it beside the old one,
then ACTIVE_ANALYZER_VERSION moves reads to it. Analyzers are built once per process,
because loading models takes about a second and the worker builds a processor per job.
"""

from collections.abc import Callable
from functools import cache
from pathlib import Path
from typing import Final

from watify.analysis.base import Analyzer
from watify.settings import Settings


def _essentia(models_dir: Path) -> Analyzer:
    from watify.analysis.essentia_analyzer import EssentiaAnalyzer

    return EssentiaAnalyzer(models_dir)


ANALYZERS: Final[dict[str, Callable[[Path], Analyzer]]] = {"1": _essentia}


class UnknownAnalyzerError(ValueError):
    """ACTIVE_ANALYZER_VERSION names no analyzer in the registry."""


@cache
def analyzer_for(version: str, models_dir: Path) -> Analyzer:
    factory = ANALYZERS.get(version)
    if factory is None:
        known = ", ".join(sorted(ANALYZERS))
        raise UnknownAnalyzerError(f"no analyzer has version {version!r} (known: {known})")
    analyzer = factory(models_dir)
    if analyzer.model_version != version:
        raise UnknownAnalyzerError(f"analyzer {analyzer.name} is not version {version!r}")
    return analyzer


def make_analyzer(settings: Settings) -> Analyzer:
    """The active analyzer; Essentia and its models load on its first `analyze`."""
    return analyzer_for(settings.active_analyzer_version, settings.analyzer_models_dir)
