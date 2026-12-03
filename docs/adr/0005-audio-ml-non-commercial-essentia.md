# D-005. Audio-ML licensing: non-commercial MVP with Essentia models behind a pluggable analyzer

- Status: accepted
- Date: 2026-11-22
- Decided by: user (research: results/audio-ml-researcher.md sections 1-3)
- Log: [decisions log](../decisions-log.md)

## Context

The most accurate open music-tagging stack (Essentia code, Discogs-EffNet and MAEST weights) is AGPL-3.0 code with CC BY-NC-SA 4.0 weights: not usable commercially without a licence from UPF/MTG. Commercial-safe options (librosa, Beat This!, LAION-CLAP) are weaker for genre.

## Decision

Audio-ML licensing: Watify is a non-commercial MVP; use Essentia + Discogs-EffNet models for genre, embeddings and tempo, behind a pluggable analyzer that records model id and version. Swap to permissive models (librosa/Beat This!, LAION-CLAP) or buy the UPF licence before any monetisation.

## Reason

Essentia/MAEST weights are CC BY-NC-SA 4.0 and Essentia code is AGPL-3.0: fine non-commercially and the most accurate open genre stack (400 Discogs styles under 15 genres). The pluggable analyzer keeps the swap cheap.

## Alternatives considered

- Commercial-safe stack from day one (CLAP zero-shot genre: 51-71% on GTZAN)
- Undecided, permissive-first

## Consequences

- Tempo: Essentia RhythmExtractor2013 and/or TempoCNN with a confidence value; key and loudness from Essentia extractors.
- Genre: Discogs-EffNet embeddings + Genre Discogs400 head; the 15 top-level Discogs genres group the catalogue, top-3 styles are stored with scores.
- Every analysis row stores analyzer, model_id and model_version, so a new model can be backfilled next to the old one.
- essentia-tensorflow wheels: latest release ships CPython 3.14 for Linux x86_64 only (no Linux arm64): the worker image is x86_64 (verified in the free-tier spike).
- A licensing review issue must close before Watify opens beyond the team or earns money.

## Sources

- [results/audio-ml-researcher.md](../../results/audio-ml-researcher.md)
- <https://essentia.upf.edu/licensing_information.html>
- <https://essentia.upf.edu/models.html>
