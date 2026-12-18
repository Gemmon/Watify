# Android app from the website instead of Google Play

- Source: the owner's direction of 2026-12-18 (this session), after #39 stalled on Play Console: the Android app is downloaded from Watify's website, not from Google Play. Scope set with the owner the same day: (1) the web detects an Android phone and shows a page with a choice, "Download the app" or "Continue in the browser", once; (2) the APK lives in R2, reached through the S3 API (D-006); (3) the app shows an "Update available" prompt, never a forced update; (4) Google Play is dropped for now and can come back with its own decision. The release APK is 6.6 MB unsigned (`:app:assembleRelease`, R8 on, no native libraries, measured 2026-12-18), so size sets no limit.
- Done when: pushing a tag `android-v<X.Y.Z>` builds an APK signed with Watify's own key, puts it and its version manifest in R2, and nothing else; an Android phone that opens the web for the first time lands on `/download`, which offers that version with its size, SHA-256 and the signing certificate's fingerprint, and "Continue in the browser" opens the page that was asked for and is remembered; iPhone, desktop and crawlers are never sent there; an installed app that is older than the manifest says "Update available" at start and opens the download; the docs and decisions below say so, and D-096 is accepted.
- Worker: per issue, see [the split](../android-website-distribution-split.md): claude-opus-5-5 · high for signing, the release workflow and the API endpoint; claude-sonnet-5-5 for the web page, the app prompt and the docs; the owner for the key.
- Depends on: `main` at 97b7b54 or newer. #43 (Maestro) stays the check before a release, as it was for Play.
- Decision: D-096, [proposed](../../adr/0096-android-distribution-from-the-website.md). It supersedes the distribution part of D-025 and the Android line of D-027 (§ 9).

Every point the owner still has to decide is marked **Open for the owner:** with a recommendation. The list is repeated at the end.

## 1. Scope: what changes and what stays

What changes:

- Distribution: an APK from Watify's own R2 storage, offered on the web's `/download` page, instead of an AAB on Play's internal testing track.
- Signing: Watify's own release key, kept by the owner (§ 2), instead of Play App Signing with an upload key.
- Updates: the app checks the latest version itself (§ 8), because nothing updates a sideloaded app.

What stays:

- The UGC rules of D-029 (terms before posting, report, block, a staffed moderation queue, account deletion in the app and on the web). They were written for the stores, but they are Watify's own rules now and apply to every client regardless (NFR-047 stays).
- D-094: moderator tools stay on the web.
- D-005: Essentia and the Discogs-EffNet weights run only in the backend worker; the Android app holds none of them (no reference in `android/`, checked 2026-12-18). The APK is the same non-commercial client whether it comes from Play or from the website, so nothing changes for licensing. Opening the download to people outside the team is still the beta launch in #53, which is still blocked by the licensing review #29.
- No iOS app (D-004). iPhone users keep using the web.
- `minSdk 26`. The target SDK keeps following the newest stable Android release at release time: Play no longer asks for it, but Play Protect and newer Android versions warn about or refuse apps that target old SDKs.

## 2. The release signing key (owner)

Without Play App Signing, the key that signs the APK is the app's identity. Android installs an update only when it is signed with the same key. **Losing the key means every user has to uninstall the app (and lose its local data: queue, offline uploads, settings) to install the next version. A leaked key lets anyone publish an "update".**

Steps, done by the owner on their own machine, never by an agent:

