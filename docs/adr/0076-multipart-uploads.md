# D-076. Multipart uploads for resuming a transfer

- Status: accepted
- Date: 2026-12-16
- Decided by: implementation choice for local delivery, for owner review
- Log: [decisions log](../decisions-log.md)

## Decision

Clients opt in by creating the draft with `POST /tracks/multipart`, which needs `size_bytes` and answers no link for the whole file. `POST /tracks` keeps its one-PUT answer, so the contract check (D-063) sees no break. The owner calls `upload-parts` to learn which parts arrived and get signed PUT URLs for the missing 8 MiB slices. Each URL identifies its upload and part number. Storage supplies sizes and ETags via ListParts. The worker and the API share the assembly path under the track row lock. If storage completed before a database rollback, the next attempt finds the assembled object by HEAD. If an ETag changes during completion, a later check lists the parts again.

The existing 24-hour draft lifetime also applies to multipart. Discard, rejection, stale-draft cleanup and account deletion abort open uploads when deleting their storage prefixes. The existing [R2 lifecycle rule](../../infra/r2-lifecycle.json) aborts abandoned multipart sessions after one day.

## Reason

A client that loses its connection can keep the parts that reached storage. An explicit opt-in keeps the single-PUT protocol available to older clients. The application deadline bounds temporary storage and follows the existing renewal rules.

## Alternatives considered

An optional `size_bytes` on `POST /tracks`, with `upload` null in the answer, was built first: it makes a required response field nullable, a break for every generated client. Answering a whole-file link for these drafts too is unsafe: that PUT writes to the same object as the assembled parts, so it can skip the exact size check or overwrite a finished upload.

Resending the whole file loses progress. Recording parts in Postgres would require a browser callback for each PUT and could miss completed parts when a page closes.

## Sources

- [Cloudflare R2 S3 API compatibility](https://developers.cloudflare.com/r2/api/s3/api/)
- [Cloudflare R2 multipart limits](https://developers.cloudflare.com/r2/objects/upload-objects/)
- [Cloudflare R2 lifecycle policies](https://developers.cloudflare.com/r2/buckets/object-lifecycles/)
