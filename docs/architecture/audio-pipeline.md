# Audio pipeline

What happens to a file between "upload complete" and "ready to publish": validation, loudness normalisation, transcoding, peaks, covers, analysis, duplicate detection and publication, plus the analyzer interface, the models, re-analysis and the licensing limits. Sources: [plan.md § 4 and § 5](../../plan.md), decisions D-005, D-016 to D-019 in [the decisions log](../decisions-log.md), issues #9 to #13 in [the approved split](../plan/issues.md), and [the audio-ML research](../../results/audio-ml-researcher.md).

- Status: initial design, 2026-11-22. Facts the research marked "unconfirmed" are marked unconfirmed here; the spike (#3) and #10 to #12 measure them.
- Where it runs: the worker (`Dockerfile.worker`, x86_64, ffmpeg, fpcalc and model files baked in) woken on demand by the API (D-015). See [architecture overview](overview.md).

## The `process_track` and `analyze_track` tasks

Since D-051 (#86) the analysis is a job of its own: `process_track` ends when the track is playable (`ready`) and queues `tracks.analyze_track` in the same transaction; the uploader can publish while the analysis runs, and a failed analysis never changes the track's status. The track API reports `analysis_status` (`pending`, `done`, `failed`).

```mermaid
flowchart TD
  A["API: POST /tracks/{id}/complete, HEAD size at most 200 MB"] --> B["status uploaded, enqueue process_track, wake worker"]
  B --> C["1 Download original to a temp dir, status processing"]
  C --> D{"2 ffprobe: audio stream and at most 20 min?"}
  D -- no --> R["status rejected with reason, original deleted"]
  D -- yes --> E["3 Two-pass loudnorm to -14 LUFS, -1 dBTP"]
  E --> F["4 Encode AAC-LC 160 kbps 48 kHz stereo .m4a, faststart"]
  F --> G["5 Peaks: 1,000 max-abs bins with numpy"]
  G --> H["6 Covers: WebP 512 and 256 with Pillow"]
  H --> I["Upload outputs to R2, record track_files"]
  I --> K["8 Duplicates: SHA-256, Chromaprint, candidates, bit-error rate, AcoustID"]
  K -- "match" --> HR["status held_for_review with matched_track_id"]
  K -- "no match" --> RD["status ready, enqueue analyze_track in the same transaction"]
  RD --> P["9 Uploader publishes: status published (any time)"]
  RD --> J["7 analyze_track job: download the original, Analyzer.analyze"]
  HR --> J
  J -- "done" --> JD["track_analysis and embedding rows, search document refreshed"]
  J -- "out of retries" --> JF["track_analysis_failures row; track status unchanged"]
  JD --> X["Original deleted 7 days after the analysis ended"]
  JF --> X
```

| # | Stage | What happens | Output | On failure | Source |
|---|---|---|---|---|---|
| 1 | Fetch | Download the original from `tracks/{track_id}/original` to a temp dir | Local file | Retry with backoff; `failed` after max attempts (admin retry) | D-015, #5, #10 |
| 2 | Validation | ffprobe checks for an audio stream and a duration of at most 20 minutes; the 200 MB size limit was already checked by the API with HEAD | Duration, codec info | `rejected` with a reason; object deleted | D-017, #9, #10 |
| 3 | Loudness normalisation | Two-pass ffmpeg `loudnorm` to -14 LUFS integrated and -1 dBTP | Normalised audio stream | Retry, then `failed` | D-018, #10 |
| 4 | Transcoding | AAC-LC 160 kbps, 48 kHz stereo `.m4a` with `-movflags +faststart` | `tracks/{track_id}/stream.m4a` | Retry, then `failed` | D-018, #10 |
| 5 | Peaks | 1,000 max-abs bins computed with numpy (not the GPL `audiowaveform` binary) | `tracks/{track_id}/peaks.json` | Retry, then `failed` | D-018, #10 |
| 6 | Covers | Uploaded cover resized to WebP 512 and 256 with Pillow | `cover-512.webp`, `cover-256.webp` | Retry, then `failed` | plan.md § 4, #10 |
| 7 | Analysis (own job `tracks.analyze_track`, after `ready`) | `Analyzer.analyze()` on the original; bounded windows on long tracks; loudness is stage 3's pass 1, kept on the original's row | `track_analysis` row and an embedding row, search document refreshed | Its own retries (30, 60, 120 s), then a `track_analysis_failures` row; the track's status never changes; `tracks.requeue_unanalysed` re-queues a lost job | D-005, #11, D-051 |
| 8 | Duplicate detection | SHA-256 of the original, Chromaprint fingerprint, candidate search, fingerprint comparison, optional AcoustID lookup | `held_for_review` with `matched_track_id`, or no flag | Lookup errors skip AcoustID; the internal check still runs | D-019, #12 |
| 9 | Publication | Track moves to `ready`; the uploader calls `POST /tracks/{id}/publish`; nothing flagged is published automatically | `published`, `published_at` | Illegal transitions are refused by the state machine | plan.md § 4, D-019, #9 |
| after | Clean-up | Original deleted 7 days after its analysis ended (done or failed); the stream file is the kept master for re-analysis | Storage freed | Cleanup job retries | D-016, #10, D-051 |

Draft ffmpeg invocation for stages 3 and 4 (the exact `loudnorm` parameters were **unconfirmed** in research because the ffmpeg docs page was truncated, see [stack research § 3](../../results/stack-researcher.md); #10's test fixes them):

```sh
# pass 1: measure
ffmpeg -i original -af loudnorm=I=-14:TP=-1:print_format=json -f null -
# pass 2: apply the measured values and encode
ffmpeg -i original \
  -af loudnorm=I=-14:TP=-1:measured_I=<m_I>:measured_TP=<m_TP>:measured_LRA=<m_LRA>:measured_thresh=<m_thresh>:offset=<offset> \
  -c:a aac -b:a 160k -ar 48000 -ac 2 -movflags +faststart stream.m4a
```

## Analyzer interface

```python
class Analyzer(Protocol):
    name: str            # for example "essentia"
    model_id: str        # which model family produced the result
    model_version: str   # compared with ACTIVE_ANALYZER_VERSION
    def analyze(self, path: Path) -> AnalysisResult: ...
```

`AnalysisResult` carries the columns of `track_analysis` ([data model](data-model.md)): bpm, bpm_confidence, octave_flag, key, scale, loudness_lufs, top-3 styles with scores, top_genre, top_style, the embedding and the timing. A registry maps `ACTIVE_ANALYZER_VERSION` to the analyzer whose rows every read uses (search, browse, recommendations go through one query helper, #13). Results are stored per (track, analyzer, model_version), so versions coexist (D-005, plan.md § 5).

Rule: every Essentia import stays inside the analyzer module, so a permissive analyzer can replace it without touching the rest of the worker (D-005, #11, [AGENTS.md](../../AGENTS.md)).

## EssentiaAnalyzer: models and outputs

| Algorithm or model | Produces | Input | Licence | Notes |
|---|---|---|---|---|
| RhythmExtractor2013 (classical algorithm) | BPM and a confidence value | 16 kHz mono decode | Essentia code AGPL-3.0 | Accuracy: the doc page returned 404 in research, **unconfirmed** |
| TempoCNN (Essentia-hosted model) | BPM estimate | 16 kHz mono | Weights CC BY-NC-SA 4.0; TempoCNN author code licence **unconfirmed** | Secondary sources list GiantSteps Acc1 73.0 and Acc2 89.3 (not a primary source) |
| Essentia key extractor | Key and scale | 16 kHz mono | AGPL-3.0 | Exact algorithm chosen in #11 |
| Essentia loudness extractor | Integrated loudness (`loudness_lufs`) | see open question 3 | AGPL-3.0 | |
| Discogs-EffNet | Embedding, mean over patches, stored as `halfvec(n)` | 16 kHz mono | Weights CC BY-NC-SA 4.0 | Embedding dimension **unconfirmed** in research; CPU time **unconfirmed** |
| Genre Discogs400 head | Scores for 400 Discogs styles labelled `Genre---Style`; top-3 kept with scores | Discogs-EffNet embeddings | Weights CC BY-NC-SA 4.0 | Models page shows no metrics (accuracy **unconfirmed**) |

- Models are downloaded at image build time with pinned SHA-256 checksums into `/models` (plan.md § 5, #11).
- `essentia-tensorflow` latest wheels are CPython 3.14 for Linux x86_64 and macOS only, about 278 MiB, no Linux arm64 wheel; hence an x86_64 worker image (D-005, D-013). Python 3.14 falls back to the newest version with wheels if the spike says so (D-013).
- Essentia also has mood, danceability and instrument heads on the same embeddings; they are not in the plan.

## Genre taxonomy

The catalogue is grouped by the 15 top-level Discogs genres (D-005, research § 2); the top-3 styles keep the finer label.

| | | | | |
|---|---|---|---|---|
| Blues | Brass & Military | Children's | Classical | Electronic |
| Folk, World, & Country | Funk / Soul | Hip Hop | Jazz | Latin |
| Non-Music | Pop | Reggae | Rock | Stage & Screen |

- `GET /genres` returns these 15 with their styles and counts (#23).
- Using the Discogs label list inside a commercial product may need a separate check of Discogs data terms (**unconfirmed** in research); it is part of the licensing review (#29).

## BPM and octave handling

- Two estimators (RhythmExtractor2013 and TempoCNN) produce a BPM, a confidence and a half/double-time flag (`octave_flag`) (plan.md § 5, #11).
- Acceptance: on click tracks at 90, 120, 128 and 174 BPM the stored BPM is within ± 2, or exactly half or double with the flag set (#11).
- Display: when the flag is set the track shows both values, for example 87 / 174 (plan.md § 8).
- Browse buckets: under 80, 80-99, 100-119, 120-139, 140-159, 160+ (plan.md § 8).
- Correction: the uploader presses ×2 or ÷2 or types a BPM; the override wins over the analysis (plan.md § 5, #23).

## Uploader overrides

- `PUT /tracks/{id}/overrides` (owner only) stores genre, style and BPM corrections in `track_overrides` (#23).
- Effective genre and BPM = override if present, else the active analysis; search, browse and recommendations filters use the effective value (plan.md § 8, #22).
- The analysis row is never overwritten; corrections are kept as labelled data for a future own classifier (plan.md § 5).

## Re-analysis and model versioning

1. Add the new analyzer to the registry with a new `model_version`; if its embedding has a new dimension, add a new `track_embeddings_<model>` table with its own HNSW index (D-014, #13).
2. An admin starts `backfill_analysis(version, batch_size)`: it re-analyses tracks in batches from their stored stream files (originals are gone after 7 days, D-016), resumable and idempotent, writing rows beside the old ones (plan.md § 5, #13).
3. Compare: the offline evaluation (hit-rate@10, #25) and spot checks on fixtures.
4. Switch `ACTIVE_ANALYZER_VERSION`; reads move at once (#13).
5. Drop the old rows and index in a later contract migration. The research suggests dropping only after comparing recommendation metrics ([audio-ML research, pipeline sketch](../../results/audio-ml-researcher.md)).

Recommendations depend on the active embedding, so a model swap always needs a finished backfill before the switch (D-021).

## Performance bounds

| Bound | Value | Source |
|---|---|---|
| Upload size | at most 200 MB (checked with HEAD) | D-017 |
| Duration | at most 20 minutes (ffprobe) | D-017 |
| Decoding for analysis | once, to 16 kHz mono | plan.md § 5 |
| Long tracks | analysed on bounded windows, for example 3 × 30 s spread over the track | plan.md § 5, #11 |
| Memory | decode streamed through ffmpeg pipes, not whole-file numpy arrays | #10 |
| Worker RAM | the ML worker needs about 1-2 GB; size picked by the spike (shared-cpu-1x 1 GB or shared-cpu-2x 2 GB) | D-006, #3 |
| CPU time per track | **unconfirmed**: no benchmark in research; the spike measures a 4-minute track | #3 |
| AcoustID rate | at most 3 requests per second | D-019 |
| Timing | recorded per track | #11 |

## Duplicate and known-recording detection

| Step | Detail | Source |
|---|---|---|
| Exact | SHA-256 of the original (`track_files.checksum`) | D-019, #12 |
| Fingerprint | Chromaprint `fpcalc -raw` (fpcalc 1.6.x bundled in the worker image) stored on the original file row (`track_files.fingerprint`, a property of the file that survives re-analysis) | D-019, #12 |
| Candidates | Tracks with duration within ± 3 s and embedding distance below a configurable threshold (pgvector) | plan.md § 5, #12 |
| Confirmation | Fingerprint bit-error rate over the best offset; above the threshold the new track goes `held_for_review` with `matched_track_id` | D-019, #12 |
| Known recordings | AcoustID lookup with `ACOUSTID_API_KEY`, non-commercial, behind a feature flag; matched recording metadata stored as evidence; skipped cleanly without a key | D-019, #12 |
| Limits | Chromaprint detects near-identical audio only: covers, remixes and pitch-shifted copies pass; the report and takedown process covers them | D-019, D-029 |

Thresholds are config values and the scores are logged so moderators can tune them (#12).

## Licensing constraints and the swap path

Watify is non-commercial while it uses this stack; the licensing review (#29) must close before opening beyond the team or earning money (D-005, D-007). Not legal advice.

| Component | Licence | Constraint |
|---|---|---|
| Essentia code | AGPL-3.0 | Network use: publish the worker source or license commercially from UPF |
| Essentia / Discogs-EffNet / Genre Discogs400 / TempoCNN weights | CC BY-NC-SA 4.0 | Non-commercial only; a proprietary licence from UPF/MTG exists, price and terms **unconfirmed** |
| Discogs taxonomy labels | Discogs data terms | Commercial use **unconfirmed** |
| AcoustID web service | Free for non-commercial use | Commercial use needs a paid plan |
| Chromaprint / fpcalc | MIT own code; LGPL 2.1 as a whole; GPL if built with FFTW | Ship notices (#29) |
| ffmpeg | Not researched (**unconfirmed**) | Notices reviewed in #29 |
| Peaks | numpy | Chosen to avoid the GPL-3.0 `audiowaveform` binary (D-018) |

Swap path to permissive models (D-005, plan.md § 5):

| Function | Permissive replacement | Caveat from research |
|---|---|---|
| Tempo | Beat This! (MIT code and weights) or librosa `tempo` (ISC) | Beat This! README notes some training files are copyrighted or limited CC; librosa accuracy and octave errors **unconfirmed** |
| Key | librosa chroma heuristics | No accuracy evidence found (**unconfirmed**) |
| Loudness | ffmpeg `ebur128` / `loudnorm` | ffmpeg licence **unconfirmed** |
| Embeddings | LAION-CLAP music checkpoint (CC0); candidates HeartCLAP (Apache 2.0, weight licence **unconfirmed**) and EmbeddingGemma 2 (Apache 2.0, general audio) | CLAP training-data provenance **unconfirmed**; old torch pins |
| Genre | LAION-CLAP zero-shot (GTZAN 51-71%) or an own head trained on uploader corrections | Weak accuracy; needs licensed labelled data |
| All of the above | Buy the UPF licence instead | Price and terms **unconfirmed** |

Steps for a swap: implement a new `Analyzer`, run the backfill (#13), compare with the offline evaluation (#25), switch `ACTIVE_ANALYZER_VERSION`, remove Essentia from `Dockerfile.worker`, and record the decision with an ADR and a log row.

## Open questions

1. Answered by [D-045](../adr/0045-analyzer-interface-and-essentia-analyzer.md) (proposed): the two estimates agree within 4 % → RhythmExtractor2013's value; one is double the other → TempoCNN's value with `octave_flag`; otherwise the more confident one.
2. Answered by D-045 (proposed): `top_genre` is the genre of the top style.
3. Answered by D-045 (proposed): `loudness_lufs` is the whole original's integrated loudness from the transcoder's loudnorm pass 1; the analyzer's own EBU R128 value over its windows is there for the backfill, which reads stream files.
4. Answered by D-045 (proposed): the first analysis reads the original; the backfill must use the stream file.
5. Duplicate thresholds (embedding distance, bit-error rate) have no starting values.
6. Treatment of tracks whose top genre is "Non-Music".
7. The worker machine size and per-track CPU time wait for the spike (#3).
