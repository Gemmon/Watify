# #120 Compression: less storage, same quality

- Source: issue #120. Scope set with the owner 2026-12-16 (compress uploads before sending; stream bitrate and stored size) and narrowed 2026-12-17 after measuring one 4-minute track: the stream format stays AAC-LC 160 kbps (D-072); originals go 1 hour after a successful analysis; a stream is never larger than a lossy source needs; the web sends WAV and AIFF as FLAC.
- Done when: an original is deleted about 1 hour after its analysis succeeds, and still 7 days after a failed one; a lossy upload below 160 kbps gets a stream of at most 128 kbps, never above its own rate unless that is below 128 kbps, and lossless uploads and lossy ones of 160 kbps or more still get 160 kbps; a WAV picked on the web is sent as FLAC, decodes to the same samples, and the track becomes ready; `docs/operations/` records the storage numbers below.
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

## Steps

S1 **Originals 1 hour after a successful analysis.**
- `tracks/analyze.py` starts the original's clock (`_START_ORIGINAL_CLOCK`, `KEEP_ORIGINAL_FOR` in `tracks/processing.py`). Make the keep time depend on the outcome: 1 hour when the analysis succeeded, 7 days when it failed (so an admin retry can still run, D-051). Keep the `coalesce` rule: the first end counts, except that a later success after a failure shortens the wait to 1 hour.
- Periodic jobs run once a day (`.github/workflows/cron.yml`, D-079), so the daily `tracks.delete_expired_originals` cannot honour 1 hour alone. When a successful analysis commits, also defer one deletion of that track's original to run at `delete_after` (procrastinate `schedule_at` / `schedule_in`, with a queueing lock or idempotency key per track so retries do not stack). The deletion re-checks `delete_after <= now()` and that the object still exists, and is idempotent; the daily sweep stays as the backstop.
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
- In a Web Worker, encode PCM WAV and AIFF (16 and 24 bit, mono and stereo, any sample rate) to FLAC, reading the file in slices so memory stays bounded. Prefer a small encoder written here (fixed predictors with Rice coding, verbatim fallback, as libFLAC levels 0 to 2 do) over a dependency. If a library is clearly better, name it with its licence (BSD, MIT or Apache only; no GPL or AGPL in the web bundle) and the supervisor installs it.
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
