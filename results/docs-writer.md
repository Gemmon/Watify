receipt: sha256 7b142c1ab10db90ba92ebb7af0506ee042e8bdf59e9c42e0fbf836cc57fcc4e8

# docs-writer result (skill watify-docs v1, 2026-11-22)

Inputs read: `plan.md`, `AGENTS.md`, `docs/decisions-log.md`, all 31 files in `docs/adr/` (template plus D-001 to D-030), `docs/plan/issues.md` (53 issues with bodies), and the four research files in `results/`. No other file was read, created or changed besides the 13 docs below and this result file. A read-only node script (kept outside the repo) checked the requirement tables, every relative link, same-file anchors, FR/NFR cross-references, Mermaid blocks for `#` and `;`, and file sizes: no problems.

## Files written

| Path | Lines |
|---|---|
| docs/README.md | 99 |
| docs/glossary.md | 87 |
| docs/product/vision.md | 151 |
| docs/requirements/functional.md | 223 |
| docs/requirements/non-functional.md | 137 |
| docs/architecture/overview.md | 269 |
| docs/architecture/data-model.md | 464 |
| docs/architecture/audio-pipeline.md | 181 |
| docs/api/overview.md | 223 |
| docs/testing/strategy.md | 121 |
| docs/operations/deployment.md | 224 |
| docs/operations/vps-migration.md | 150 |
| docs/mobile/android.md | 233 |

## Counts

