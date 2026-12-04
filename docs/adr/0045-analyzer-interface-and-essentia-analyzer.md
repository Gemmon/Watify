# D-045. Analyzer interface, Essentia analyzer and how its estimates are combined

- Status: proposed
- Date: 2026-12-04
- Decided by: proposed by the worker for #11 (claude-code); waits for the user's review
- Log: [decisions log](../decisions-log.md)

## Context

#11 builds the `Analyzer` interface and the Essentia analyzer (plan.md § 5, D-005). [The audio pipeline](../architecture/audio-pipeline.md) left four questions open: how the two BPM estimates are combined and when `octave_flag` is set, how the top-level genre follows from the styles, which audio `loudness_lufs` is measured on, and whether the first analysis reads the original or the stream. Two facts shape the install: `essentia-tensorflow` 2.1b6.dev1438 has wheels only for CPython 3.14 on Linux x86_64 and macOS (checked on PyPI on 2026-12-04, as the spike found), so it cannot be a plain dependency of a project developed on Windows; and the models expect 16 kHz (Discogs-EffNet) and 11,025 Hz (TempoCNN) while RhythmExtractor2013 and KeyExtractor run at 44.1 kHz ([spike 001](../spikes/001-free-tier.md)).

## Decision

- Interface: `watify.analysis.base.Analyzer` (`name`, `model_id`, `model_version`, `analyze(path) -> AnalysisResult`); `watify.analysis.registry` maps `ACTIVE_ANALYZER_VERSION` to an analyzer, built once per process. Version `"1"` is `EssentiaAnalyzer` (`name` `essentia`, `model_id` `discogs-effnet-bs64-1`). The embedding table is chosen by `model_id` (`track_embeddings_discogs_effnet`).
- Install: `essentia-tensorflow==2.1b6.dev1438` is in a uv dependency group `analysis`, with the marker `(sys_platform == 'linux' and platform_machine == 'x86_64') or sys_platform == 'darwin'`. The worker image and CI's backend job install it with `uv sync --group analysis`; the API image and Windows machines do not. The worker image adds `libatomic1`. Essentia is imported (with `importlib`) only inside `watify.analysis.essentia_analyzer`, when the models load; a unit test fails on any other Essentia import.
- Models: `watify.analysis.models` lists the four files (Discogs-EffNet, Genre Discogs400 and its labels, TempoCNN `deepsquare-k16-3`) with their SHA-256 and size; `python -m watify.analysis.models DIR` downloads and verifies them. The worker image runs it into `/models` at build time, then runs `python -m watify.analysis`, which analyses a generated 120 BPM click track and fails the build on a wrong result. CI caches the files by the hash of that module. `ANALYZER_MODELS_DIR` (default `/models`) says where they are.
- What is analysed: the original, in the worker's processing job, after the stream and peaks. ffmpeg decodes each window once to 44.1 kHz mono; Essentia resamples that buffer to 16 kHz and 11,025 Hz. Up to 90 s the whole file is one window; longer tracks get three 30 s windows centred at 1/6, 3/6 and 5/6 of the track. Shorter audio is zero-padded to one model patch (3 s for Discogs-EffNet, 12 s for TempoCNN).
- BPM: the median of each estimator over the windows, then: within 4 % of each other, RhythmExtractor2013's value; one double the other (within 4 %), TempoCNN's value with `octave_flag` set; otherwise the more confident one. `bpm_confidence` (0 to 1) is the mean of RhythmExtractor2013's confidence divided by 5.32 and TempoCNN's mean top local probability, halved for an octave case and quartered for a disagreement.
- Key: KeyExtractor per window; the (key, scale) with the highest summed strength.
- Genre: Genre Discogs400 scores every Discogs-EffNet patch of every window; the scores are averaged; the top 3 styles go to `genres` as `{"genre", "style", "score"}`; `top_style` is the best style and `top_genre` its genre, spelled as the model's labels spell the 15 genres (`Folk, World, & Country`, `Funk / Soul`). The embedding is the mean of all patch embeddings (1280-d).
- Loudness: the stored `loudness_lufs` is the integrated loudness of the whole original from the transcoder's loudnorm pass 1 (null for silence). The analyzer also measures EBU R128 loudness over its windows, which a later backfill from stream files can use.
- Storage: `process_track` writes the `track_analysis` row and the embedding row in the transaction that moves the track to `ready`, both upserted, so a retried job overwrites. `analysis_ms` holds the analyzer's wall time; per-stage times go to the log. No schema change.
- Tests: the pipeline and storage tests use a fake analyzer and run anywhere. The fixture accuracy tests (click tracks at 90, 120, 128 and 174 BPM, a 150 s click track on windows, and the CC0 genre clips listed in `backend/tests/fixtures/LICENSES.md`) live in `tests/integration`, so CI's `WATIFY_REQUIRE_INTEGRATION=1` turns a skip into a failure.

