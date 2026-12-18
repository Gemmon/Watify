# D-016. Object storage: Cloudflare R2 in production, SeaweedFS locally

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Audio egress is the biggest cost driver of a streaming app. The MinIO community repository was archived on 2026-04-25 and LocalStack's open repository on 2026-03-23.

## Decision

One private R2 bucket `watify-media` for stream files, peaks, covers and temporary originals; every read goes through presigned GET URLs. Local development and tests use SeaweedFS (Apache-2.0) as the S3 endpoint. Original retention and stream bitrate now follow [D-090](0090-temporary-originals-and-audio-compression.md).

## Reason

R2 has zero egress fees and 10 GB free; keeping only the stream copy (about 4-5 MB per track) fits about 2,000 tracks in the free 10 GB, then costs $0.015/GB-month. SeaweedFS is maintained and S3-compatible with presigned URLs and multipart.

## Alternatives considered

- Backblaze B2 (cheaper storage, egress free up to 3x stored)
- AWS S3 (egress dominates)
- MinIO (archived)
- Garage

## Consequences

- Originals expire one hour after successful analysis or seven days after terminal failure. The worker sweeps them each time it starts, in the background once it serves wakes, with a daily backstop. The AAC stream is the kept copy for playback and re-analysis. [D-090](0090-temporary-originals-and-audio-compression.md)
- R2 presigned URLs work only on the S3 endpoint, not on custom domains, and do not support POST policies: size limits are enforced after upload (D-017).
- A public bucket with a custom domain for covers can come later for caching.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- <https://developers.cloudflare.com/r2/pricing/>
- <https://developers.cloudflare.com/r2/api/s3/presigned-urls/>
- <https://github.com/minio/minio>
