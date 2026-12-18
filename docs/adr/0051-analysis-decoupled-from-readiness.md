# D-051. Analysis decoupled from readiness: a track is ready after transcoding, analysis is its own job

- Status: accepted
- Date: 2026-12-05
- Decided by: user at review (2026-12-05), on the worker's proposal
- Amended by: [D-090](0090-temporary-originals-and-audio-compression.md) for original retention and re-analysis after a version change
- Log: [decisions log](../decisions-log.md)

## Context

Until #86, `tracks.process_track` did everything in one job: download, ffprobe, two-pass loudnorm, AAC, peaks, covers, then the Essentia analysis (#11, D-045), and only then moved the track to `ready`. The analysis is the slowest stage (decoding three 30 s windows, RhythmExtractor2013, TempoCNN, Discogs-EffNet and Genre Discogs400 on one shared CPU), so an uploader waited for genre and BPM before they could even play or publish the track, and a crash in the analyzer (a model load, memory on the 1 GB worker, D-047) retried the transcoding with it and, out of retries, left the whole track `failed`.

The owner asked (#86) for the track to be playable and publishable as soon as transcoding and peaks finish, with analysis as a separate queued job that fills in BPM, key, genre, styles and the embedding later, retries on its own, and never blocks or unpublishes the track. Search, browse and More like this read the analysis and embedding rows of the active version (D-049, D-050).

## Decision

- **Two jobs.** `tracks.process_track` ends at `ready` (or `held_for_review` or `rejected`): its write transaction records the files, stores the original's loudnorm pass-1 integrated loudness on the original's `track_files` row (`loudness_lufs`, migration 0007) and enqueues `tracks.analyze_track` (`{"track_id"}`, idempotency key the track id) in the same transaction (`queue.enqueue` defers on the session's connection, D-035), so a committed `ready` always has its analysis job. No wake is sent: the worker running `process_track` takes the next job itself.
- **The analysis job** (`watify.tracks.analyze`) reads the track: nothing to do when it is gone, has no stream (status not in `ready`, `published`, `held_for_review`, `removed`) or already has a `track_analysis` row of the active version, so it is idempotent. It downloads the original, runs the active analyzer, and in one transaction upserts the analysis and embedding rows (as before), deletes an earlier failure of this version, starts the original's 7 days and refreshes the track's search document (the effective genre and style are in it, D-020). The stored loudness is the transcoder's pass-1 value when there is one (D-045), else the analyzer's own.
- **Retries and failure.** `tracks.analyze_track` has its own policy: 3 retries at 30, 60 and 120 s (±20 %, `Backoff`, D-035), under the worker's 10-minute stay-up horizon. On the last attempt it writes a `track_analysis_failures` row (`track_id`, `model_version`, `attempts`, `error`, `failed_at`; migration 0007) and the job ends `failed` in the queue, where an admin can retry it; a later success deletes the row. An original already deleted fails at once with `original_deleted`. The track's status is never touched by the analysis.
- **A lost job.** The periodic `tracks.requeue_unanalysed` (`queue.PERIODIC_JOBS`, run by `/internal/cron`) enqueues the job for a track with a stream and its original that has neither an analysis nor a failure row of the active version and no `todo` or `doing` analysis job, five minutes after its last status change, like `tracks.requeue_uploaded`.
- **Originals.** `delete_after` on the original is set when the analysis ends, done or failed (`coalesce`, so the first end counts), no longer when processing ends; `tracks.delete_expired_originals` is unchanged and so never deletes an original the analysis still needs. D-016's 7 days now count from the end of the analysis.
- **API.** `Track.analysis_status` (required): `done` when a row of the active version exists, `failed` when a failure row of the active version exists, else `pending` (a track rejected or failed in processing stays `pending`; clients show it only for `ready` and `published`). `analysis` stays null until `done`.
- **Reads.** More like this needs an embedding row (D-050), so a track whose analysis is pending or failed has an empty list and is nobody's neighbour. Search (D-049) keeps finding such a track by its title, artist, tags and description, and leaves it out of every genre, style, BPM and key filter (they read the effective value, which is null without an analysis or an override); browse (#23) is to do the same. When the analysis lands, the refreshed search document adds its genre and style.
- **Web.** The upload page shows the result with Publish as soon as the track is `ready`; its "Analysis results" part says "Analysing…" and the page keeps polling (1 s growing by half to 5 s, for up to 10 minutes) until `analysis_status` is `done` or `failed`. The track page polls the same way and says "Analysing…" meanwhile. The upload e2e test publishes right away and then waits for BPM, key and genre.
- **Timings.** Each job logs one structured line when it finishes, on stdout as JSON (`LOG_FORMAT=json`): `track processed` with `stage_ms` (`download`, `hash`, `probe`, `loudness`, `encode`, `peaks`, `upload`, `covers`), `store_ms`, `total_ms`, `track_duration_ms`, `attempt`; `track analysis stored` with `stage_ms` (`download`, `analyze`), `analyzer_stage_ms` (Essentia's own stages), `store_ms`, `total_ms`, `attempt`. `track_analysis.analysis_ms` keeps the analyzer's time per track, as before.

## Reason

The track is usable as soon as it can be played; nothing the uploader decides at publish time needs the analysis, and genre and BPM arriving a minute later only changes what the page shows. Enqueueing in the transaction that commits `ready` gives the job the same guarantee as the status change, without an outbox; the periodic sweep covers what the transaction cannot, a job deleted or lost later. Separate retries mean an analyzer failure costs one analysis, not another transcode, and a failure that persists is visible per track and version without hiding the track. Keeping the original until the analysis ends keeps D-045's choice to analyse the original (no AAC loss, the true loudness). Storing the pass-1 loudness avoids a second loudness pass over the original. A failure table per version rather than a column on `tracks` fits re-analysis with a new version (#13), where each version can fail on its own; reading the queue's `failed` jobs instead would scan `procrastinate_jobs` by JSON argument on every track read. Keeping text search for unanalysed tracks follows the issue's intent that a failed analysis never hides a published track, while every filter that needs an analysed value still skips it.

## Alternatives considered

- Keep one job and mark the track playable from inside it before the analysis: one job can only end once, so a later analysis failure would still retry the transcoding or fail the track.
- Enqueue the analysis job after the commit instead of inside it: a crash between the two loses the job until the sweep; inside the transaction costs nothing.
- Recompute the loudness in the analysis job (a third loudnorm pass): about as long as pass 1 again on every track, for a value already measured.
- Analyse the stream file instead of the original, so originals can go at `ready`: changes D-045's inputs (AAC-coded audio, normalised loudness) and the analyzer's results.
- `analysis_status` from the queue's job rows: a JSON lookup in `procrastinate_jobs` per track read, and `failed` jobs disappear when an admin deletes them.
- Leaving unanalysed tracks out of text search too (the issue's wording, "search skips tracks without analysis"): a track whose analysis failed would never be found by its title while it plays for everyone; filters already skip it.
- A shorter or longer retry schedule: 30 s first leaves room for a passing storage or memory problem; three retries match D-035's default.

## Consequences

- A newly published track can appear in search and play for a minute or so before its genre, BPM and neighbours exist; the page says "Analysing…".
- The original is downloaded twice (transcode and analysis); R2 has no egress fees and the files are at most 200 MB.
- An analysis that never succeeds keeps its original for 7 days after the last attempt, so an admin retry can still run; after that a retry fails at once with `original_deleted`, and only the backfill (#13, from the stream) can analyse it.
- After `ACTIVE_ANALYZER_VERSION` changes, the sweep queues the new version's analysis for every track whose original still exists (the last 7 days); older tracks wait for the backfill (#13).
- Migration 0007 is expand only: a column and a table the previous release ignores.
- The Done when of #86 asks for stage timings of a 4-minute track measured on the Fly worker in the PR: the log lines above carry them; reading them needs Fly's log view (see the PR).

## Sources

- #86 (owner request, 2026-12-05); D-015, D-016, D-035, D-041, D-045, D-047, D-049, D-050.
- Procrastinate, deferring a job inside a transaction: https://procrastinate.readthedocs.io/
