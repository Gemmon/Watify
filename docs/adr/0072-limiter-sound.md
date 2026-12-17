# D-072. Loudness by one gain and a limiter

- Status: accepted
- Date: 2026-12-16
- Decided by: the user chose it (option B, 2026-12-16) after listening samples were made
- Log: [decisions log](../decisions-log.md)

## Context

After D-081 most of the time to make a track playable went into `loudnorm`, which applies the loudness. On most real music it left its linear mode and adjusted the volume through the song. Three versions of four tracks were made to listen to: A, the sound so far; B, one gain and a limiter; C, the same with ffmpeg's fast AAC coder.

## Decision

- Option B. Pass 2 is one gain for the whole track to -14 LUFS, `aresample=48000`, then `alimiter` with a ceiling of 0.84 (about -1.5 dBFS). It replaces `loudnorm` (amends D-018, D-041 and D-081).
- The AAC coder stays ffmpeg's default, not the fast one.
- Silence (below -60 LUFS) still gets neither gain nor limiter.

## Reason

Measuring and encoding a 4-minute track now takes about 12 s on one CPU (mean of 13 CC0 tracks, 9 to 20 s). One gain also keeps the song's own contrast between quiet and loud parts.

## Alternatives considered

- **A, keep `loudnorm`:** 23 to 29 s on the four tracks, and it can change the volume within a song.
- **C, the fast AAC coder too:** about 7 s, but it compresses less carefully. Originals are deleted, so a poorer stream could not be made again.

## Consequences

- The limiter works on samples, so -1 dBTP is no longer guaranteed. The 13 tracks came out between -2.8 and +0.2 dBTP, at -14.0 to -14.4 LUFS. `loudnorm` reached +0.7 dBTP on the same four tracks.
- Very spiky tracks lose some attack and may end up quieter than the target.
- Busy electronic music encodes slowest: one track took 20 s.
- Tracks processed earlier keep their sound.
- The waveform is an estimate: the original's peaks times the gain, capped at the limiter's ceiling (0.84), since the stream is not decoded again (D-081).

## Sources

- D-018, D-041, D-081
- [ffmpeg `alimiter`](https://ffmpeg.org/ffmpeg-filters.html#alimiter)
- [Audio pipeline](../architecture/audio-pipeline.md)
