# #120 Compression: less storage, same quality

- Source: issue #120. Scope set with the owner 2026-12-16 (compress uploads before sending; stream bitrate and stored size) and narrowed 2026-12-17 after measuring one 4-minute track: the stream format stays AAC-LC 160 kbps (D-072); originals go 1 hour after a successful analysis; a stream is never larger than a lossy source needs; the web sends WAV and AIFF as FLAC. On 2026-12-17 the owner also chose that the worker is not kept awake for the 1-hour deletion: an original goes at the next worker run after its deadline, or at the nightly cleanup at the latest.
- Done when: an original is deleted at the first worker run at least 1 hour after its analysis succeeds (the nightly cleanup at the latest), and the worker never stays up only to wait for that, and still 7 days after a failed one; a lossy upload below 160 kbps gets a stream of at most 128 kbps, never above its own rate unless that is below 128 kbps, and lossless uploads and lossy ones of 160 kbps or more still get 160 kbps; a WAV picked on the web is sent as FLAC, decodes to the same samples, and the track becomes ready; `docs/operations/` records the storage numbers below.
- Worker: Codex · high (S1, S2, S3); supervised by Claude Code.
- Depends on: nothing; built on `main` at 016e105 (uploads, #116, #121 merged).
- Decision: next free number at merge (D-085 at the time of writing). Amends D-016 and D-051 (how long originals stay) and D-018 / D-072 (stream bitrate per source).

## Measured (2026-12-17, Watify's own transcode functions, one 4-minute CD-quality track)

| Upload | Original | Kept forever (stream + peaks + covers) |
|---|---|---|
| WAV 16-bit | 42.3 MB | 4.86 MB |
| FLAC of real CD audio | about 21-27 MB (50-65 % of WAV) | 4.86 MB |
| MP3 320 kbps | 9.6 MB | 4.86 MB |
| MP3 192 kbps | 5.8 MB | 4.86 MB |
| MP3 128 kbps | 3.8 MB | 4.86 MB today, about 3.9 MB after S2 |

The stream is 99 % of what is kept. Peaks are about 6 KB, the two WebP covers about 18 KB. Originals cost the most while they wait: today a WAV upload holds about 47 MB for 7 days.

## State (2026-12-17)

| Part | State |
|---|---|
| S1, S2, S4 | Built by Codex in worktree `../Watify-120`, uncommitted; still keeps the worker awake for the deletion (to change, see S1); Postgres suite not run yet |
| S3 | Built by Codex on `feat/issue-120-flac` (`../Watify-120-web`), uncommitted; 8 generated files decode to identical samples with ffmpeg; web checks pass (182 unit tests); size target not met yet (see S3); Playwright not run yet |

Next: send S1's worker change and S3's size target to Codex; run the backend suite and Playwright; merge `feat/issue-120-flac` into this branch; push.

## Steps

S1 **Originals 1 hour after a successful analysis.**
- `tracks/analyze.py` starts the original's clock (`_START_ORIGINAL_CLOCK`, `KEEP_ORIGINAL_FOR` in `tracks/processing.py`). Make the keep time depend on the outcome: 1 hour when the analysis succeeded, 7 days when it failed (so an admin retry can still run, D-051). Keep the `coalesce` rule: the first end counts, except that a later success after a failure shortens the wait to 1 hour.
- Periodic jobs run once a day (`.github/workflows/cron.yml`, D-079). When a successful analysis commits, defer one deletion of that track's original to `delete_after` (procrastinate `schedule_at`, one pending per track so retries do not stack). The deletion re-checks `delete_after <= now()` and that the object still exists, and is idempotent; the daily `tracks.delete_expired_originals` stays as the backstop.
- **The worker is not kept awake for these deletions** (owner, 2026-12-17): a pending deletion must not count in the idle check (`worker.py` `_PENDING_JOBS`), so on Fly the machine still stops when idle. The deletion runs when the worker next runs for any job, or at the nightly cleanup. Extra machine time costs more than the few cents of storage saved.
- Nothing else may need the original after a successful analysis: check every reader of `original_key` / kind `original` (processing retry, analysis retry, admin retry, backfill, account export, moderation) and say in the report what each does once the original is gone.
- A new `ACTIVE_ANALYZER_VERSION` then reaches recent tracks through the backfill from the stream, like older ones (D-060).

S2 **A stream no larger than the source needs.**
- `tracks/transcode.py` encodes every upload at `STREAM_BITRATE = "160k"`. Choose the bitrate per track from the probe (`Probe.codec`, `Probe.bit_rate`):
  - lossless or PCM sources (flac, alac, wav/pcm_*, aiff, wavpack, ape) and unknown bit rates: 160 kbps;
  - lossy sources (mp3, aac, vorbis, opus, wma, ...) at 160 kbps or more: 160 kbps;
  - lossy sources below 160 kbps: 128 kbps. Never go below 128 kbps: Opus and Vorbis are more efficient than AAC, so matching their rate would lose quality.
- Record the bitrate used on the stream's `track_files` row if a column for it exists; if one is needed, a nullable column in an expand-only migration (0017).
- Tests: a 96 kbps MP3 fixture and a 128 kbps MP3 give a 128 kbps stream; a 192 kbps MP3 and a FLAC give 160 kbps; the loudness fixtures stay within 1 LU of -14 LUFS at 128 kbps.

S3 **Web: send WAV and AIFF as FLAC.**
- In a Web Worker, encode PCM WAV and AIFF (16 and 24 bit, mono and stereo, any sample rate) to FLAC, reading the file in slices so memory stays bounded. Prefer a small encoder written here over a dependency.
- **Size target.** The first version (fixed predictors only, channels independent) made 20-27 MB from 4-minute tracks where ffmpeg's FLAC made 9-13 MB. Add LPC subframes (windowed autocorrelation, Levinson-Durbin, quantized coefficients, orders up to 8 or 12, chosen per frame by encoded size) and stereo decorrelation (left/side, right/side, mid/side, chosen per frame). Done when the output is within 10 % of `ffmpeg -c:a flac -compression_level 5` on the measured tracks, still decodes to identical samples, and a 4-minute track encodes in reasonable time (report it; the first version took about 6 s in node). If a library is clearly better, name it with its licence (BSD, MIT or Apache only; no GPL or AGPL in the web bundle) and the supervisor installs it.
- Show "Preparing … %" before sending; Cancel stops it. The multipart transfer and the resume copy (D-076, D-078) use the FLAC blob, with `audio/flac`; the 200 MB and 20-minute limits apply to the FLAC.
- Already compressed files (MP3, AAC, Ogg, Opus, FLAC) and unusual WAV variants (float, extensible formats the encoder does not handle) are sent as they are. If the encoder fails, or Web Workers are missing, send the original.
- Load the encoder only on the upload pages, inside the worker.
- Tests: unit tests for the bit writer, Rice coding and frame headers (CRC-8 and CRC-16 against known values); a round-trip check that the supervisor runs with ffmpeg (a node script that encodes a WAV fixture to FLAC; `ffmpeg -i out.flac -f md5 -` equals the WAV's PCM MD5); Playwright: picking a WAV fixture uploads an `audio/flac` object and the track becomes ready.

S4 **Docs.** ADR and log row; `docs/architecture/audio-pipeline.md` (original lifetime, bitrate rule, FLAC on upload); `docs/architecture/data-model.md` (`delete_after`); `docs/operations/` storage numbers (the table above and R2 totals at 1,000 and 10,000 tracks); `docs/requirements/functional.md` (WAV accepted up to the limit after compression); the D-016 consequence about originals.

## Checks

```
cd backend && uv run ruff check . && uv run ruff format --check . && uv run pyright && uv run pytest && uv run python -m watify.export_openapi --check
cd web && corepack pnpm lint && corepack pnpm typecheck && corepack pnpm test && corepack pnpm build
```

Transcoder tests need ffmpeg (CI and the Docker test image have it); Playwright runs in CI and in the supervisor's Docker stack.

## Risks

- Deleting originals within an hour ends re-processing of a track from its upload; accepted by the owner 2026-12-17 (re-encoding existing tracks is out of scope anyway).
- A source's reported bit rate can be wrong or missing (VBR, odd containers): unknown means 160 kbps.
- Encoding a long WAV takes time on slow phones: the "Preparing" step shows progress and can be cancelled.

## Out of scope

Changing the stream codec or the 160 kbps default (the owner keeps AAC-LC 160 kbps); re-encoding existing tracks; lossy compression of uploads; cover and image compression; adaptive streaming.