- FR rows: 106 (`FR-001` to `FR-106`, 17 area tables; 90 Must, 10 Should, 1 Could, 5 Won't).
- NFR rows: 49 (`NFR-001` to `NFR-049`, 13 tables; 42 Must, 7 Should).

Note: every row has Priority Must, Should, Could or Won't and a non-empty one-sentence acceptance criterion, verified by script. The FR count is above the brief's 60-90 aim because every MVP feature, both clients and the administration area each got their own testable rows; the NFR count (49) is above the 25-40 aim for the same reason. Priorities are derived by a stated rule in `functional.md` (Must = MVP scope and beta journey or store rule; Should = planned but the beta can open without it; Could = polish; Won't = "Not in the MVP"); the inputs assign none.

## Disagreements and gaps

### Conflicts between plan, decisions and issues (not resolved silently)

1. **Google sign-in on Android.** D-010 says "Google (OIDC authorization code + PKCE on web and Android)". `plan.md § 6`, D-025 and #15 use Credential Manager on Android, posting a Google ID token to `/auth/google/token`. The docs follow D-025 (the later, more specific decision that the plan and issues also follow). D-010's wording needs an update through the decision process.
2. **"More like this" order.** #24's `Done when` says results are "ordered by embedding distance"; `plan.md § 9` and D-021 re-rank with MMR, which changes that order. FR-055 tests filters and the per-uploader cap, not the order; #24 should be reworded.
3. **Search document.** D-020 builds the `tsvector` over title, artist display name, tags and genre labels; `plan.md § 3` and #6 call it a generated column on `tracks`. A generated column cannot read `users.display_name` or analysis/override genre labels (which also change with `ACTIVE_ANALYZER_VERSION`). #6 must choose denormalised columns or a trigger.
4. **Report targets.** `plan.md § 10` and D-029 list track, comment and user; #26 and #34 add playlists (consistent with AGENTS.md's UGC rule for playlists and profiles). Docs follow the superset in #26.
5. **Budget thresholds.** D-006 gives "Neon storage passes ~800 MB, compute-hours run low, Fly bill passes $5, analysis waits grow, real backups needed". #50 adds numbers not in D-006 ("compute-hours > 80", "R2 > 8 GB"; R2 is not a D-006 move trigger). "Analysis waits grow" has no number and no issue measures it (NFR-008 added as Should).
6. **Account deletion versus kept data.** D-029 says deletion removes "the whole account and its content"; `plan.md § 6` and #16 keep anonymised listen events. The legal drafts (#27, #28) should confirm this satisfies the store rule "delete entire record" quoted in the mobile research.
7. **Play Console declarations.** #37 runs uploads as a `dataSync` foreground job, but #39 declares only `mediaPlayback`; the mobile research says foreground-service types are declared in Play Console.
8. **Fingerprint storage.** `plan.md § 3` stores `fingerprint` in `track_analysis`, which is per (track, analyzer, model_version); the Chromaprint fingerprint is model-independent (D-019), so it is duplicated on every backfill.
9. **Privacy processors.** #27 lists Cloudflare, Neon, Fly.io, Sentry, the email provider and AcoustID; Google (sign-in) and GitHub (Actions runs pg_dump with database access) are not listed.
10. **Load versus benchmark budgets.** #44 uses p95 < 300 ms for JSON endpoints under k6, while `plan.md § 8` and § 9 set 200 ms (search) and 100 ms (similar) as single-run benchmarks. Kept both as separate requirements (NFR-001 to NFR-003).
11. **Folder naming.** AGENTS.md moves finished plans to `docs/plans/done/` while the split lives in `docs/plan/issues.md`.

### Derived values (stated as derived in the docs)

- RPO 24 hours (nightly dump, D-028) and RTO 4 hours (derived from D-006's half-day move estimate; bounded in practice by the owner holding the age private key). The first restore drill (#51) should replace the RTO.
- WCAG 2.2 AA comes from this documentation brief, not from a decision; NFR-032 marks it as "no ADR yet".
- Success metrics in `vision.md` use only targets the plan and issues already define; beta size, engagement, correction-rate and moderation response-time targets are open.

### Not decided in the inputs (written as open questions in the docs)

- Accounts: whether unverified accounts can log in; whether password or email change revokes other sessions; numeric rate limits and `Retry-After`; word-filter list and owner.
- Tracks: no endpoints to edit a published track's metadata or delete a single track; handling of an expired 15-minute upload URL (no re-issue endpoint); avatar storage key layout; expiry of presigned cover and peaks URLs.
- Analysis: how the two BPM estimates combine and when `octave_flag` is set; how `top_genre` is derived from top-3 styles; which audio `loudness_lufs` is measured on (after normalisation it is always about -14 LUFS, and backfills read stream files); whether the first analysis reads the original or the stream file; duplicate thresholds; treatment of the "Non-Music" genre; embedding dimension n (unconfirmed in research); worker size and CPU time per track (spike #3).
- Recommendations: definition of "completed", recency half-life, MMR lambda; "not own" in More like this read as "not the caller's tracks"; export contents (listen history, audio files).
- API: URL versioning; how long fields survive for old Android builds; problem `type` URIs and extension members; `Page[T]` field names; whether the Pages Function strips `/api` (inferred from `/api/healthz` vs `/healthz`); missing endpoints for public profile, a user's playlists, change email/password paths, admin failed-job retry and backfill paths, public deletion page data.
- Data model: playlist position gaps after a cascaded track delete; replies by other users cascading when a deleted user's comment goes; listen events on track deletion; audit-log retention; enum values for `visibility` and `users.status`.
- Testing: coverage gates for `web/` and `android/`; whether Schemathesis and the full compose stack fit every backend PR in the minute budget.
- Operations: no availability target or cold-start budget; log retention; no backup of R2 media objects (stream files cannot be regenerated after originals are deleted) and backups stored in the same R2 account; on-call and moderation response time; read-only token names for the budget workflow (#50) missing from #49; web rollback mechanism; which secrets go to which Fly app; cron route and frequency; transactional email provider not chosen.
- VPS move: Caddy needs a hostname but no domain is bought (D-023); Android `prod` calls the Fly hostname directly (D-023), so the move needs a stable hostname or a new app release; no write-freeze mechanism; image registry choice (D-027 leaves it to the runbook); backup method on the VPS; rollback window length.
- Android: module split; SimpleCache size; whether the generated client is committed; cache keying by track id and single-flight token refresh are written as recommendations, not decisions.
- Store: Google Play developer fee and closed-testing rules for new personal accounts were not researched (marked unconfirmed / open).

### Research facts kept marked "unconfirmed"

Fly autostart through Flycast and staying inside $5; Neon Postgres 18 and extension availability; Procrastinate on Neon; Pages Function cookie forwarding; branch protection on private Free repos; essentia CPU time and accuracy; Discogs-EffNet dimension; TempoCNN code licence; Discogs data terms for commercial use; ffmpeg `loudnorm` parameters and ffmpeg licence; R2 lifecycle rules; Hetzner 4 GB tier price; licences of Maestro, Playwright, k6, Trivy and Testcontainers; CLAP training-data provenance and HeartCLAP weight licence; UPF licence price; Play developer fee; iOS `audio` background mode; DMCA process as a store requirement.

## Instruction-like text found

Process rules addressed to contributors and issue workers; treated as data and described in the docs, not acted on by this job:

- AGENTS.md: "A worker closes its issue with a comment in exactly this shape:" (no issue was worked here).
- AGENTS.md: "A new decision about how Watify is built gets an ADR in `docs/adr/` and a row in `docs/decisions-log.md` with its reason, in the same pull request." (No ADR or log row was added; the brief forbids changing those files, so undecided items are listed as open questions instead.)
- docs/decisions-log.md: "To add a decision: copy the ADR template, add a row here, in the same pull request." (link text and target omitted from the quote)
- docs/plan/issues.md: "Each body below is published as written, between its markers."
- docs/plan/issues.md, issue #17: "Write only the names in the issue."; issue #49: "write only secret names in the issue, never values" (consistent with the brief: the docs hold secret names only).
- docs/plan/issues.md, issue #44: "never against production without the owner's yes." (recorded in the test strategy).
- results/ops-researcher.md quotes a vendor notice: "We recommend upgrading to v0.76.2 and redeploying container images" (Trivy release notes); not followed.

No text in the inputs tried to direct this documentation job. No key, password, token, cookie or signed link was copied into the docs or this file.
