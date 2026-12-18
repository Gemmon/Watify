# D-088. Shorter original retention and source-aware compression

- Status: accepted
- Date: 2026-12-17
- Decided by: the owner on 2026-12-17, after measuring a four-minute CD-quality track
- Amends: [D-016](0016-object-storage-r2.md), [D-051](0051-analysis-decoupled-from-readiness.md), [D-018](0018-audio-delivery-progressive-aac.md) and [D-072](0072-limiter-sound.md)
- Log: [decisions log](../decisions-log.md)

## Decision

- Keep the original until one hour after successful analysis or seven days after the first
  terminal failure. A later success caps the deadline at one hour from that success.
  An earlier deadline still applies. The worker sweeps expired originals each time it starts,
  in the background once it serves wakes, and does not exit idle while the sweep runs.
  The daily cleanup remains the backstop.
- Encode new streams as AAC-LC at 160 kbps for lossless audio, unknown bitrates and lossy
  audio at or above 160 kbps. Use 128 kbps for lossy audio below 160 kbps. Record the
  target on the stream's `track_files` row. Migration 0017 adds a nullable column.
- On the web, a worker encodes supported PCM WAV and AIFF to FLAC before sending, preserving
  the samples. The multipart transfer and its resume copy use the FLAC. The 200 MB and
  20-minute limits apply to the file sent. Compressed formats, unsupported PCM variants,
  encoding failures and browsers without workers use the selected file.

## Reason

The measured WAV was 42.3 MB before processing and held about 47 MB with its stream,
peaks and covers. FLAC reduces upload size while preserving the WAV samples. Its size on
real CD audio still needs measurement. The owner accepted the small quality cost of
re-encoding a lossy source below 160 kbps to 128 kbps AAC to save about 1 MB per such
track. In the 128 kbps MP3 example, the stored total drops from 4.86 MB to about 3.9 MB.
The 128 kbps floor accounts for differences in codec efficiency, especially for Opus
and Vorbis. The seven-day failure window leaves time for an admin retry. The owner
chose to sweep during worker runs because the extra uptime would cost more than the
storage it would save. [Measurements and R2 estimates](../operations/deployment.md#media-storage)

## Consequences

Re-encoding from the upload ends once the original is deleted. Playback and new analyzer
versions use the stored stream, including for recent tracks (D-060). An original can
remain past its deadline until the next worker run or the daily cleanup. Existing original
deadlines stay in effect unless a new successful analysis shortens them. Existing streams
keep their original encode and have a null target bitrate.

## Source

- [Issue #120 plan and measurements](../plan/next/120-compression.md)