## Reason

A dependency group with a platform marker keeps one lockfile and one Python version for the API, the worker and Windows development, and needs no second Python in the worker image; only the platforms that have wheels install it. Lazy, single-module imports keep the AGPL code and the NC weights swappable (D-005). Checking hashes in one module that both the image and CI run keeps the pins in one place, and the build-time self-test means a worker image that cannot analyse is never built. Analysing the original avoids the AAC encode's loss; the loudness of the original's whole file is the honest number, while windows only bound CPU (a 4-minute track took 7.5 CPU s whole in the spike; three 30 s windows take less than half). Picking TempoCNN on octave disagreements uses the model trained for the global tempo; keeping RhythmExtractor2013's value on agreement keeps its finer resolution. Taking the genre of the top style keeps `top_genre` and `top_style` consistent; summing sigmoid scores per genre would favour genres with many styles (Electronic has 106, Children's 3).

## Alternatives considered

- essentia-tensorflow as a plain dependency: `uv sync` would fail on Windows, where the team develops (D-031).
- A separate Python or a separate project for the worker: two lockfiles and two toolchains for one package.
- `ADD --checksum` lines in `Dockerfile.worker` (as the spike did): a second copy of the pins that CI would not share.
- Essentia's own `MonoLoader` for decoding: whether the wheel decodes every format ffmpeg reads is unverified, and ffmpeg is already in the image.
- Summed style scores per genre for `top_genre`: biased by the number of styles per genre.
- Analysing the stream file: lossy, and its loudness is always about -14 LUFS.

## Consequences

- The worker image is about 700 MiB larger (the wheel and about 25 MB of models) and stays x86_64; the worker cannot move past Python 3.14 until Essentia ships newer wheels.
- CI's backend job downloads the 278 MiB wheel (cached by setup-uv) and runs Essentia; its timeout goes from 15 to 20 minutes.
- Developers on Windows cannot run the real analyzer locally; they use the fake analyzer, and CI runs the real one.
- `ACTIVE_ANALYZER_VERSION` must name a registered analyzer, or processing fails (and the job retries).
- The thresholds (4 % agreement, the confidence scaling) are first guesses; the fixtures and uploader corrections can tune them later.
- In CI on 2026-12-04, all 13 CC0 fixtures got their genre: Electronic, Classical and Rock with four each, and Jazz with one. Three instrumental hip-hop beats and a DAW-made jazz loop came out as Electronic, so they were left out. `LICENSES.md` lists them. Hip Hop has no fixture until a CC0 track with rap vocals is found.

## Sources

- [D-005](0005-audio-ml-non-commercial-essentia.md), [D-013](0013-python-toolchain.md), [D-014](0014-postgres-pgvector.md), [D-033](0033-schema-conventions.md)
- [Spike 001 § 1](../spikes/001-free-tier.md) (wheels, libatomic1, model hashes and sample rates, CPU time)
- [PyPI: essentia-tensorflow](https://pypi.org/project/essentia-tensorflow/), [Essentia models](https://essentia.upf.edu/models.html)
