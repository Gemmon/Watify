# D-093. The cover inside an audio file is found by the client

- Status: accepted
- Date: 2026-12-18
- Decided by: the owner
- Log: [decisions log](../decisions-log.md)

## Context

Many audio files carry their cover inside: ID3 `APIC`, FLAC `PICTURE`, MP4 `covr`. Watify ignored it, so a track got the generated cover unless the uploader picked an image (#154).

## Decision

The client reads the cover when a file is picked, shows it in the upload form, and sends it through the cover upload that exists (D-018). What the form shows is what the track gets:

- The front cover comes first, or else the first usable picture.
- A cover picked by hand wins. On the web it is for every file of the batch; without one, each file has its own.
- A found cover can be removed; the track then gets the generated one.
- The limits are those of a picked cover: JPEG, PNG or WebP, at most 10 MB. A picture outside them, or one that cannot be drawn, is ignored without an error.

The web has its own reader (`web/src/upload/embedded-cover.ts`) for ID3v2.2 to 2.4, FLAC, MP4, WAV and AIFF. It reads the tags only, and before WAV and AIFF become FLAC (D-090), which drops them. Android uses the platform's `MediaMetadataRetriever` and keeps the cover as a file of the app, so an upload that waits can send it after a restart. A file that takes over 10 seconds to read goes without its cover.

## Reason

The uploader sees the cover before anything is published, and can refuse it. The API and the worker do not change.

## Alternatives considered

- **The worker takes it from the original:** one place for both clients, but no preview, and nothing for WAV and AIFF, which arrive as FLAC without their tags.
- **A library such as music-metadata:** reads far more than a cover; the five formats take about 300 lines without a dependency.

## Consequences

- Ogg and Opus files do not show their cover on the web.
- WAV files do not show theirs on Android: the platform does not read it (tried on Android 8.1). They upload without one.
- Tracks uploaded earlier keep what they have; their owner can add a cover in the editor (D-088).
