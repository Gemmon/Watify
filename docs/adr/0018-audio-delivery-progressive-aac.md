# D-018. Audio delivery: progressive AAC with presigned URLs

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Music needs no adaptive bitrate at MVP scale; HLS adds files, signing complexity and Opus is not in Apple's HLS spec.

## Decision

The worker transcodes every upload once to AAC-LC 160 kbps, 48 kHz stereo `.m4a` with faststart, loudness-normalised to -14 LUFS integrated (two-pass ffmpeg loudnorm), and computes waveform peaks (about 1,000 bins, JSON) with numpy. `GET /tracks/{id}/stream` answers 302 to a presigned GET URL valid for 1 hour; players use HTTP Range requests for seeking.

## Reason

One file per track plays natively in every browser and in ExoPlayer, seeks with Range requests, and keeps storage small; numpy peaks avoid the GPL audiowaveform binary.

## Alternatives considered

- HLS segments (adaptive bitrate, more complexity)
- Opus/WebM (smaller, weaker Apple support)
- Keeping lossless originals (fills R2 Free fast)

## Consequences

- Range reads count as R2 Class B operations (10M free per month: ample at this scale).
- HLS is reconsidered only if buffering problems show in data.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- <https://developer.apple.com/documentation/http-live-streaming/hls-authoring-specification-for-apple-devices>
