# D-017. Uploads go straight to storage with a presigned PUT

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Audio files are large; the API runs on small free-tier machines.

## Decision

Clients upload the original file directly to object storage with one presigned PUT (content type pinned, 15-minute expiry); limits are 200 MB and 20 minutes of audio. After the client calls `POST /tracks/{id}/complete`, the API checks the object size with HEAD and the worker validates the content with ffprobe; anything over the limits or not audio is deleted and the track marked `rejected`. Multipart presigned uploads or tus come later only if 200 MB or unreliable networks become a problem.

## Reason

Bytes never pass through the API; one PUT is simple on web and Android; R2 cannot enforce size in a presigned PUT, so validation after upload is required anyway.

## Alternatives considered

- Presigned multipart (more client logic)
- tus resumable server (extra component)
- Upload through the API (bandwidth and memory on a 512 MB machine)

## Consequences

- The bucket needs a CORS rule allowing PUT from the web origin.
- Android uploads run in a WorkManager foreground job and restart from zero on failure (acceptable up to 200 MB).

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- [results/mobile-researcher.md](../../results/mobile-researcher.md)
