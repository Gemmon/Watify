# D-069. Faster processing: one measuring decode, and uploads before analysis

- Status: accepted
- Date: 2026-12-16
- Decided by: the user approved the direction (2026-12-16); the details are the main agent's recommendation, for the review of this change
- Log: [decisions log](../decisions-log.md)

## Context

Making a 4-minute track playable took about 32 s on one CPU (mean of 12 CC0 tracks). About 12 s of that was `loudnorm` measuring the loudness, and the finished stream was decoded again for the waveform. The worker runs one job at a time in queue order, so the analysis of one track also held up the next upload.

## Decision

- Pass 1 is ffmpeg `ebur128`, and the same decode gives the waveform's peaks, scaled by the gain of pass 2. Pass 2 stays `loudnorm` with the measured values (amends D-041).
- The original is no longer hashed: only the duplicate check needed it (D-062). The `sha256` column stays until a contract migration; new `original` rows leave it null.
- Jobs have a priority. `tracks.process_track` runs at 0, `tracks.analyze_track` at -10, `analysis.backfill` at -20. A running job is not interrupted.

## Reason

The same tracks now take about 22 s, with the stream within 0.7 LU of -14 LUFS. `ebur128` and `loudnorm` agreed within 0.1 LU on the six tracks compared. Someone waits for a track to become playable; nobody waits for its genre.

## Alternatives considered

- **Plain gain instead of pass 2:** leaves dynamic music quieter than the target (a Grieg recording by about 3 LU).
- **Gain with a limiter, and ffmpeg's fast AAC coder:** about 7 s in total on four tracks. It changes the sound, so it waits for a listening test (issue split, U2 and U3).
- **A second worker or more concurrency:** 1 GB of memory fits one analysis (spike 001).

## Consequences

- Loudness is measured to 0.1 LU instead of 0.01.
- The waveform shows the original with a fixed gain, so single bars can differ where `loudnorm` works dynamically.
- A steady flow of uploads delays analysis; it catches up when the queue is quiet.

## Sources

- D-018, D-041, D-051, D-062
- [Audio pipeline](../architecture/audio-pipeline.md)
