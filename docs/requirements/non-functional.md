# Non-functional requirements

How well Watify must work: performance, availability on the free tier, security, privacy, portability, cost, accessibility, compatibility, maintainability, observability, backups, licensing and store compliance. Same table format and priority rule as [functional.md](functional.md). Sources: [plan.md](../../plan.md), [the decisions log](../decisions-log.md) and [the approved issues](../plan/issues.md).

- Status: initial version, 2026-11-22. Numbers come from the plan, decisions and issues; where a number is derived rather than decided, the row says "derived" and the reasoning is under [Derived values](#derived-values).
- Facts that research marked "unconfirmed" are marked unconfirmed here too; the spike (#3) resolves most of them.

## Performance

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-001 | Search answers fast on the MVP catalogue size. | Must | The benchmark script over the 10,000-track seed reports p95 under 200 ms for `GET /search` with text and filters, with `EXPLAIN ANALYZE` notes in the PR. | plan.md § 8, D-020, #22 |
| NFR-002 | "More like this" answers fast on the MVP catalogue size. | Must | The benchmark over 10,000 seeded tracks reports p95 under 100 ms for `GET /tracks/{id}/similar`, with the chosen `hnsw.ef_search` recorded in the PR. | plan.md § 9, D-021, #24 |
| NFR-003 | JSON endpoints hold their latency under MVP-scale load. | Should | The manual k6 workflow runs the browse, search, stream-redirect and upload scenarios (about 50 virtual users) with p95 under 300 ms for JSON endpoints, and the results are recorded in `docs/testing/load-results.md`. | plan.md § 13, D-026, #44 |
| NFR-004 | Audio analysis has bounded CPU and memory per track. | Should | Processing a 20-minute fixture decodes once to 16 kHz mono, analyses bounded windows, streams through ffmpeg pipes, stays inside the worker machine's memory and records its timing. | plan.md § 5, #10, #11 |

## Availability and cold starts

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-005 | The API and the database scale to zero when idle and recover on the next request. | Must | After the Fly API machine has auto-stopped and Neon has suspended, one request to `/api/healthz` and one to `/readyz` succeed without manual action, and the cold-start and resume times measured in #3 are recorded in `docs/spikes/001-free-tier.md`. | plan.md § 15, D-006, #3, #47 |
| NFR-006 | The on-demand worker never loses a job, including one enqueued while it shuts down. | Must | An integration test where the wake call fails still runs the job on the next wake or `/internal/cron` call; a job enqueued while the worker is shutting down (its `/wake` answers 503) is picked up by the queue re-check before exit or by the retried wake, not by the nightly cron; and the worker exits after `WORKER_EXIT_WHEN_IDLE_SECONDS` of no work. | plan.md § 2, D-015, #5 |
| NFR-007 | Liveness and readiness are separately observable and every response names its release. | Must | `/healthz` returns 200 while the database is unreachable and `/readyz` does not, and every API response carries `X-Release` with the commit SHA. | plan.md § 2, D-028, #4 |
| NFR-008 | Analysis waits are visible, because growing waits are a D-006 move trigger. | Should | An admin view or the weekly budget report shows the time between enqueue and start for `process_track` jobs over the last week. | D-006, plan.md § 15 |

## Security

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-009 | Passwords are hashed with argon2id. | Must | Every stored password hash starts with `$argon2id$`, and no plaintext password appears in the database or in captured logs during the auth tests. | plan.md § 6, D-013, D-022, #14 |
| NFR-010 | Tokens follow D-022: HS256 access JWTs with a key id and 15-minute lifetime, random 256-bit refresh tokens stored only as hashes, 30-day refresh lifetime. | Must | A JWT with an unknown `kid`, a bad signature or a past `exp` returns 401, the `refresh_tokens` table holds no raw token value, and a refresh token older than 30 days returns 401. | D-022, #14 |
| NFR-011 | No token is readable by page JavaScript on the web, and Android stores tokens encrypted. | Must | The refresh cookie is set with `HttpOnly`, `Secure`, `SameSite=Strict` and `Path=/api/auth`, `localStorage` and `sessionStorage` hold no token, and the Android DataStore file is encrypted with a Keystore-backed key; a `POST /auth/refresh` that carries the refresh cookie and `X-Client: android` returns no refresh token in its body. | D-022, D-023, D-025, #14, #30, #35 |
| NFR-012 | Auth and posting endpoints are rate-limited; an in-process limiter is enough while one API machine runs. | Must | API tests receive HTTP 429 past the configured limit on register, login, refresh, password reset and comment posting. | plan.md § 2, § 6, D-022, #14, #21 |
| NFR-013 | Every object-level action checks ownership or role (OWASP API "broken object-level authorization" class). | Must | API tests call each owner-only or admin-only endpoint (publish, complete, overrides, comment edit, playlist edit, admin actions, private playlist read) as another user and get 403 or 404 with no state change. | #9, #19, #21, #23, #26 |
| NFR-014 | Input is validated on the server and errors never leak internals. | Must | Schemathesis against the API container reports zero 5xx responses, no error body contains a stack trace, and uploaded content is judged by ffprobe, never by the client's content type alone. | plan.md § 2, D-017, D-026, #41 |
| NFR-015 | Secrets never enter the repository; configuration comes only from environment variables. | Must | gitleaks (pre-commit and CI) flags a test branch with a fake key, and `.env.example` holds placeholders only. | AGENTS.md, D-006, D-027, #1, #46 |
| NFR-016 | Dependencies and images are scanned and containers run without root. | Must | Dependabot opens PRs for uv, npm, gradle, docker and actions, Trivy fails a PR image with a fixable HIGH or CRITICAL finding, Semgrep runs on PRs, and the API image's user is not root. | D-027, #4, #46 |
| NFR-017 | The media bucket is private and presigned URLs are short-lived and never logged. | Must | Unsigned GETs to `watify-media` are denied, upload URLs expire after 15 minutes and stream URLs after 1 hour, and logs captured during upload and stream tests contain no presigned query string. | D-016, D-017, D-018, #8 |
| NFR-018 | Internal surfaces stay private. | Must | The worker's `/wake` is reachable only on its Flycast private address, and `POST /internal/cron` without the `CRON_SHARED_SECRET` value is refused. | plan.md § 15, D-015, #5, #47 |

## Privacy

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-019 | Data is kept no longer than its retention period: email tokens 24 h, unfinished drafts 24 h, incomplete multipart uploads 1 day, originals 7 days, refresh tokens 30 days, database backups 14 days. | Must | Tests and the R2 lifecycle file show each item gone after its period, and `backups/` never holds an object older than 14 days. | plan.md § 4, § 6, D-016, D-028, #8, #9, #51 |
| NFR-020 | Deletion and export are self-service and idempotent; deleted accounts leave the backups within 14 days (derived). | Must | Deletion and export complete from the app and the web without staff action, and running `delete_account` twice for one user leaves the same end state. | D-029, D-028, #16 |
| NFR-021 | The privacy policy names every processor. | Must | The privacy-policy draft in `docs/legal/` names Cloudflare, Neon, Fly.io, Sentry and the email provider with their purpose (AcoustID is not used since D-062). | plan.md § 10, #27 |
| NFR-022 | Error reports carry no personal data. | Must | A test error raised during a request that contains an email address and a token reaches Sentry without either value. | D-028, #50 |
| NFR-023 | Data stays in the EU regions chosen for the free tier. | Should | The owner's confirmation in #49 shows Neon in `aws-eu-central-1`, Fly apps in `fra` and the R2 bucket location Europe. | plan.md § 15, D-006, #49 |

## Portability

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-024 | The D-006 portability rules hold: same images everywhere, env-only config, storage only through the S3 API, the job queue in Postgres, no provider SDK in application code. | Must | The VPS dry run (#52) runs the same image digests as production with only environment changes, and a dependency check of `backend/` finds no Neon, Fly or Cloudflare SDK. | AGENTS.md, D-006, D-015, D-016, #52 |
| NFR-025 | Postgres major version and extensions match across Neon, local, CI and the VPS. | Must | `SELECT version()` reports the same major in all four environments and each has `vector`, `pg_trgm`, `unaccent` and `citext`. | D-006, D-014, #2, #3 |
| NFR-026 | Moving from the free tier to the VPS stays a half-day to one-day job. | Should | The #52 dry run from a restored backup to a passing smoke test finishes within one working day and its duration is recorded in the runbook. | D-006, plan.md § 15, #52 |

## Cost

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-027 | Watify runs at $0 inside the free tiers and warns before a limit is hit. | Must | The weekly budget workflow prints Neon storage and compute-hours, R2 storage and Fly usage, and opens or updates a GitHub issue when Neon storage passes 800 MB, compute-hours pass 80, R2 passes 8 GB or the Fly bill passes $5. | plan.md § 15, D-006, D-028, #50 |
| NFR-028 | GitHub Actions stays within the private repository's 2,000 minutes a month (estimate about 1,200). | Must | `docs/operations/ci-minutes.md` records measured minutes per PR type, and the monthly projection including nightly and backup jobs is below 2,000. | plan.md § 14, D-007, D-027, #45 |
| NFR-029 | The Pages proxy carries only small JSON requests (Workers Free: 100k requests a day); audio and uploads go straight to R2. | Must | During a play test and an upload test, no audio or file bytes pass through `/api/*`. | D-023, D-017, D-018 |
| NFR-030 | The free phase uses at most 3 Fly machines and no hosted staging. | Should | `flyctl` lists at most 3 machines across `watify-api` and `watify-worker`, and CI is the only pre-production gate. | D-006, D-027 |

## Accessibility

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-031 | The web player and dialogs are keyboard-operable with labelled controls. | Must | A Playwright test plays, pauses, seeks, skips and opens and closes the report dialog with the keyboard only, and every player control and dialog field has an accessible name in the accessibility snapshot. | plan.md § 11, #31, #34 |
| NFR-032 | The web app targets WCAG 2.2 AA for the player, dialogs and core screens, and respects reduced motion (target set by the documentation brief, no ADR yet). | Should | With `prefers-reduced-motion: reduce` emulated no UI animation runs, and an audit of the player, dialogs, upload and settings screens against WCAG 2.2 AA has no open failure before the closed beta. | plan.md § 11 |

## Compatibility

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-033 | The web app works in current Chrome, Firefox and Safari, including the refresh cookie and playback with seeking. | Must | The spike confirms the cookie in all three (#3, item 6) and Playwright projects for Chromium, Firefox and WebKit log in, play and seek a fixture stream. | D-018, D-023, #3, #31 |
| NFR-034 | Android supports minSdk 26 and the target SDK Google Play requires at release time. | Must | The app's Gradle config sets `minSdk = 26` and the release AAB is accepted by the Play internal testing track. | D-025, #35, #48 |

## Maintainability

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-035 | Backend domain modules keep at least 80% test coverage. | Must | The `tests` service fails when coverage on `watify/domain` drops below 80%. | plan.md § 13, D-026, #40 |
| NFR-036 | CI runs only the components a PR touches and one `ci-gate` job decides merge readiness. | Must | A PR touching only `web/` runs web jobs plus ci-gate, and ci-gate is green only when every triggered job passes. | plan.md § 14, D-027, #45 |
| NFR-037 | The OpenAPI contract is the single source for both clients and breaking changes are caught. | Must | A PR with a stale `backend/openapi.json` fails the drift check, and a PR that removes a response field fails the oasdiff check. | AGENTS.md, D-024, D-025, D-026, #41, #45 |
| NFR-038 | Migrations are expand/contract and reversible. | Must | CI runs `alembic upgrade head`, `alembic downgrade base` and `alembic upgrade head` on a fresh `pgvector/pgvector` container, and no migration drops a column the previous release still reads. | AGENTS.md, plan.md § 3, #6 |
| NFR-039 | Every project command runs natively on Windows, macOS and Linux without Docker, and CI runs the same commands. | Must | On a clean clone on a Windows machine, the backend and web commands in AGENTS.md pass and the API answers `/readyz` against a Neon dev branch; the same commands pass in CI. | AGENTS.md, D-031, #2, #40 |

## Observability

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-040 | Errors from API, worker, web and Android reach Sentry with the release set to the commit SHA. | Must | A test error from each of the four components shows in Sentry with release equal to the deployed SHA. | plan.md § 15, D-028, #50 |
| NFR-041 | Logs are structured JSON with a request id. | Must | Every API log line is valid JSON, and all lines of one request share the same request id. | plan.md § 2, D-028, #4 |

## Backups

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-042 | A nightly encrypted database backup gives an RPO of at most 24 hours (derived). | Must | The nightly workflow stores `backups/YYYY-MM-DD.dump.age` in R2 every night, encrypted to `BACKUP_AGE_RECIPIENT`, and objects older than 14 days are gone. | plan.md § 15, D-028, #51 |
| NFR-043 | A monthly restore drill proves the backups and keeps the RTO within 4 hours (derived target). | Must | The documented restore of the latest dump into a fresh Neon branch succeeds with matching row counts, and the drill log records its duration. | plan.md § 15, D-028, #51 |

## Licensing compliance

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-044 | Essentia (AGPL-3.0) and its CC BY-NC-SA 4.0 weights are used only while Watify is non-commercial and only behind the analyzer interface. | Must | A check finds `essentia` imported only inside the analyzer module, and the licensing review row (#29) exists before opening beyond the team. | AGENTS.md, D-005, D-007, #11, #29 |
| NFR-045 | Every third-party asset and binary has a recorded licence: CC0 fixtures, ffmpeg notices, no GPL waveform tool (Chromaprint is not used since D-062). | Must | Every non-generated fixture has an entry in `backend/tests/fixtures/LICENSES.md`, peaks are computed with numpy, and #29 records the ffmpeg notice decision. | D-018, D-019, D-026, #7, #29 |
| NFR-046 | AcoustID is used only non-commercially, behind a feature flag and at most 3 requests per second. | Won't | Dropped by D-062 (2026-12-11): AcoustID is not used. Was: with the flag off or no key set no AcoustID request leaves the worker, and a burst test never exceeds 3 requests per second. | D-019, #12 |

## Store compliance

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| NFR-047 | Google Play UGC rules are met: terms accepted before posting, in-app report and block, and a staffed moderation queue. | Must | The #53 launch checklist is ticked, including a named moderator and a stated response time. | D-009, D-029, #26, #53 |
| NFR-048 | Account deletion is available in the app and through a public web URL, and that URL is entered in Play Console. | Must | The owner confirms in #39 that the account-deletion URL from #34 is set in Play Console and the in-app path works on the internal-testing build. | D-029, #34, #39 |
| NFR-049 | The playback foreground service is declared correctly and the Data safety form is complete. | Must | The manifest declares `foregroundServiceType="mediaPlayback"` and `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, and the owner confirms the Play Console foreground-service declaration and Data safety form in #39. | D-025, #36, #39 |

## Derived values

- **RPO 24 hours** (NFR-042): D-028 decides one `pg_dump` per night and nothing in between, so the worst case loses up to one day of writes. Neon Free keeps a 6-hour history (D-006), which may give a fresher restore point for incidents noticed within 6 hours, but that is a provider feature and not part of the backup design.
- **RTO 4 hours** (NFR-043): D-028 sets a monthly drill but no recovery time. 4 hours (half a working day) is derived from D-006's "half a day to a day" for a full move, of which a database restore is one part. The owner holds the age private key offline (#49), so the owner's availability bounds the real RTO. The first drill (#51) replaces this target with a measured value.
- **Backups and deletion** (NFR-020): deleted data stays in older dumps until they expire; with 14-day retention (D-028) it is gone from all backups 14 days after deletion.

## Open questions

1. No availability target or cold-start budget is decided for the free phase; NFR-005 only requires recovery and records the measured times.
2. Neither D-006 nor #50 gives a number for "analysis waits grow"; NFR-008 has no threshold and no issue implements the measurement.
3. WCAG 2.2 AA (NFR-032) comes from the documentation brief, not from a decision; it needs an ADR to become binding.
4. No browser version policy beyond "current Chrome, Firefox and Safari" is decided.
5. Media objects in R2 (`stream.m4a`, covers, peaks) have no backup; only the database is dumped. A lost object cannot be regenerated after the original is deleted (D-016).
6. Backups live in the same R2 account as the media they describe.
7. No coverage gate is decided for `web/` or `android/`.
8. Log retention on Fly and in the free phase is not researched or decided.
