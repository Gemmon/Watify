# Issue split: the Android app from the website (DRAFT, not published)

- Plan: [Android app from the website](next/android-website-distribution.md), "the plan" below; decision D-096, [proposed](../adr/0096-android-distribution-from-the-website.md). Split with `split-plan` ([.agents/skills/split-plan/SKILL.md](../../.agents/skills/split-plan/SKILL.md)).
- **DRAFT, 2026-12-18. Nothing is published.** The owner reviews the plan, answers its "Open for the owner" points and accepts D-096 or not; only after their yes are these issues published on `Gemmon/Watify`. A-numbers are placeholders until the issues exist; the Issue column stays empty until then.
- A4 is not a new issue: it is the new body of #48 (the plan, § 10). The other rows are new issues.
- Worker models as in [issues.md](issues.md): **claude-opus-5-5** for signing, the release workflow and the public API endpoint (mistakes there cost users their installs or leak a URL); **claude-sonnet-5-5** for screens, copy, tests and docs; **claude-haiku-5-5** for a mechanical file; **owner** for steps only the owner can do.

| # | Title | Source | Done when | Waits on | Blocked by | Worker | Issue |
|---|---|---|---|---|---|---|---|
| A1 | Owner: create the Android release key and store it as secrets | the plan § 2 | The owner confirms in the issue that the four `ANDROID_RELEASE_*` repository secrets exist and two offline backups are made, and `android/release-cert.sha256` with the certificate fingerprint is on `main` (and, if chosen, a tag ruleset for `android-v*` exists). | owner |  | owner |  |
| A2 | Release build: version from the tag and the release signing config | the plan § 3 | With a throwaway test keystore in the four environment variables, `./gradlew :app:assembleRelease -Pwatify.versionCode=10203 -Pwatify.versionName=1.2.3` gives an APK that `apksigner verify` accepts and whose badging shows `versionCode` 10203 and `versionName` 1.2.3; without the variables the build still succeeds unsigned and CI's `android` job is green. |  |  | claude-opus-5-5 · high |  |
| A3 | API: the latest Android release and its download | the plan § 5, § 6 | `uv run pytest` against SeaweedFS passes the cases of § 6 (200 with a `download_url` that returns the APK's bytes, 404 without a manifest, 503 for a broken one, 302 from `/app/android/apk`), `openapi.json` and both generated clients are regenerated, and `ci-gate` is green. |  |  | claude-opus-5-5 · high |  |
| A4 | Android release to R2 from a tag (new body of #48) | the plan § 4 | Pushing `android-v1.0.0` builds an APK signed with the release key, whose fingerprint matches `android/release-cert.sha256`, and puts it and `app/android/latest.json` in R2; a run that fails before the end changes nothing in R2. |  | A1 | claude-opus-5-5 · high |  |
| A5 | Web: the `/download` page, its footer link and the one-time Android redirect | the plan § 7 | In CI, the unit tests and the Playwright test of § 7 pass: an Android phone's agent on a deep link lands on `/download`, "Continue in the browser" opens the deep link and the next visit is not redirected; iPhone, desktop, an Android tablet and Googlebot's smartphone agent are never redirected; the page is in all five languages; the redirect is off unless `VITE_ANDROID_DOWNLOAD_REDIRECT` is set. |  |  | claude-sonnet-5-5 · high |  |
| A6 | Web: `assetlinks.json` with the release fingerprint | the plan § 7 | `web/public/.well-known/assetlinks.json` names `app.watify` with the fingerprint in `android/release-cert.sha256`, a check in CI fails when the two differ, and the deployed web serves the file as `application/json`. |  | A1 | claude-haiku-5-5 · medium |  |
| A7 | Android: update check, "Update available" and the version in Settings | the plan § 8 | Section V is in `docs/mobile/android-contract.md` on `main`, the tests of § 8 pass in CI's `android` job, and `android/scripts/check-literals.sh` passes with the new strings in all five languages. |  |  | claude-sonnet-5-5 · high |  |
| A8 | Docs and issues after D-096 | the plan § 9, § 10 | D-096 is `accepted` in the log and its ADR with the owner's answers, every file named in § 9 is updated, `sh ./verify` passes, and, with the owner's yes to each text, #39 is closed as not planned, #48 has A4's body, #53's Android line is changed and `docs/plan/issues.md` shows all three. |  |  | claude-sonnet-5-5 · medium |  |
| A9 | First release installed on the test phone | the plan § 11 | The owner reports in the issue that 1.0.0 installed from `/download` on the LG-M250 (with what Play Protect showed), that 1.0.1 was offered by "Update available" and installed over it with the session kept, and that the redirect is on in production while a desktop and an iPhone are not redirected. | owner | A1 | owner, with claude-sonnet-5-5 · medium for the tags and any copy change |  |

Every section of the plan has an issue: § 1 is scope (carried by every issue), § 2 A1, § 3 A2, § 4 A4, § 5 and § 6 A3, § 7 A5 and A6, § 8 A7, § 9 and § 10 A8, § 11 A9.

## Order

A1 can start at once. A2, A3 and A8's docs part can be built in parallel; A4 needs A2 and waits on A1; A5 and A7 need A3's generated clients; A6 waits on A1; A9 comes last and needs A4 to A7. #53 then points at A9 for its Android line (A8). #43's Maestro flows run before the first tag, as before every release.

If the owner picks (a) in § 5 (a public bucket), A3 is replaced by a setup step for the bucket (an owner step, `Waits on: owner`) and A5 and A7 read the manifest from it; the rest stays.

## Issue bodies

### A1. Owner: create the Android release key and store it as secrets

```
Source: docs/plan/next/android-website-distribution.md § 2
Done when: The owner confirms in the issue that the four ANDROID_RELEASE_* repository secrets exist and two offline backups are made, and android/release-cert.sha256 with the certificate fingerprint is on main (and, if chosen, a tag ruleset for android-v* exists).
Waits on: owner
Worker: owner

The key that signs the APK is the app's identity: losing it forces every user to uninstall to update.
- Create a PKCS12 keystore with keytool: one RSA 4096 key, alias watify-release, validity at least 30 years, one password.
- Make two offline backups (for example an encrypted USB stick and the password manager), the password kept apart from the file.
- Add repository secrets (names only here): ANDROID_RELEASE_KEYSTORE_BASE64, ANDROID_RELEASE_KEYSTORE_PASSWORD, ANDROID_RELEASE_KEY_ALIAS, ANDROID_RELEASE_KEY_PASSWORD.
- Commit the certificate's SHA-256 fingerprint (keytool -list -v) as one line to android/release-cert.sha256.
- If chosen in the plan: a repository ruleset that lets only admins create tags android-v*.
- Never paste the keystore, a password or base64 into an issue, a PR or a chat.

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
- If the owner said yes to the version header: X-Client-Version on every API request, as a rule in S.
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

- Before the tag: check the current state of Google's developer verification for apps installed outside Play (the plan, Risks) and say in the issue whether it affects the first users.
- Run the Maestro flows (#43), tag android-v1.0.0, install from /download on a fresh Chrome, compare SHA-256 and fingerprint, sign in, play a track.
- Tag android-v1.0.1, open 1.0.0, take the update.
- Set VITE_ANDROID_DOWNLOAD_REDIRECT for the production build; check desktop and iPhone agents.
- Put what Play Protect showed into the /download copy if it differs.

Decisions: D-096
```
