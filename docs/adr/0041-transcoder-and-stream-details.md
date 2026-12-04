# D-041. Transcoder and stream endpoint details

- Status: accepted
- Date: 2026-12-04
- Decided by: worker for #10 (claude-code); the user confirms or changes it at merge review
- Log: [decisions log](../decisions-log.md)

## Context

D-018 fixed the stream format (AAC-LC 160 kbps, 48 kHz stereo `.m4a`, faststart, -14 LUFS by two-pass loudnorm, 1,000 numpy peaks) and the `{url, expires_at}` stream answer; D-016 the 7-day life of originals. #9 left a `TrackProcessor` hook and three loose ends: tracks stuck in `uploaded`, deleting originals after `delete_after`, and deleting `cover-original` after resizing. #10 fills these in; this records the choices D-018 left open.

## Decision

- **Processor.** `watify.tracks.transcode.Transcoder` is what `make_processor` returns. It runs in a thread (`asyncio.to_thread`), in a temporary directory: download the original and hash it (SHA-256, for #12), ffprobe, two ffmpeg passes, peaks, covers, upload, `Ready`. ffmpeg and ffprobe are subprocesses found on `PATH`; the worker image installs Debian's `ffmpeg` package and the CI backend job installs Ubuntu's.
- **Rejections.** ffprobe finding no audio stream, or a zero duration → `not_audio`; a duration over 20 minutes (`MAX_DURATION_MS`; exactly 20:00 passes) → `too_long`. When ffprobe reports no duration, the encoded stream's duration is checked instead. ffmpeg exiting with a positive code while reading the file → `not_audio`; a killed ffmpeg (negative code), a timeout (15 min) or a storage error raises, so the queue retries.
- **Loudness.** Both passes first convert to stereo (`aformat=channel_layouts=stereo`), so pass 1 measures what is encoded (a mono file measured as mono would come out 3 LU too loud as stereo). `loudnorm=I=-14:TP=-1:LRA=20` with the pass-1 values and `linear=true`: a plain gain whenever the true peak allows it; otherwise loudnorm falls back to its dynamic mode. LRA 20 keeps most music in linear mode. Input quieter than -60 LUFS (silence) is encoded without normalisation. The -1 dBTP ceiling wins over -14 LUFS: a track whose peaks sit more than 13 dB above its loudness (a bare click track measured -25 LUFS in and came out about -20 LUFS) ends quieter than -14, as on Spotify without its limiter; loud tracks are always turned down to -14.
- **Encoding.** `-map 0:a:0 -map_metadata -1`, `aresample=48000`, `-ac 2 -c:a aac -profile:a aac_low -b:a 160k -movflags +faststart` (ffmpeg's native AAC encoder; no non-free libraries).
- **Peaks.** Computed from the encoded stream (what the player plays), decoded once more through a pipe to 8 kHz mono float: one max-abs per 16 samples (2 ms) while reading, then reduced to 1,000 bins with `np.maximum.reduceat`. Memory stays at about 2 MB for a 20-minute track. `peaks.json` is a plain JSON array of 1,000 numbers in [0, 1], three decimals, not normalised to the loudest bin.
- **Covers.** Pillow, EXIF-rotated, centre-cropped to squares, WebP quality 82 at 512 and 256; `cover-original` is deleted after the covers are uploaded. An unreadable image (or over 50 megapixels) is dropped with a log line; the track goes on without a cover. A retry after `cover-original` is already gone records the covers an earlier attempt uploaded.
- **Periodic jobs** (in `queue.PERIODIC_JOBS`, run by `POST /internal/cron`): `tracks.requeue_uploaded` enqueues `tracks.process_track` for tracks `uploaded` for over 5 minutes with no `todo` or `doing` job; `tracks.delete_expired_originals` deletes originals past `delete_after` in batches of 100 and keeps the row with `storage_key` null and `object_deleted_at` set (hash and fingerprint stay for D-019).
- **Stream endpoint.** `GET /tracks/{id}/stream` (`getTrackStream`, optional auth) checks `watify.visibility` like `GET /tracks/{id}` (404 for a track the caller may not see) and answers `{url, expires_at}` with a 1-hour presigned GET of `stream.m4a`; the owner gets 409 `stream-not-ready` before processing made a stream. Range requests work because Range is not part of the signature.
- **Storage client.** boto3 is set to compute and validate checksums only when required, so uploads are plain PUTs that SeaweedFS and R2 both accept.
- **Fixtures.** The fixture generator adds `music_120bpm.wav` (a sustained chord swelling on each beat, about 10 dB peak to loudness), the fixture of the end-to-end test, and writes `click_120bpm_reencoded.mp3` (128 kbps) when ffmpeg is on `PATH`, for #12's duplicate tests; `long_20min.wav` is now 20 min 1 s, so it is over the limit.

## Reason

Linear gain keeps the music's dynamics, and measuring the stereo signal makes -14 LUFS hold for mono uploads too. Peaks from the stream match what is heard, and per-block maxima keep memory bounded as the issue asks. Covers are optional, so a bad image should not cost the upload. A positive ffmpeg exit is the file's fault and retrying it would only end in `failed`; a killed process is ours and deserves a retry.

## Alternatives considered

- Dynamic loudnorm always (single pass): compresses every track.
- LRA 7 or 11: more tracks fall back to dynamic mode.
- Peaks from the original: different gain and length from what plays; needs a second decoder path for every input format.
- Normalising peaks to the loudest bin: loses the difference between quiet and loud tracks; clients can still scale.
- Rejecting the track for an unreadable cover: the cover is optional.
- A startup sweep instead of a periodic requeue: the worker on Fly starts often; the cron already runs.

## Consequences

- #11 (analysis) runs inside the same `process` call, after the stream exists; the original and the stream are both in the temporary directory until `process` returns.
- #31 (player) fetches `GET /tracks/{id}/stream` with the bearer token, sets `url` as the media source, asks again after `expires_at` (or on a 403 from storage), and draws `peaks_url` from `GET /tracks/{id}`.
- The worker image grows by Debian's ffmpeg (about 100 MB compressed).

## Sources

- [D-016](0016-object-storage-r2.md), [D-018](0018-audio-delivery-progressive-aac.md), [D-037](0037-upload-api-and-track-states.md)
- ffmpeg `loudnorm` filter documentation (two-pass, linear mode conditions)
