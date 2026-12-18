# Issue split: the Android app from the website (tracked here, not on GitHub)

- Plan: [Android app from the website](next/android-website-distribution.md), "the plan" below; decision D-096, [accepted on 2026-12-18](../adr/0096-android-distribution-from-the-website.md). Split with `split-plan` ([.agents/skills/split-plan/SKILL.md](../../.agents/skills/split-plan/SKILL.md)).
- **Tracked in this file, not on GitHub (owner, 2026-12-18).** The owner reviewed this split and chose not to publish these issues: they are done one after another from this file, and the Issue column stays empty. Only A4 lives on GitHub, as the new body of #48. Each row's state and closing note go in the Done section at the end.
- A4 is not a new issue: it is the new body of #48 (the plan, § 10). The other rows are new issues.
- Worker models as in [issues.md](issues.md): **claude-opus-5-5** for signing, the release workflow and the public API endpoint (mistakes there cost users their installs or leak a URL); **claude-sonnet-5-5** for screens, copy, tests and docs; **claude-haiku-5-5** for a mechanical file; **owner** for steps only the owner can do.

| # | Title | Source | Done when | Waits on | Blocked by | Worker | Issue |
|---|---|---|---|---|---|---|---|
| A1 | Owner: create the Android release key and store it as secrets | the plan § 2 | The owner and JJaneq each confirm in the issue that they hold a copy of the keystore that opens with the password, the four `ANDROID_RELEASE_*` repository secrets exist, `android/release-cert.sha256` with the certificate fingerprint is on `main`, a tag ruleset lets only admins create `android-v*` tags, and the Google Cloud project `watify` has an Android OAuth client for `app.watify` with the release SHA-1. | owner |  | owner |  |
| A2 | Release build: version from the tag and the release signing config | the plan § 3 | With a throwaway test keystore in the four environment variables, `./gradlew :app:assembleRelease -Pwatify.versionCode=10203 -Pwatify.versionName=1.2.3` gives an APK that `apksigner verify` accepts and whose badging shows `versionCode` 10203 and `versionName` 1.2.3; without the variables the build still succeeds unsigned and CI's `android` job is green. |  |  | claude-opus-5-5 · high |  |
| A3 | API: the latest Android release and its download | the plan § 5, § 6 | `uv run pytest` against SeaweedFS passes the cases of § 6 (200 with a `download_url` that returns the APK's bytes, 404 without a manifest, 503 for a broken one, 302 from `/app/android/apk`), `openapi.json` and both generated clients are regenerated, and `ci-gate` is green. |  |  | claude-opus-5-5 · high |  |
| A4 | Android release to R2 from a tag (new body of #48) | the plan § 4 | Pushing `android-v1.0.0` builds an APK signed with the release key, whose fingerprint matches `android/release-cert.sha256`, and puts it and `app/android/latest.json` in R2; a run that fails before the end changes nothing in R2. |  | A1 | claude-opus-5-5 · high |  |
| A5 | Web: the `/download` page, its footer link and the one-time Android redirect | the plan § 7 | In CI, the unit tests and the Playwright test of § 7 pass: an Android phone's agent on a deep link lands on `/download`, "Continue in the browser" opens the deep link and the next visit is not redirected; iPhone, desktop, an Android tablet and Googlebot's smartphone agent are never redirected; the page is in all five languages; the redirect is off unless `VITE_ANDROID_DOWNLOAD_REDIRECT` is set. |  |  | claude-sonnet-5-5 · high |  |
| A6 | Web: `assetlinks.json` with the release fingerprint | the plan § 7 | `web/public/.well-known/assetlinks.json` names `app.watify` with the fingerprint in `android/release-cert.sha256`, a check in CI fails when the two differ, and the deployed web serves the file as `application/json`. |  | A1 | claude-haiku-5-5 · medium |  |
| A7 | Android: update check, "Update available" and the version in Settings | the plan § 8 | Section V is in `docs/mobile/android-contract.md` on `main`, the tests of § 8 pass in CI's `android` job, and `android/scripts/check-literals.sh` passes with the new strings in all five languages. |  |  | claude-sonnet-5-5 · high |  |
| A8 | Docs and issues after D-096 | the plan § 9, § 10 | D-096 is `accepted` in the log and its ADR with the owner's answers, every file named in § 9 is updated, `sh ./verify` passes, and, with the owner's yes to each text, #39 is closed as not planned, #48 has A4's body, #53's Android line is changed and `docs/plan/issues.md` shows all three. |  |  | claude-sonnet-5-5 · medium |  |
| A9 | First release installed on the test phone | the plan § 11 | The owner reports in the issue that 1.0.0 installed from `/download` on the LG-M250 (with what Play Protect showed), that 1.0.1 was offered by "Update available" and installed over it with the session kept, and that the redirect is on in production while a desktop and an iPhone are not redirected. | owner | A1 | owner, with claude-sonnet-5-5 · medium for the tags and any copy change |  |
| A10 | **Deferred (owner, 2026-12-18).** Owner: register `app.watify` with Google's developer verification | the plan § 12 | The owner reports in the issue that an Android Developer Console account exists, the package name `app.watify` is registered with the fingerprint in `android/release-cert.sha256`, and the console shows `Registered`; and that the pages named in the plan's Risks were read again, with any change to the plan noted there. | owner | A1 | owner |  |

Every section of the plan has an issue: § 1 is scope (carried by every issue), § 2 A1, § 3 A2, § 4 A4, § 5 and § 6 A3, § 7 A5 and A6, § 8 A7, § 9 and § 10 A8, § 11 A9, § 12 A10.

## Order

A1 can start at once. A2, A3 and A8's docs part can be built in parallel; A4 needs A2 and waits on A1; A5 and A7 need A3's generated clients; A6 waits on A1; A10 waits on A1 and can run while A2 to A7 are built (it needs a locally signed APK, not a release); A9 comes last and needs A4 to A7 and A10. #53 then points at A9 for its Android line (A8). #43's Maestro flows run before the first tag, as before every release.

The owner chose (b) in § 5 (the API endpoint over the private bucket), so A3 stays as written; a public bucket was the other way and is not planned.

## Issue bodies

### A1. Owner: create the Android release key and store it as secrets

```
Source: docs/plan/next/android-website-distribution.md § 2
Done when: The owner and JJaneq each confirm in the issue that they hold a copy of the keystore that opens with the password, the four ANDROID_RELEASE_* repository secrets exist, android/release-cert.sha256 with the certificate fingerprint is on main, a tag ruleset lets only admins create android-v* tags, and the Google Cloud project watify has an Android OAuth client for app.watify with the release SHA-1.
Waits on: owner
Worker: owner

The key that signs the APK is the app's identity: losing it forces every user to uninstall to update.
- Create a PKCS12 keystore with keytool: one RSA 4096 key, alias watify-release, validity at least 30 years, one password.
- Keep an offline copy (for example an encrypted USB stick or the password manager) and give JJaneq (GitHub JJaneq, a team member) a second offline copy, in person or through an end-to-end-encrypted channel, never through GitHub, chat or email in plain text; the password goes by a different way than the file and is kept apart from it. Each of the two writes in their own notes where their copy is.
- Add repository secrets (names only here): ANDROID_RELEASE_KEYSTORE_BASE64, ANDROID_RELEASE_KEYSTORE_PASSWORD, ANDROID_RELEASE_KEY_ALIAS, ANDROID_RELEASE_KEY_PASSWORD.
- Commit the certificate's SHA-256 fingerprint (keytool -list -v) as one line to android/release-cert.sha256.
- A repository ruleset that lets only admins create tags android-v*.
- In Google Cloud (project watify), an Android OAuth client for package app.watify with the release key's SHA-1 (keytool -list -v), next to the debug-only client made for #17; without it Google sign-in fails in release builds.
- Either of the two may rotate the CI secrets or revoke a copy, and tells the other. Never paste the keystore, a password or base64 into an issue, a PR or a chat.

Decisions: D-096
```

### A2. Release build: version from the tag and the release signing config

```
Source: docs/plan/next/android-website-distribution.md § 3
Done when: With a throwaway test keystore in the four environment variables, ./gradlew :app:assembleRelease -Pwatify.versionCode=10203 -Pwatify.versionName=1.2.3 gives an APK that apksigner verify accepts and whose badging shows versionCode 10203 and versionName 1.2.3; without the variables the build still succeeds unsigned and CI's android job is green.
Worker: claude-opus-5-5 · high

- android/app/build.gradle.kts: versionCode and versionName from the Gradle properties watify.versionCode and watify.versionName, defaults 1 and "1.0".
- A release signingConfig from ANDROID_RELEASE_KEYSTORE_FILE, ANDROID_RELEASE_KEYSTORE_PASSWORD, ANDROID_RELEASE_KEY_ALIAS, ANDROID_RELEASE_KEY_PASSWORD; used only when all four are set.
- A small script (android/scripts/version-from-tag.sh) that turns android-vX.Y.Z into the two properties (X*10000 + Y*100 + Z), refuses anything else and Y or Z of 100 or more; tested.
- android/README.md: how to build a signed release locally with a test keystore. The test keystore is generated in the test, never committed.

Decisions: D-096, D-025
```

### A3. API: the latest Android release and its download

```
Source: docs/plan/next/android-website-distribution.md § 5, § 6
Done when: uv run pytest against SeaweedFS passes the cases of § 6 (200 with a download_url that returns the APK's bytes, 404 without a manifest, 503 for a broken one, 302 from /app/android/apk), openapi.json and both generated clients are regenerated, and ci-gate is green.
Worker: claude-opus-5-5 · high

- GET /app/android (no account): the manifest app/android/latest.json read through Storage, cached in memory for 60 s, answered as AndroidRelease without apk_key and commit, plus a 1-hour presigned download_url and download_expires_at. 404 problem no-android-release; 503 problem for a manifest that does not parse.
- GET /app/android/apk: 302 to a fresh presigned URL of the current APK.
- Both rate-limited per client IP with RateLimiter; Cache-Control: no-store; never log the URLs.
- python -m watify.app_release seed <apk> writes a manifest and the file to the local bucket for local runs and browser tests.
- Regenerate backend/openapi.json, the web client and the Android client (./gradlew :api:generateApiClient) in the same PR; paths are only added.

Decisions: D-096, D-006, D-016, D-018
```

### A4. Android release to R2 from a tag (new body of #48)

```
Source: docs/plan/next/android-website-distribution.md § 4
Done when: Pushing android-v1.0.0 builds an APK signed with the release key, whose fingerprint matches android/release-cert.sha256, and puts it and app/android/latest.json in R2; a run that fails before the end changes nothing in R2.
Blocked by: #<A1>
Depends on: #<A2>, #45
Worker: claude-opus-5-5 · high

- .github/workflows/android-release.yml on push of tags android-v* only.
- Gate: tag format; the commit is on main; ci-gate passed for it (gh api); every ANDROID_RELEASE_* and R2_* secret set, or fail with a clear error.
- Build :app:assembleRelease with the version from the tag; apksigner verify --print-certs equals android/release-cert.sha256; aapt2 badging shows the version and minSdk.
- Refuse a version_code not above the current latest.json.
- Upload with the AWS CLI to the S3 endpoint: app/android/<code>/watify-<name>.apk (Content-Type application/vnd.android.package-archive, Content-Disposition attachment with the file name), app/android/<code>/mapping.txt, then app/android/latest.json (Cache-Control: no-cache) last. Manifest fields: the plan § 4.
- Job summary: version, size, SHA-256, fingerprint.
- docs/operations/android-release.md: how to release (Maestro flows of #43 first), a failed run, rolling forward, a lost or leaked key. Link it from docs/operations/ci-cd.md.

Decisions: D-096, D-027
```

### A5. Web: the `/download` page, its footer link and the one-time Android redirect

```
Source: docs/plan/next/android-website-distribution.md § 7
Done when: In CI, the unit tests and the Playwright test of § 7 pass: an Android phone's agent on a deep link lands on /download, "Continue in the browser" opens the deep link and the next visit is not redirected; iPhone, desktop, an Android tablet and Googlebot's smartphone agent are never redirected; the page is in all five languages; the redirect is off unless VITE_ANDROID_DOWNLOAD_REDIRECT is set.
Depends on: #<A3>
Worker: claude-sonnet-5-5 · high

- web/src/routes/download.tsx with the content of § 7 (version, date, size, Android 8.0 or newer, notes, Download, Continue in the browser, install steps, Play Protect, SHA-256 and fingerprint with copy, the iPhone and desktop text, the "not available yet" state).
- The decision in one tested module: Android phone by Client Hints or user agent, the bot list first, navigator.webdriver, the excluded paths, the stored choice (localStorage watify.android-download), next accepted only as a same-origin path.
- The redirect in the root route's beforeLoad, first page load only, behind VITE_ANDROID_DOWNLOAD_REDIRECT.
- An "Android app" link in the footer for everyone.
- Every text in en, pl, fr, de and es.

Decisions: D-096, D-091
```

### A6. Web: `assetlinks.json` with the release fingerprint

```
Source: docs/plan/next/android-website-distribution.md § 7
Done when: web/public/.well-known/assetlinks.json names app.watify with the fingerprint in android/release-cert.sha256, a check in CI fails when the two differ, and the deployed web serves the file as application/json.
Blocked by: #<A1>
Worker: claude-haiku-5-5 · medium

- The Digital Asset Links statement for package app.watify, relation delegate_permission/common.handle_all_urls, with the release fingerprint.
- A small CI check (in the web job) that compares it with android/release-cert.sha256.
- After the first release (#<A9>), adb shell pm get-app-links app.watify shows the web host verified; note it in the issue.

Decisions: D-096, D-087
```

### A7. Android: update check, "Update available" and the version in Settings

```
Source: docs/plan/next/android-website-distribution.md § 8
Done when: Section V is in docs/mobile/android-contract.md on main, the tests of § 8 pass in CI's android job, and android/scripts/check-literals.sh passes with the new strings in all five languages.
Depends on: #<A3>
Worker: claude-sonnet-5-5 · high

- Write rules V1 to V6 of the plan into the contract first (after section M).
- The check at start and on foreground, at most every 24 hours, silent on failure, skipped in debug builds; last check and the version put off by "Later" in DataStore.
- The dialog with version, notes, Download and Later; Download opens WEB_BASE_URL + /api/app/android/apk in the browser; no install permission.
- Settings: the app's version and "Check for updates".
- X-Client-Version (the versionCode) on every API request, next to X-Client, as a rule in S (decided by the owner, 2026-12-18).
- Tests with MockWebServer and fake stores, the cases listed in § 8.

Decisions: D-096, D-068, D-091
```

### A8. Docs and issues after D-096

```
Source: docs/plan/next/android-website-distribution.md § 9, § 10
Done when: D-096 is accepted in the log and its ADR with the owner's answers, every file named in § 9 is updated, sh ./verify passes, and, with the owner's yes to each text, #39 is closed as not planned, #48 has A4's body, #53's Android line is changed and docs/plan/issues.md shows all three.
Worker: claude-sonnet-5-5 · medium

- D-025 and D-027: the clauses named in § 9 marked as superseded by D-096, the rest kept; "Amended" lines.
- android.md (Stack, the checklist as a store-and-safety checklist, Release flow), architecture/overview.md, plan.md (marked, not rewritten), NFR-034, NFR-048, NFR-049, docs/README.md.
- Move the plan from docs/plan/next/ to docs/plan/done/ when every other issue is closed.
- GitHub: show the owner each comment and body first; close #39 as not planned with a comment naming D-096; replace #48's title and body with A4's; change #53's checklist line to point at #<A9>.

Decisions: D-096, D-025, D-027, D-029
```

### A9. First release installed on the test phone

```
Source: docs/plan/next/android-website-distribution.md § 11
Done when: The owner reports in the issue that 1.0.0 installed from /download on the LG-M250 (with what Play Protect showed), that 1.0.1 was offered by "Update available" and installed over it with the session kept, and that the redirect is on in production while a desktop and an iPhone are not redirected.
Waits on: owner
Blocked by: #<A1>
Depends on: #<A4>, #<A5>, #<A6>, #<A7>, #43
Worker: owner, with claude-sonnet-5-5 · medium for the tags and any copy change

- Before the tag: A10 is deferred (owner, 2026-12-18); say in the issue what Google's pages say now about apps installed from a website (the plan, Risks, checked 2026-12-18).
- Run the Maestro flows (#43), tag android-v1.0.0, install from /download on a fresh Chrome, compare SHA-256 and fingerprint, sign in (with a password, and with Google once Google sign-in is in the app, #17), play a track.
- Tag android-v1.0.1, open 1.0.0, take the update.
- Set VITE_ANDROID_DOWNLOAD_REDIRECT for the production build; check desktop and iPhone agents.
- Put what Play Protect showed into the /download copy if it differs.

Decisions: D-096
```

### A10. Owner: register `app.watify` with Google's developer verification

**Deferred (owner, 2026-12-18).** The owner does not register for now: Google's verification does not apply to apps installed from a website yet (the plan, Risks, checked 2026-12-18), and its global rollout is announced for 2027 without a date. Without it, from that rollout users must turn on Android's advanced install flow to install or update. Revisit before the rollout; A9 no longer waits on it.

```
Source: docs/plan/next/android-website-distribution.md § 12
Done when: The owner reports in the issue that an Android Developer Console account exists, the package name app.watify is registered with the fingerprint in android/release-cert.sha256, and the console shows Registered; and that the pages named in the plan's Risks were read again, with any change to the plan noted there.
Waits on: owner
Blocked by: #<A1>
Worker: owner

Google's developer verification does not yet apply to an APK installed from a website (checked 2026-12-18) and is to reach all certified phones in 2027; an unregistered app then needs each user to set up Android's "advanced flow" first.
- Sign up in the Android Developer Console (developer.android.com/developer-verification): a full distribution account as an individual, $25, a government-issued photo ID and proof of address, a verified phone and email. The limited distribution account (50 devices) is too small.
- Register the package name app.watify with the SHA-256 fingerprint from android/release-cert.sha256; the console asks for an APK signed with the release key (a local build from #<A2> signed with the key is enough).
- Read the pages in the plan's Risks again and note any change.
- Never paste an ID, a document or the keystore into an issue.

Decisions: D-096
```

## Done

One line per finished row, in the shape of the AGENTS.md closing comment (`done:` / `worker:` / `commit:`).

- A2 — done: version from the tag (scripts/version-from-tag.sh, 31 cases) and release signing from the four ANDROID_RELEASE_* variables in app/build.gradle.kts; unsigned assembleRelease builds and android-v1.2.3 gives versionCode 10203 / versionName 1.2.3, but the signed check with a throwaway keystore waits on the human (the guardrail hook refuses an agent-made .p12) and CI waits on a push · worker: claude-code · claude-opus-5-5 · high · commit: f4fcc51
- A3 — done: `GET /app/android` (manifest read through Storage, cached 60 s, AndroidRelease with a 1-hour presigned `download_url`; 404 `no-android-release`, 503 for a broken manifest or storage) and `GET /app/android/apk` (302 to a fresh presigned URL), public, 60 per hour per client address, `Cache-Control: no-store`; `python -m watify.app_release seed`; openapi.json, the web client (`pnpm gen:api`) and the Android client (`:api:generateApiClient`) regenerated. Ran here: web lint, format, typecheck, build, 272 web unit tests, `check:api`, `:api:compileKotlin`, `:app:lintDebug`, `sh ./verify`. Not run here (no uv, no Python 3.14): the backend's unit and SeaweedFS tests, ruff, pyright and `export_openapi --check`; the openapi.json entries were rendered with FastAPI 0.115 from the router's decorators, so the Done when (pytest against SeaweedFS, ci-gate green) waits on CI · worker: claude-code · claude-opus-5-5 · high · commit: 2c29e81
- A1 — done: release key created by the owner; the four ANDROID_RELEASE_* secrets, `android/release-cert.sha256`, the tag ruleset on `android-v*` (admin bypass) and the release Android OAuth client are in place; JJaneq's copy: not yet confirmed; closed by the owner on 2026-12-18 · worker: owner · commit: be23a7d
- A5 — done: `/download` page (`web/src/routes/download.tsx`, `web/src/download/DownloadPage.tsx`: version, date, size, Android version, notes, SHA-256 and signing certificate with copy buttons, install steps, Play Protect, the iPhone/desktop note, the "not available yet" and quiet error states; the download links to `/api/app/android/apk`), the "Android app" footer link, and the one-time redirect of Android phones in the root route's `beforeLoad` (pure decision in `src/lib/android-download.ts`; first load only; stored choice `watify.android-download`; `next` only as a same-site path; off unless `VITE_ANDROID_DOWNLOAD_REDIRECT` is `true`, which `deploy.yml` passes from the repository variable of that name); copy in en, pl, fr, de, es. Ran here: web lint (with the i18n check), format:check, typecheck, build, `check:api`, 350 web unit tests (78 new), `sh ./verify`. Not run here: the Playwright test `web/e2e/android-download.spec.ts` (no Playwright browser on this machine; it is only type-checked and linted), so the Done when (the e2e with the flag on, ci-gate green) waits on CI · worker: claude-code · claude-sonnet-5-5 · high · commit: db568b3
- A7 — done: the update check and its UI, rules V1 to V6 written first in `docs/mobile/android-contract.md` (section V after M, `X-Client-Version` in S1 and P1) and a line in `android.md`. At start and on every foreground (`repeatOnLifecycle(STARTED)` in `WatifyNavHost`) `UpdateChecker` reads `GET /app/android` when the last answer is more than 24 hours old; DataStore keys `update_last_check`, `update_later_code`, `update_later_at` in the settings file; silent on any failure (a failed try is not stored but the process does not repeat it within 24 hours), 404 `no-android-release` is an answer, never in debug builds; a release is offered when `version_code` > `BuildConfig.VERSION_CODE` and the SDK >= `min_sdk`; dialog "Update available" with notes, "Download" opens `<WEB_BASE_URL>/api/app/android/apk` in the browser (`downloadAndroidApk()` is never called, no install permission) and "Later" hides that version for 7 days; Settings (guests too) shows the version and "Check for updates" with checking, up to date, update available (with Download) and couldn't-check states; `X-Client-Version` on every API request through `ClientHeaderInterceptor`; 11 strings in en, pl, fr, de, es. Ran here: `:app:testDebugUnitTest :app:lintDebug` (811 tests, 12 failed, exactly the 12 known DataStore and Uploads ones; 42 new tests in `UpdateCheckerTest`, `UpdateViewModelTest`, `DataStoreUpdateStoreTest`, `SessionRequestsTest`, `OkHttpStoragePutTest`; lint passed), `check-literals.sh`, all keys present in the four translated catalogs, `sh ./verify`. Not done here: nothing was run on a phone or in CI, so the Done when (Section V on `main`, the tests green in CI's `android` job) waits on the push and merge · worker: claude-code · claude-sonnet-5-5 · high · commit: 879d36e
- CI for A2, A3, A5 and A7 — CI run 50374583745 on bda713e passed every job (backend 365 unit and 353 integration, web-e2e, android, ci-gate), so their "waits on CI" notes are settled; A3's hand-built `openapi.json` passed `export_openapi --check` · checked by the supervisor on 2026-12-18
- A8 — done: D-025 and D-027 amended by D-096; `android.md` store and safety checklist and release flow, `overview.md`, `plan.md`, NFR-034/047/048/049, `issues.md` (#39 not planned, #48 as A4, #53 points at A9), glossary, vision; #39 closed as not planned and #53's line changed on GitHub with the owner's yes · worker: claude-code · claude-sonnet-5-5 · medium · commit: 0a7e1c8
- A6 — done: `web/public/.well-known/assetlinks.json` with the release fingerprint, `web/scripts/check-assetlinks.mjs` in `pnpm lint` keeps it equal to `android/release-cert.sha256`, and the decide script runs the web job when that file changes; serving with `application/json` is checked after the first deploy · worker: claude-code · claude-haiku-5-5 · medium · commit: f8fe658
- A4 — done in code, Done when not yet met: `.github/workflows/android-release.yml` (gates, signed build, fingerprint and badging checks, upload, `latest.json` last, cleanup of an unpublished upload) and `docs/operations/android-release.md`; dry-run under WSL with fake tools; only a real `android-v*` tag on `main` proves it (A9) · worker: claude-code · claude-opus-5-5 · high · commit: d43b77d
