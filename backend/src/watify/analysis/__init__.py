"""Audio analysis (#11, D-005, D-045): BPM, key, loudness, genre and style, an embedding.

- `watify.analysis.base`: the `Analyzer` protocol, `AnalysisResult` and the pure rules
  that combine raw estimates (tempo, key, styles, windows). No Essentia here.
- `watify.analysis.registry`: `make_analyzer(settings)` picks the analyzer whose
  `model_version` is `ACTIVE_ANALYZER_VERSION`.
- `watify.analysis.essentia_analyzer`: `EssentiaAnalyzer`, the only module that imports
  Essentia (AGPL code, CC BY-NC-SA weights: non-commercial only, D-005).
- `watify.analysis.models`: the model files, pinned by SHA-256, and their download into
  `ANALYZER_MODELS_DIR` (`/models` in the worker image).
- `python -m watify.analysis`: load the active analyzer and analyse a generated click
  track; the worker image runs it at build time.
"""
