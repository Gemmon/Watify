# D-038. Legal texts ship with the API and are published as terms versions

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

D-029 requires terms of use, a privacy policy and a copyright and takedown policy, served by the app, with terms accepted before posting. #14 built terms versions, acceptance at registration and `require_current_terms`. #27 needs the texts, a way to serve them and re-acceptance of a newer version.

## Decision

- The drafts live in `docs/legal/` (`terms.md`, `privacy.md`, `copyright.md`) for people to read and review. Each carries "DRAFT. Not legal advice. Pending owner approval (#28)" and square-bracket placeholders for what only the owner knows.
- The API ships a copy as package data in `backend/src/watify/legal/texts/<version>/`, so it reaches the Docker image (whose build context is `backend/`). The folder name is the `terms_versions.version` the text belongs to. A unit test keeps the two copies identical.
- `GET /legal/{doc}` (`terms`, `privacy`, `copyright`; public) answers the Markdown of the current terms version, with `version` and `published_at`. A current version with no shipped text answers 404; it never falls back to an older text.
- One terms version covers all three documents: a change to any of them is a new version folder and a new `terms_versions` row, and users accept again.
- Migration 0004 inserts the row for `2026-12-04-draft`, newer than the placeholder from 0002. No schema change. Publishing a later version is a migration like this one plus a text folder, in one pull request.
- `POST /me/terms` with `{terms_version}` records the acceptance of the current version (409 `terms-outdated` for any other value). Until then, posting endpoints answer 403 `terms-not-accepted` (`require_current_terms`, from #14).

## Reason

Texts in the package cannot drift from the version users accept and need no storage, admin screen or network fetch; they are plain files reviewed in pull requests. Keeping a readable copy in `docs/legal/` serves the owner's review (#28), and the test makes the duplication safe. Publishing through a migration keeps the version row and the text deployed together.

## Alternatives considered

- Only `docs/legal/` as source, copied into the image by the Dockerfile: the build context is `backend/`, so it needs a wider context or a build step.
- Texts in the database: needs an admin editor and review outside git.
- One terms version per document: users would face three acceptance flows, and the privacy policy is not something one "accepts" separately.

## Consequences

- Until #28 closes, the current terms version is a draft. Closed-beta users accept a draft text; the owner replaces it with an approved version (new folder, new migration) before opening beyond the team.
- Every published version needs a text folder in the same release.
