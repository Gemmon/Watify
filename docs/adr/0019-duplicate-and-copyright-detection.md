# D-019. Duplicate and copyright detection: Chromaprint plus AcoustID lookup

- Status: superseded by D-062 (2026-12-11, the owner: no duplicate check)
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Users upload music; stores expect a takedown process. Chromaprint detects near-identical audio only; AcoustID's web service is free for non-commercial use (D-005); paid recognition APIs (ACRCloud) have no free tier.

## Decision

On every upload the worker computes a SHA-256 of the file and a Chromaprint fingerprint (fpcalc 1.6.x). Exact or near matches against other Watify tracks (candidates by duration and embedding similarity, confirmed by fingerprint bit-error rate) put the new track in `held_for_review`. An AcoustID lookup (non-commercial, 3 requests/s) flags tracks that match a known released recording for review. Nothing is published automatically when flagged.

## Reason

Free, catches re-uploads of the same file and of known commercial releases, and gives moderators evidence; fits the non-commercial status.

## Alternatives considered

- ACRCloud or Audible Magic (paid)
- No automated check (takedown only)

## Consequences

- Covers, remixes and pitch-shifted copies are not detected; the report and takedown process covers them (D-029).
- An AcoustID application key is an owner task (external accounts issue); without it the lookup is skipped.
- If Watify becomes commercial, AcoustID needs a commercial plan.
- The SHA-256 and the Chromaprint fingerprint are properties of the uploaded file, not of an analyzer version: they are stored on the original file record (`track_files`) and survive re-analysis backfills. Wording aligned on 2026-11-22 after the docs-writer review (results/docs-writer.md, Disagreements and gaps).

## Sources

- [results/audio-ml-researcher.md](../../results/audio-ml-researcher.md)
- <https://acoustid.org/webservice>
- <https://github.com/acoustid/chromaprint>
