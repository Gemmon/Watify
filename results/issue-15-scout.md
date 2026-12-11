receipt: sha256 8a8116f46cad3f13438f018c5c191b45ca7983f3f6fdfc3658d552e2e85b6d19

# Issue #15 (original #12): duplicate and known-recording detection, ready-to-work report

## Summary
- The schema and the processing result type are ready for this issue; the detection itself is not written. Nothing computes a fingerprint, runs a candidate search or calls AcoustID today.
- Already there: `track_files.sha256` and `.fingerprint` columns, `tracks.matched_track_id`, `track_analysis.acoustid_match`, `Ready.hold_reason/matched_track_id/original_fingerprint`, the hold-recording code in `_record_ready`, the moderation queue listing held tracks, and the `click_120bpm_reencoded.mp3` fixture.
- SHA-256 of the original is already computed and stored; fpcalc, the BER comparison, the candidate query, the settings, the AcoustID client, a worker-image fpcalc and CI fpcalc are missing.
- Main conflict: D-051 moved analysis (and so the embedding) after `ready`, so "embedding distance" cannot be used inside `process_track`. The worker needs an owner decision on where the check runs (see Open questions).
- AcoustID: the lookup needs a compressed fingerprint, not `-raw`; and from 1 January 2027 it will require a user key. Both change the issue's recipe.
- Debian trixie ships fpcalc 1.5.1 (unconfirmed), so "bundle 1.6.x" means downloading a release binary; upstream latest is v1.6.2.
- No ADR needed for the thresholds themselves, but the placement decision (and moving `acoustid_match` off a per-version table) should get an ADR and a decisions-log row.
Worker: claude-opus-5-5 · high