1. Create a PKCS12 keystore with one RSA 4096 key, validity at least 30 years, with `keytool -genkeypair` (JDK). Alias `watify-release`. Store and key use the same password (PKCS12 does not keep two).
2. Back it up offline before anything else: two copies (for example an encrypted USB stick and the owner's password manager as an attachment), with the password stored separately from the file. Write in the owner's own notes where the copies are; the repo never says where.
3. Store it as repository secrets (names only here, never values):
   - `ANDROID_RELEASE_KEYSTORE_BASE64`: the keystore file, base64.
   - `ANDROID_RELEASE_KEYSTORE_PASSWORD`
   - `ANDROID_RELEASE_KEY_ALIAS`
   - `ANDROID_RELEASE_KEY_PASSWORD` (the same value as the store password with PKCS12; kept as its own secret so a JKS keystore also works).
   The four `ANDROID_UPLOAD_*` names planned in #39 and `PLAY_SERVICE_ACCOUNT_JSON` are not created.
4. Print the certificate's SHA-256 fingerprint (`keytool -list -v`, or `apksigner verify --print-certs` on a signed APK) and commit it to `android/release-cert.sha256` (one line, uppercase hex with colons). A fingerprint is public by design: it is what users compare with.

The fingerprint is then published in three places: on `/download` (§ 7), in the version manifest (§ 5), and in `web/public/.well-known/assetlinks.json` (§ 7), which today does not exist, so the `autoVerify` app link for shared playlists (D-087) cannot verify on any device.

If Play comes back later, Play App Signing can take an existing key ("use my own key", exported with Google's PEPK tool). Keeping this key then keeps the update path for everyone who installed from the website.

**Open for the owner:** who else holds a copy of the key. Recommendation: the owner only, plus the two offline backups; the CI secret is the only working copy outside them.

**Open for the owner:** a tag ruleset so that only the owner (and admins) can create `android-v*` tags, since a tag is what publishes. Recommendation: yes, a repository ruleset on tags `android-v*`, restricted to admins. It is a settings change only the owner can make.

## 3. Version numbers and the release build in Gradle

- `versionName` is the tag without its prefix: `android-v1.2.3` gives `1.2.3`. Only `X.Y.Z` with numbers is accepted.
- `versionCode` is computed from it: `X * 10000 + Y * 100 + Z` (so `Y` and `Z` stay below 100). It rises with every release and is the same on every rebuild of the same tag, which a run number is not (the run number was #48's plan).
- `android/app/build.gradle.kts` reads both from Gradle properties `watify.versionCode` and `watify.versionName`, with today's `1` and `"1.0"` as the local defaults (a local build is older than any release, so a developer's phone shows the prompt, which is what testing it needs).
- A `release` signing config reads the keystore path and the three passwords from environment variables (`ANDROID_RELEASE_KEYSTORE_FILE`, `ANDROID_RELEASE_KEYSTORE_PASSWORD`, `ANDROID_RELEASE_KEY_ALIAS`, `ANDROID_RELEASE_KEY_PASSWORD`). When they are missing the release build stays unsigned, as now, so CI's pull-request job and local builds need no key. The workflow refuses to publish an unsigned APK (§ 4).
- APK signature schemes v2 and v3 (AGP's defaults with `minSdk 26`); v1 is not needed.
- No product flavours: `bundleProdRelease` in the old release flow never existed. The task is `:app:assembleRelease`, and the API URL stays the release build type's `watify.apiUrl.release`.

## 4. The release workflow

A new workflow `.github/workflows/android-release.yml`, on `push` of tags `android-v*` only (and no `workflow_dispatch`: a release is always a tag). It replaces the Play upload of #48 and of D-027's Android line.

1. **Gate.** The tag matches `android-v<X>.<Y>.<Z>`; the tagged commit is on `main` (`git merge-base --is-ancestor`); `ci-gate` passed for that commit (read with `gh api` from the check runs; no tests are run again, to save Actions minutes, D-057, D-079). Any of the four `ANDROID_RELEASE_*` secrets or the three `R2_*` secrets missing fails the run with a clear error: unlike deploy's skip-with-notice, a pushed tag is an explicit wish to publish.
2. **Build.** JDK and Gradle as in `ci.yml`'s `android` job; decode the keystore to `$RUNNER_TEMP`; `./gradlew :app:assembleRelease -Pwatify.versionCode=… -Pwatify.versionName=…`.
3. **Check.** `apksigner verify --print-certs` passes and the certificate's SHA-256 equals `android/release-cert.sha256`; `aapt2 dump badging` shows the expected `versionCode`, `versionName` and `minSdkVersion`.
4. **Refuse a step back.** Read the current `app/android/latest.json` from R2; if it exists and its `version_code` is not lower than the new one, stop.
5. **Upload, manifest last.** With the AWS CLI on the runner (S3 API only, D-006; endpoint `R2_ENDPOINT`, keys `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY`, the existing repository secrets the deploy uses, bucket `watify-media`):
   - `app/android/<versionCode>/watify-<versionName>.apk`, with `Content-Type: application/vnd.android.package-archive` and `Content-Disposition: attachment; filename="watify-<versionName>.apk"` set on the object, so every download gets the right name and type without per-request overrides;
   - `app/android/<versionCode>/mapping.txt`, R8's map for reading crash stacks (private, never linked);
   - then `app/android/latest.json` (the manifest below) with `Cache-Control: no-cache`.
   Because the manifest is written last, a run that fails at any earlier step changes nothing that users see.
6. **Summary.** The job summary shows the version, size, SHA-256 and fingerprint. No GitHub Release is created (the repository may be private).

The version manifest, `app/android/latest.json`:

| Field | Meaning |
|---|---|
| `version_code`, `version_name` | From the tag (§ 3) |
| `min_sdk` | From the APK's badging (26 today) |
| `size_bytes`, `sha256` | Of the APK |
| `signing_cert_sha256` | The certificate fingerprint, checked against the committed file |
| `apk_key` | The object key of the APK |
| `released_at` | UTC time of the upload |
| `commit` | The tagged commit |
| `notes` | Release notes in English: the annotated tag's message, at most 500 characters |

Older APKs stay under their `app/android/<versionCode>/` prefix (6.6 MB each; R2's free 10 GB fits over a thousand), so a bad release is rolled back by pushing a new tag from the older code, never by moving the manifest back to an older `version_code` (installed apps would not take it, and step 4 refuses it). No lifecycle rule touches `app/` (`infra/r2-lifecycle.json` expires only `backups/`), and no account or track deletion touches it (they delete `tracks/` and `avatars/` prefixes only).

Sentry: D-028 plans Sentry in the Android app, but the app has no Sentry SDK today (no reference in `android/`, checked 2026-12-18), so there is nothing to send a mapping file to. The mapping goes to R2 as above; when the Android SDK lands, its issue adds `sentry-cli` upload to this workflow.

**Open for the owner:** release notes in English only, or in all five languages (D-091). Recommendation: English only, from the tag message, like the legal texts. Five translations per release would make every release wait on translations, and the notes are a few lines.

**Open for the owner:** reuse the existing R2 keys in the release workflow, or create a second R2 API token for it. Recommendation: reuse them. R2 tokens are scoped to buckets, not to prefixes, so a second token for `watify-media` would have the same reach and add one more secret to rotate.

## 5. How the web and the app learn the latest version

Two ways were weighed.

**(a) A public object.** Make `app/android/` readable without a signature: a second, public R2 bucket (for example `watify-public` with an `r2.dev` URL or a custom domain), the release workflow writing there, and the web and the app reading `latest.json` and the APK straight from it.

- For: works while the API is down; a plain, permanent download URL; no backend change.
- Against: a new public surface and a second bucket to set up, with its own CORS and access rules; "public bucket" or a custom domain is a Cloudflare dashboard feature, not the S3 API, so the VPS move (D-006) needs a new answer (a web server in front of SeaweedFS); the web build has to know a second origin.

**(b) An API endpoint** that reads the manifest from the existing private bucket and returns it with a presigned download URL.

- For: no new bucket, no public object, nothing outside the S3 API, the same adapter (`watify/storage.py`) and the same SeaweedFS in local runs and CI; one place that decides what "latest" is, where a minimum supported version can be added later; the web and the app already have generated clients for the API.
- Against: needs the API up (an app that cannot reach the API cannot play anything either); one more public endpoint to rate-limit; an API change, so `openapi.json` and both clients are regenerated (AGENTS.md).

**Recommendation: (b).** It keeps every rule of D-006 and D-016 as they are (one private bucket, every read presigned), and the one cost, needing the API, does not matter for an app that needs the API for everything else. **Open for the owner:** (a) or (b).

## 6. The API endpoint (if (b))

- `GET /app/android` (no account needed): reads `app/android/latest.json` through `Storage`, keeps it in memory for 60 s, and answers `AndroidRelease`: every manifest field except `apk_key` and `commit`, plus `download_url` (a presigned GET of the APK, 1 hour, like stream URLs, D-018) and `download_expires_at`. No manifest: 404 problem `no-android-release`. A manifest that does not parse: 503 problem, logged, never a 500 with the content.
- `GET /app/android/apk`: a 302 to a fresh presigned URL of the current APK. It is the stable link that `/download` and the app open, and that can be shared; the Pages proxy passes redirects back without following them (`web/functions/api/[[path]].ts`), so the browser downloads from R2 directly and no APK bytes pass through the proxy (D-023).
- Both are rate-limited per client IP with the existing `RateLimiter` (a generous limit, for example 60 per IP per hour), and `Cache-Control: no-store` (the URLs are credentials, `storage.py`).
- Regenerate `backend/openapi.json` (`uv run python -m watify.export_openapi`), the web client and the Android client (`./gradlew :api:generateApiClient`) in the same pull request. The change only adds paths, so CI's oasdiff check passes.
- Tests against SeaweedFS: with a manifest and an APK object, 200 with every field and a `download_url` that downloads the object's bytes with the stored `Content-Type` and `Content-Disposition`; without a manifest, 404; a broken manifest, 503; `/apk` answers 302 to a URL that downloads the APK.
- A small command for local runs and the web's browser tests, `uv run python -m watify.app_release seed <apk>`, writes a manifest and a fake APK to the local bucket, so `/download` can be shown without a real release.

## 7. Web: detection, `/download` and the remembered choice

**Who is sent to `/download`.** An Android phone: `navigator.userAgentData.mobile` with platform `Android` where the browser offers User-Agent Client Hints, otherwise a user agent with both `Android` and `Mobile` (Android tablets' Chrome leaves out `Mobile`). The check runs in the browser only; the static Pages build has no server that could read the `Sec-CH-UA-Platform` header (and Chrome sends that one only on request).

**Open for the owner:** tablets. Recommendation: phones only. The owner asked about phones; the app's layouts are made and tested for phones (the LG-M250); the web works well on a large screen. A tablet user still finds the app through the footer link.

**Who is never sent there:**

- iPhone, iPad and desktop: no Android in the user agent.
- Crawlers and link previews: a user agent matching a bot list (`bot`, `crawler`, `spider`, `Googlebot`, `bingbot`, `facebookexternalhit`, `Slackbot`, `Discordbot`, `TelegramBot`, `WhatsApp`, `Twitterbot`, `LinkedInBot` and the like); Googlebot's smartphone agent contains `Android` and `Mobile`, so this check comes first. Most preview fetchers run no JavaScript, so they never reach the check anyway. Also `navigator.webdriver` (browser tests and automation).
- Pages that must open as they are: `/download` itself, `/verify-email`, `/reset-password`, `/confirm-email-change`, `/check-email` (links from emails), `/legal/*` and `/account-deletion` (public pages the policies require, D-029).
- Anyone who has already chosen.

**The redirect.** In the root route's `beforeLoad` (`web/src/routes/__root.tsx`), before anything renders: `redirect` to `/download?next=<the path and query asked for>`. `next` is accepted only as a path on the same origin (starts with `/`, not `//`, no scheme), so the page cannot become an open redirect. Only on the first page load, never on navigation inside the app.

**The choice is remembered** in `localStorage` under `watify.android-download` (`browser` or `app`), on the device, without an account, like the theme and the playback speed. "Continue in the browser" stores `browser` and goes to `next` (or `/`). "Download the app" stores `app` and starts the download; the page stays, with the install steps. Either choice ends the redirect for good on that browser. Clearing site data brings the page back once, which is acceptable.

**Open for the owner:** ask again after some time (for example after 90 days, or when a new major version comes out) or never. Recommendation: never; the footer link is always there, and a page that comes back feels like an advert.

**The `/download` page** (a route `web/src/routes/download.tsx`, every text in the five locale files, D-091):

- Title "Watify for Android", the version, the release date and the size in MB, "Android 8.0 or newer" (from `min_sdk`), and the release notes (English, § 4).
- "Download the app" (a link to `/api/app/android/apk`) and "Continue in the browser".
- How to install, in three short steps: open the downloaded file; when Android asks, allow your browser to "Install unknown apps" (Settings, Apps, the browser, Install unknown apps), once; tap Install.
- Play Protect: it may say the app is from an unknown developer or was not scanned before; "Install anyway" (or "More details", then "Install anyway") goes on. Say plainly why: the app is not in Google Play.
- For anyone who wants to check: the APK's SHA-256 and the signing certificate's fingerprint, both from the API, in a monospace block with a copy button, and one line on how to compare them (`apksigner verify --print-certs`).
- Updates: "The app tells you when a new version is out."
- On an iPhone or a desktop the page still opens (from the footer) and says the app is for Android phones, without hiding the download (a desktop user may want to send it to a phone).
- With no release yet (404), the page says the app is not available yet and offers only "Continue in the browser".

**Reaching it later:** a link "Android app" in the footer, next to the legal links, on every device and for guests too.

**Turning the redirect on.** The redirect would send phones to an empty page until the first release exists. It is switched by a build variable `VITE_ANDROID_DOWNLOAD_REDIRECT` (a repository variable passed to the Pages build), off by default; the page and the footer link exist either way. It goes on after § 11.

**App links.** `web/public/.well-known/assetlinks.json` names package `app.watify` with the release certificate's fingerprint (§ 2), so Android verifies the `autoVerify` intent filter for `/playlists/` (D-087) and shared playlist links open the installed app without asking. Cloudflare Pages serves it as `application/json` from the root of the site.

Tests: unit tests for the decision (each user agent above, each excluded path, `next` validation, the stored choice); a Playwright test with an Android phone's user agent (with `navigator.webdriver` hidden for that test only, or the check given a test hook) that lands on a deep link, gets `/download`, picks "Continue in the browser" and is on the deep link, and is not redirected on the next visit; an iPhone and a desktop agent are never redirected.

## 8. App: the update check and the prompt

Rules for [the contract](../../mobile/android-contract.md), as a new section **V. Version and updates** after M (the last section today), written there before the code (the contract's own rule):

- V1. At start and when the app comes to the foreground, if the last check was more than 24 hours ago, the app reads `GET /app/android`. A debug build never checks.
- V2. The check is silent: no network, a 404, a 429 or any other failure shows nothing and is tried again at the next start after 24 hours, never in a loop. The time of the last successful check is stored in DataStore.
- V3. When `version_code` is greater than the app's own `BuildConfig.VERSION_CODE` and the phone's SDK is at least `min_sdk`, the app shows a dialog "Update available", with the version name, the notes and two buttons, "Download" and "Later". It never blocks the app: back and "Later" close it.
- V4. "Download" opens `/api/app/android/apk` on the web's address (`BuildConfig.WEB_BASE_URL`) in the phone's browser, which downloads and installs it as the first time. The app asks for no install permission of its own.
- V5. "Later" stores that version code; the dialog does not come back for that version for 7 days, and comes back at once for a newer one.
- V6. Settings shows the app's version and "Check for updates", which checks at once regardless of V1's 24 hours and says "Watify is up to date" when it is.

Opening the browser (V4) instead of downloading inside the app keeps the app free of `REQUEST_INSTALL_PACKAGES`, a permission Google Play restricts and would question if Play comes back, and the user already allowed their browser to install apps for the first install.

Strings in English, Polish, French, German and Spanish (M3, S15); `check-literals.sh` passes. Tests with MockWebServer and the fake stores: newer version shows the dialog, same or older does not, a too-high `min_sdk` does not, a failure shows nothing and does not retry before 24 hours, "Later" hides that version for 7 days and not a newer one.

**Open for the owner:** send the app's version with every API request (`X-Client-Version: <versionCode>` next to S1's `X-Client: android`), so the API logs show which versions are still in use before a field is removed. Recommendation: yes. Sideloaded apps update only when their users tap "Download", so old versions will stay in use longer than on Play, and android.md's open question ("how long the API keeps fields that old app versions still read") then has an answer from data. It is one interceptor and one more rule in S.

## 9. Docs and decisions to change

When D-096 is accepted:

- D-025 ([ADR 0025](../../adr/0025-android-stack-details.md) and its log row): the clause "distribution through Google Play internal testing" is superseded by D-096, and "the target SDK Google Play requires at release time" reads "the newest stable target SDK at release time". Its alternative "Firebase App Distribution instead of Play internal testing" and its consequence "Play Console needs the foreground-service declaration, Data safety form, UGC declaration and an account-deletion URL (owner task)" get a note: no longer applies while Play is dropped. D-025 stays `accepted` with an "Amended" line naming D-096, like D-068 amended it.
- D-027 ([ADR 0027](../../adr/0027-ci-cd-github-actions.md)): "signed AAB to Play internal testing on version tags" reads "signed APK and version manifest to R2 on version tags (D-096)".
- D-096 itself: status `accepted`, with the owner's answers to the open points.
- [android.md](../../mobile/android.md): the Stack row "Distribution" (APK from the website, D-096) and "SDK levels"; the "Google Play requirements checklist" becomes "Store and safety checklist": the UGC rows (report, block, terms, filter, contact, account deletion in the app and on the web, takedown) stay as Watify's own rules; the Play Console rows (Data safety form, foreground-service declarations in Play Console) are marked not applicable while Play is dropped; the manifest rows (`mediaPlayback`, `dataSync`, `POST_NOTIFICATIONS`) stay, since Android enforces them on every install; the paragraph "Owner steps in Play Console (#39)" goes. "Release flow" is rewritten from § 4 (diagram, trigger, secret names, the key and its backup, the Maestro run before a release). The open question about old app versions points at § 8's version header if accepted.
- [android-contract.md](../../mobile/android-contract.md): section V (§ 8), written by the app issue.
- [architecture/overview.md](../../architecture/overview.md): the "Google Play internal testing" node and the "Google Play Console" row become "APK in R2, offered on `/download`".
- [plan.md](../../../plan.md): the Android row of "Architecture at a glance", the store-tasks line of § 12, the Android release line of § 14, the beta checklist line of § 15, the M3 milestone and the risk about new Play accounts, each with "(replaced by D-096)" rather than rewritten, since plan.md is the MVP plan of record.
- [non-functional.md](../../requirements/non-functional.md): NFR-034's acceptance ("accepted by the Play internal testing track") becomes "installs from `/download` on a phone with Android 8.0"; NFR-048's ("set in Play Console") becomes "linked from the app and the web"; NFR-049's Play Console part goes, its manifest part stays.
- [docs/operations/](../../operations/ci-cd.md): a runbook `android-release.md` (how to release, what to do when a run fails, how to roll forward, what to do if the key is lost or leaked), linked from `ci-cd.md` and from [docs/README.md](../../README.md).
- [docs/README.md](../../README.md): the Android app line ("Play checklist") and the decision index.
- [docs/plan/issues.md](../issues.md): the rows of #39, #48 and #53 as § 10 says.

## 10. What happens to #39, #48, #53 and #43

- **#39 (Google Play Console app and internal testing track): close as not planned**, with a comment that D-096 drops Play for now and a later decision can reopen it. Its non-Play parts already live elsewhere: the public account-deletion and legal pages (#34, #28), the foreground-service manifest entries (#36, #37). Its key step moves to the owner's key issue (§ 2).
- **#48 (Android release pipeline): rewrite in place**, not a new issue: the number is cited by #53, `docs/mobile/android.md`, `docs/plan/issues.md` and NFR-034. New title "Android release to R2 from a tag", new body from § 3 and § 4, `Blocked by` the owner's key issue instead of #39, new Done when: "Pushing `android-v1.0.0` builds an APK signed with the release key, whose fingerprint matches `android/release-cert.sha256`, and puts it and `app/android/latest.json` in R2; a run that fails before the end changes nothing in R2."
- **#53 (Closed beta launch decision): keep.** It is about opening Watify to its first users, which still needs the legal texts, the licensing review, backups, a deploy that works and a staffed moderation queue, Play or no Play. One checklist line changes: "Android internal testing build installable (#48)" becomes "Android app installs from `/download` on a phone and the update prompt works (§ 11 of this plan)". Its `Depends on` keeps #48.
- **#43 (Maestro): unchanged.** The flows run before every release tag, as before; the runbook says so.

These edits are public comments and body changes on GitHub: the issue that makes them shows the owner each text first (split-plan).

## 11. The first release, on a real phone

The team's part ends with a release that a person installs:

1. Tag `android-v1.0.0` on `main`; the workflow publishes it.
2. On the test phone (LG-M250, Android 8.1) with a fresh Chrome: open the web, land on `/download`, download, allow Chrome to install unknown apps, note what Play Protect shows, install, sign in, play a track. Compare the downloaded file's SHA-256 and `apksigner verify --print-certs` with what the page shows.
3. Tag `android-v1.0.1`; open the installed 1.0.0: "Update available" shows, "Download" installs 1.0.1 over it, and the user is still signed in with the queue kept.
4. Turn on `VITE_ANDROID_DOWNLOAD_REDIRECT`, and check that a desktop and an iPhone (or their agents in the browser's device mode) are not redirected.

What Play Protect showed goes into the `/download` copy if it differs from § 7.

## Order

§ 2 (owner) can start at once and blocks only what must run with the real key. § 3 and § 6 can be built in parallel; § 4 needs § 3; § 7 and § 8 need § 6's generated clients; § 9 comes once D-096 is accepted, and the GitHub edits of § 10 with it; § 11 is last.

## Checks

```
cd backend && uv run ruff check . && uv run ruff format --check . && uv run pyright && uv run pytest && uv run python -m watify.export_openapi --check
cd web && corepack pnpm lint && corepack pnpm typecheck && corepack pnpm test && corepack pnpm build
cd android && ./gradlew :api:generateApiClient :app:lintDebug :app:testDebugUnitTest :app:assembleRelease
sh ./verify
```

On this Windows machine `npx -y pnpm@12.26.0` stands in for `corepack pnpm`, and the web tests run under Node 22.22 (KEEP.md).

## Risks

- **Sideloading friction.** Each user allows their browser to install unknown apps once, and Play Protect may warn. Some people stop there. The page explains both in plain words, and the web keeps working for anyone who stops.
- **Play Protect.** It can flag an unknown app more strongly, or in rare cases block it, especially a new key with few installs. If it blocks installs, the options are registering the app with Google's developer verification for sideloaded apps, or bringing Play back; both are a new decision. Google has announced developer verification for apps installed outside Play on certified Android devices, starting in some countries in 2026; whether and when it applies to Watify's users was not researched and is **unconfirmed**. It is the largest open risk of this plan; the issue for § 11 checks the current state before the first release.
- **Old versions.** Nobody is forced to update, so old apps stay in use. The API's expand-then-contract rule (AGENTS.md) now has to hold across app versions for longer; the version header (§ 8, open) shows how long.
- **Key loss or leak.** Loss forces every user to uninstall; a leak lets someone sign a fake update (it still has to reach the user, through our download or a lookalike site). Two offline backups, the secret only in CI, the fingerprint on the page and checked in the workflow.
- **The API decides what users download** (with (b)). A wrong manifest in R2 would offer a wrong file; only the workflow writes `app/android/`, and the app's update still needs the same signing key, so Android refuses a foreign APK as an update.
- **One APK for every phone.** 6.6 MB with all densities and languages, against Play's split APKs; it does not matter at this size.
- **Licensing (D-005):** unchanged, see § 1. Bundled fonts are OFL (`android/licenses/`), which allows redistribution with the licence text.

## Out of scope

Google Play in any form; an iOS app; F-Droid or other stores; installing updates inside the app (`REQUEST_INSTALL_PACKAGES`); forced or minimum-version updates; QR codes on the desktop page; delta updates; signing with more than one key (key rotation with APK signature scheme v3 lineage, if the key ever has to change on purpose, is its own decision).

## Open for the owner

1. (§ 5) Where the clients learn the latest version: **(b) an API endpoint over the private bucket**, recommended, or (a) a public bucket.
2. (§ 7) Tablets: **phones only**, recommended.
3. (§ 7) Ask again after a while: **never**, recommended; the footer link stays.
4. (§ 4) Release notes: **English only**, from the tag message, recommended.
5. (§ 4) R2 keys for the release workflow: **reuse the existing ones**, recommended.
6. (§ 2) Who holds the key: **the owner only**, plus two offline backups, recommended.
7. (§ 2) A tag ruleset for `android-v*`: **yes, admins only**, recommended.
8. (§ 8) The app sends its version with every request: **yes**, recommended.
9. (§ 10) #39 closed as not planned, #48 rewritten in place, #53 kept with one line changed: **as described**, recommended.