## Already in the repo
- `track_files` has `sha256` (checked as 64 hex), `fingerprint integer[]` (original row only) and a partial index on `sha256` for originals: backend/src/watify/migrations/versions/0001_baseline.py:272-293.
- `tracks.matched_track_id` (FK, SET NULL) with an index, and status `held_for_review`: backend/src/watify/migrations/versions/0001_baseline.py:232,248,256.
- `track_analysis.acoustid_match jsonb` exists: backend/src/watify/migrations/versions/0001_baseline.py:315 (never written anywhere; grep finds no other use in src).
- `Ready` carries `original_sha256`, `original_fingerprint`, `hold_reason`, `matched_track_id`: backend/src/watify/tracks/processing.py:76-84.
- `_record_ready` writes sha256 and fingerprint to the original row, `matched_track_id`, and moves to `HELD_FOR_REVIEW` with `reason=hold_reason`: backend/src/watify/tracks/processing.py:207-252. It still enqueues the analysis job for a held track (processing.py:253-256), and held is analysable: backend/src/watify/domain/tracks.py:62.
- The transcoder hashes the original (`sha256_of`) and returns it in `Ready`, but no fingerprint and no hold: backend/src/watify/tracks/transcode.py:390,435,478-484.
- `ALLOWED` lets processing, ready and published move to `held_for_review`, and held to ready or removed: backend/src/watify/domain/tracks.py:36-48.
- Moderation queue already lists held tracks with `status_reason` as `hold_reason` and `matched_track_id`: backend/src/watify/moderation/actions.py:414-419, backend/src/watify/api/routers/admin.py:62-63; test with `'duplicate'` reason: backend/tests/integration/test_moderation.py:275-292. Restoring a held track sends it to `ready`: backend/src/watify/moderation/actions.py:142-153.
- Expired originals keep their hash and fingerprint rows: backend/src/watify/tracks/jobs.py:17-18.
- Embedding table keyed (track_id, model_version), HNSW cosine index; reads module names them: backend/src/watify/analysis/reads.py:28-29; upsert backend/src/watify/tracks/analyze.py:250-257.
- Re-encoded MP3 fixture generator (for #12): backend/tests/fixtures/generate.py:8,97; test backend/tests/integration/test_transcode.py:346. CC0 clips for "a different fixture": backend/tests/fixtures/LICENSES.md.
- Fake analyzer returns the same embedding for every track: backend/tests/fake_analyzer.py:19-22.
- `httpx2` is already a dependency: backend/pyproject.toml:12.
- Docs already describe the target: docs/architecture/audio-pipeline.md:139-150; NFR-046 in docs/requirements/non-functional.md:112; privacy policy already names AcoustID: docs/legal/privacy.md:40.

## Gaps against Done when
- "Uploading a fixture twice ... puts the second upload in `held_for_review` with the matched track id": missing. No fpcalc call, no candidate search, no BER, no hold is ever set (`make_processor` returns a plain `Transcoder`, processing.py:108-118). Exact duplicates could use the existing SHA-256 index, but no query does.
- "... and a re-encoded MP3 copy of it, puts the third upload in `held_for_review`": missing; needs fingerprint BER (a hash does not match a re-encode). The MP3 fixture exists but is only generated when ffmpeg is on PATH.
- "a different fixture passes": missing as a test; at risk because the synthetic click fixtures are sparse and periodic, so their fingerprints may look alike. Use the music-like chord fixture or CC0 clips for the negative case.
- "the AcoustID lookup is skipped cleanly when no key is set": missing. No `ACOUSTID_API_KEY` setting (backend/src/watify/settings.py has none), no flag, no client.
- Stored on the original's `track_files` row and never recomputed: partly met. sha256 is stored (processing.py:207-211); fingerprint column and write path exist but nothing produces it. "Never recomputes" holds in analysis (analysis does not touch them) but a process retry recomputes; `coalesce` keeps the first stored value.
- fpcalc bundled in the worker image: missing (backend/Dockerfile.worker installs only ffmpeg and libatomic1) and absent from CI (.github/workflows/ci.yml:261-266 and 400-403 install only ffmpeg).
- Thresholds as config values and logged scores: missing.

## Stale or conflicting parts of the issue
- "Candidate search ... embedding distance below a threshold (pgvector)" inside processing: stale since D-051 (docs/adr/0051-analysis-decoupled-from-readiness.md): `process_track` ends at ready and enqueues `tracks.analyze_track` in the same transaction (backend/src/watify/tracks/processing.py:253-256); the embedding is written only by the later analysis job (backend/src/watify/tracks/analyze.py:265-299). At process time the new track has no embedding. Options are in Open questions.
- Same cause: a track not yet analysed is already `ready` and can be published by its owner before a later hold; `published -> held_for_review` is allowed (domain/tracks.py:46) but the track would be briefly public.
- "embedding distance" must now bind `model_version` (D-060, docs/adr/0060-analysis-backfill-and-version-reads.md): the embedding table has one row per (track, version) (analyze.py:250-257); candidates must use `watify.analysis.reads.EMBEDDING_TABLE` and the active version (reads.py:28-48), not hard-code a table.
- "storing the matched recording metadata as evidence": the only column is `track_analysis.acoustid_match` (0001_baseline.py:315), which is per analyzer version and written by the analysis job; D-019 says duplicate data is a property of the file, not the analyzer version (docs/adr/0019-duplicate-and-copyright-detection.md, Consequences). Evidence on a per-version row would be lost or duplicated by a backfill. Either store it on the original `track_files` row (new nullable jsonb column, expand migration) or on `tracks`; docs/architecture/data-model.md:228 still says `track_analysis`.
- docs/architecture/audio-pipeline.md:143 says `track_files.checksum`; the column is `sha256`.
- "Chromaprint fingerprint via `fpcalc -raw`" is not enough for AcoustID, whose lookup takes the compressed fingerprint (fpcalc default output, base64); `-raw` gives 32-bit integers for BER. Need both outputs (two runs or compress yourself). Unconfirmed from the page: https://acoustid.org/webservice does not state the format explicitly beyond its example.
- "Max 3 requests/s": the AcoustID page says "about 3 requests per second for each user of your application" and a 429 code 14 when exceeded.
- New fact after the issue: AcoustID will require a user key for lookups from 1 January 2027 (error 21 `user_key_required`), 3 weeks from today (2026-12-11). The issue mentions only an application key (docs/plan/issues.md:927 lists only `ACOUSTID_API_KEY`).
- "Held with `matched_track_id`" for AcoustID: a known released recording has no Watify track id, so `matched_track_id` stays null and the evidence JSON carries the match; `hold_reason` needs distinct values (for example `duplicate` and `known_recording`). The existing test uses `'duplicate'` (test_moderation.py:281).
- fpcalc 1.6.x: latest upstream is v1.6.2 (https://github.com/acoustid/chromaprint/releases, seen 2026-12-11; asset names not shown, unconfirmed). Debian's package version is unconfirmed (I recall 1.5.1 for trixie; not checked).
- Upload-time state machine in D-037 (docs/adr/0037-upload-api-and-track-states.md, Consequences) says "#12 sets `Ready.hold_reason`", which assumes it runs in processing.

## Risks
- Placement (above): doing everything in processing loses the embedding filter; doing it in analysis exposes a window where a duplicate is `ready`/publishable and, if already published, public.
- Candidate set without the embedding prefilter is "duration within 3 s", then BER on each; fine for under 10k tracks (each fingerprint of about 120 s is roughly 1000 ints), but BER over best offset is O(n*offsets) per pair; cap candidates and offsets.
- Chromaprint on the synthetic click and sine fixtures can be near-constant, giving false matches or none; choose fixtures deliberately and verify BER numbers in CI.
- Matching a track against its own earlier upload by the same owner, or against tracks that are removed, private or deleted-owner tombstones; decide what counts as a candidate (should hold even for private/removed originals? leaks that a private track exists via `matched_track_id`; the queue is admin-only, but check no non-admin API exposes `matched_track_id`).
- Retries: `_ORIGINAL_DONE` uses coalesce so the first fingerprint stays; AcoustID call inside a retried job must not double-spend the rate limit or hold the transaction open (network call with no DB transaction, as processing does, processing.py:121-190).
- A moderator who restores a held track sends it to `ready` (moderation/actions.py:142-153); a re-analysis or retry must not re-hold it. Make the check run once (guard on an existing hold or a recorded result).
- Rate limit of 3 requests/s across several worker instances: an in-process limiter is only per process; the worker count is small (Fly, D-047) but note it.
- AcoustID outage or 429 must not fail processing: treat as skipped and log, no retry storm.
- Licensing: AcoustID is non-commercial only; keep the flag off by default (D-005, D-019). Chromaprint 1.6 binary licence (LGPL if built with FFmpeg, GPL with FFTW per docs/architecture/audio-pipeline.md:162): ship notices (#29).
- Image build: worker image is x86_64 only (Dockerfile.worker:3); a downloaded fpcalc binary must be pinned by SHA-256 like the models (models.py check).
- Adding a CI apt package changes the "none may skip" integration step (.github/workflows/ci.yml:308); tests that need fpcalc must not silently skip in CI.
- Expand-only: any new column is nullable and unused by the previous release.

## Proposed steps
1. Owner decision on placement (Open question 1). The rest assumes the recommended hybrid: fingerprint, exact-hash and duration-plus-BER check in `process_track` (hold before the track is ever `ready`, so no publish window), and AcoustID plus the optional embedding refinement in an own step.
2. Settings (backend/src/watify/settings.py, near the uploads block): `duplicate_duration_tolerance_ms` (3000), `duplicate_ber_threshold`, `duplicate_embedding_max_distance` (only if the embedding is used), `duplicate_max_candidates`, `acoustid_enabled` (default false), `acoustid_api_key: SecretStr | None`, `acoustid_user_key: SecretStr | None`, `acoustid_requests_per_second` (3). Add them to the `_empty_is_unset` validator list (settings.py:~130). Document in docs/operations.
3. New module backend/src/watify/tracks/duplicates.py (pure logic, no I/O, unit-testable): `parse_fpcalc(output)` (uint32 to signed int32 for the `integer[]` column), `bit_error_rate(a, b, max_offset)` best over offsets with popcount, and a `find_match(candidates, fp, threshold)` returning track id and score; log every score at INFO (structured: candidate id, BER, duration delta).
4. fpcalc wrapper in backend/src/watify/tracks/transcode.py (or a new `fingerprint.py`): run `fpcalc -raw` (and, when AcoustID will be called, the default compressed output) with a timeout; a failure or missing binary must not fail the track (log and continue with no fingerprint? decide) ; `Transcoder._process_in` adds a `fingerprint` stage in `Stages` and returns `original_fingerprint` in `Ready` (transcode.py:478-484).
5. Candidate query and hold in `process_track` (backend/src/watify/tracks/processing.py): before `_record_ready`, in a session, select other tracks (not this id, excluding statuses draft/uploaded/processing/rejected/failed) whose duration is within tolerance, joined to their original `track_files.fingerprint` (and an exact `sha256` match short-circuits with BER 0); compute BER; set `hold_reason='duplicate'` and `matched_track_id` on the `Ready` via `dataclasses.replace`. Keep the hold-on-ready path (processing.py:251-252) as is.
6. AcoustID: new backend/src/watify/tracks/acoustid.py using `httpx2`, header `Acoustid-App-Key` (and user key when set), POST to the lookup endpoint with `meta=recordings`, a process-wide limiter of 3 requests/s, short timeout, 429 or errors become "skipped". Run it with no DB transaction open. Returns metadata to store. When `acoustid_enabled` is false or the key is unset, return immediately and log one "skipped" line. A match sets `hold_reason='known_recording'` (matched_track_id null).
7. Evidence storage: migration 0010 (expand only) adds a nullable `acoustid_match jsonb` on `track_files` (original row) and writes it in `_ORIGINAL_DONE`/`_record_ready`; leave `track_analysis.acoustid_match` unused (contract later, a release after). ADR amending D-019 and a decisions-log row; update docs/architecture/data-model.md:228 and audio-pipeline.md:143.
8. Worker image: backend/Dockerfile.worker, download a pinned fpcalc 1.6.x static Linux x86_64 binary in the build stage with SHA-256 verification, copy to /usr/local/bin, and add `fpcalc -version` to the image checks (like the ffmpeg check on the apt line). CI: add fpcalc to both "Install ffmpeg" steps (.github/workflows/ci.yml:261, :400), by apt (`libchromaprint-tools`) or the same pinned binary; note the version difference.
9. Tests. Unit (backend/tests/unit/test_duplicates.py): `parse_fpcalc`, BER with offsets, thresholds. Integration (backend/tests/integration/test_duplicates.py, modelled on test_transcode.py and test_uploads.py): upload fixture A, then A again (second held, `matched_track_id` = first, `status_reason='duplicate'`), then `click_120bpm_reencoded.mp3` (third held), then a different non-click fixture (reaches `ready`); AcoustID with no key never calls the network (assert via a fake client), with a fake key and a stubbed transport a match holds with evidence, and 429 is skipped. Test that scores are logged and that a restored track is not re-held. Mark with the same ffmpeg skip as test_transcode.py:44 plus fpcalc.
10. openapi: run only if the API surface changes (it should not; admin already exposes `hold_reason`, `matched_track_id`). Add the new env names to docs/operations/local-dev.md and the secrets note in docs/operations/deployment.md.

## Checks the worker runs
- In backend/: `uv run pytest`, `uv run ruff check . && uv run ruff format --check .`, `uv run pyright`.
- `uv run python -m watify.export_openapi` only if an API change is made (none expected).
- DB tests need `TEST_DATABASE_URL` (Neon dev branch or CI); fpcalc and ffmpeg on PATH for the integration tests.
- `uvx pre-commit run --all-files` (with `SKIP=pretty-format-kotlin` if no JDK).
- `sh ./verify` if the plan package changes.
- Push once: every push bills CI minutes (D-057).

## Open questions for the owner
1. Placement: (a) hybrid in `process_track` (fingerprint and duration, no embedding, no publish window), embedding dropped or used only as an optional later refinement; (b) all in `tracks.analyze_track` or a third job after the embedding exists, with a brief `ready` window; (c) make the processing job wait for the analysis (reverts D-051). Which, and does it need an ADR amending D-019/D-051?
2. Is dropping the embedding prefilter acceptable (the issue's text asks for it)? With under 10k tracks, duration alone is cheap.
3. AcoustID: who registers the application key and, because of the 2027-01-01 change, a user key? Should `acoustid_user_key` be a second secret? Flag default off?
4. Which fixtures define "a different fixture", and what BER threshold (no value is given in the issue or D-019)?
5. May a track be matched against a private, removed or unpublished track of another user, given `matched_track_id` is admin-visible only?
6. Where should AcoustID evidence live (`track_files` jsonb per this report, or `tracks`)? The existing column is on the per-version `track_analysis`.
7. Should a fingerprint or fpcalc failure hold, pass, or fail the track?

## Sources
Repository (all opened under /home/kchrapowicz/repo/Watify):
- briefs/issue-15-scout.md, AGENTS.md (via system context), plan.md (grep), docs/decisions-log.md (grep), docs/adr/0019, 0037, 0051, 0060 (read), docs/plan/issues.md (grep), docs/glossary.md (grep), docs/legal/privacy.md (grep), docs/requirements/non-functional.md (grep)
- docs/architecture/audio-pipeline.md, docs/architecture/data-model.md (grep)
- backend/src/watify/tracks/processing.py, transcode.py, analyze.py, jobs.py, service.py (grep); backend/src/watify/domain/tracks.py; backend/src/watify/settings.py; backend/src/watify/analysis/reads.py; backend/src/watify/moderation/actions.py; backend/src/watify/api/routers/admin.py (grep); backend/src/watify/migrations/versions/0001_baseline.py, 0009 (grep)
- backend/Dockerfile.worker, backend/Dockerfile.api (grep), backend/pyproject.toml (grep), .github/workflows/ci.yml (grep)
- backend/tests/fake_analyzer.py, backend/tests/fixtures/generate.py, LICENSES.md, backend/tests/integration/test_transcode.py, test_moderation.py (grep), backend/tests/conftest.py (grep)

Web:
- https://acoustid.org/webservice · lookup endpoint, required client key, duration, about 3 requests/s, 429 code 14, non-commercial terms, user key required from 1 January 2027 (code 21); fingerprint format only unconfirmed · seen 2026-12-11
- https://github.com/acoustid/chromaprint/releases · latest release v1.6.2 (October); asset names and linux x86_64 tarball unconfirmed (assets list did not load) · seen 2026-12-11
