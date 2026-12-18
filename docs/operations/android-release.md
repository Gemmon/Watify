# Android release

The Android app is downloaded from Watify's website, not from Google Play (D-096). A tag `android-vX.Y.Z` on a commit of `main` runs [android-release.yml](../../.github/workflows/android-release.yml). The workflow builds the APK signed with Watify's release key and puts it in the R2 bucket `watify-media` through the S3 API. Then it writes the version manifest `app/android/latest.json`. The API reads that manifest (`GET /app/android`, [app_release.py](../../backend/src/watify/app_release.py)), the web's `/download` page offers the release, and the installed app says "Update available". The plan behind it: [android-website-distribution.md](../plan/next/android-website-distribution.md) § 2 to § 4.

## What the workflow needs

| What | Where | Set by |
|---|---|---|
| `ANDROID_RELEASE_KEYSTORE_BASE64`, `ANDROID_RELEASE_KEYSTORE_PASSWORD`, `ANDROID_RELEASE_KEY_ALIAS`, `ANDROID_RELEASE_KEY_PASSWORD` | Repository secrets | The owner (A1): the keystore file in base64 on one line, its password, the alias `watify-release`, the key password (the same as the store's with PKCS12) |
| `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` | Repository secrets, the same ones the deploy stages on Fly ([ci-cd.md](ci-cd.md) § 3b and § 4) | The owner; no second R2 token (the owner, 2026-12-18) |
| `android/release-cert.sha256` | The repository, one line | The owner (A1): the certificate's SHA-256 fingerprint; the workflow refuses an APK signed by any other key |
| A tag ruleset on `android-v*` | Settings → Rules → Rulesets | The owner: only admins create these tags, because a tag publishes |

A missing secret fails the run and names it. Nothing is built or uploaded then. The deploy skips with a notice instead, but a pushed tag means "publish", so this workflow fails.

## Release

1. **Run the Maestro flows first** (#43): login, playback, discovery, upload and safety, as in [android/README.md](../../android/README.md#maestro-flows), on the commit you are about to tag. A release is never tagged without them.
2. Make sure the commit is on `main` and its `ci-gate` is green (Actions → CI). The workflow checks both and runs no tests of its own (D-057, D-079).
3. Pick the version. `X.Y.Z` with `Y` and `Z` below 100 gives `versionCode` `X*10000 + Y*100 + Z` (`android/scripts/version-from-tag.sh`). It must be above the published version, because a release only moves forward.
4. Tag with an **annotated** tag. Its message becomes the release notes, in English and at most 500 characters. The app's update dialog and `/download` show them. A lightweight tag publishes with no notes and a warning.

   ```sh
   git switch main && git pull
   git tag -a android-v1.0.0 -m "First release from the website."
   git push origin android-v1.0.0
   ```

5. Watch Actions → Android release. The job summary shows the version, size, SHA-256 and signing certificate fingerprint. `GET https://watify.pages.dev/api/app/android` shows the new version within about a minute (the API caches the manifest for 60 s).

Tags start one release at a time (`concurrency: android-release`): a second tag waits for the first run. GitHub keeps only one waiting run per group, so a third tag pushed meanwhile cancels the waiting second one. Re-run the cancelled one afterwards. Its version must still be above the published one, so push tags in order.

## What the run does, in order

| Step | What it guards |
|---|---|
| Gate: the tag is `android-vX.Y.Z` | Only a well-formed version; gives `version_code` and `version_name` |
| Gate: every release secret is set | The seven secrets above are not empty; the error names the missing ones |
| Gate: the tagged commit is on `main` | `git merge-base --is-ancestor` with `origin/main` |
| Gate: `ci-gate` passed for the commit | The newest `ci-gate` check run of that commit (GitHub API) is `success`; still running means "re-run when green" |
| Gate: the release notes | The annotated tag points at this commit; its message, without a signature, is at most 500 characters |
| Gate: the version is above the published one | Reads `app/android/latest.json` from R2; absent is the first release; equal or lower stops; an unreadable manifest stops |
| Build the signed release APK | The keystore is decoded to the runner's temp folder; the four `ANDROID_RELEASE_*` variables exist for this step only; no Gradle daemon or configuration cache keeps them; the Gradle cache is read, never written |
| Delete the keystore | Always runs |
| Check: signed by the release key, version and minSdk | No `app-release-unsigned.apk`; `apksigner verify --print-certs`: one signer, v2 or v3, fingerprint equal to `android/release-cert.sha256` (case and colons ignored); `aapt2 dump badging`: package `app.watify`, the tag's `versionCode` and `versionName`, the `minSdk` of `app/build.gradle.kts`; the R8 mapping exists |
| Write the manifest and read it with the API's own model | `android/scripts/release.py manifest`, then `watify.app_release.parse_manifest` from the backend at the same commit, so the API can never answer 503 for it |
| Upload the APK and the mapping | `app/android/<versionCode>/watify-<versionName>.apk` with `Content-Type: application/vnd.android.package-archive` and `Content-Disposition: attachment; filename="watify-<versionName>.apk"`; `app/android/<versionCode>/mapping.txt`; the stored size is checked |
| Publish the manifest (last) | `app/android/latest.json` with `Cache-Control: no-cache`, read back and compared |
| Delete the uploads of a release that was not published | Runs only after a failure or cancel between the upload and the manifest. It deletes this version's APK and mapping, unless the published manifest points at this version or cannot be read |
| Summary | Version, size, SHA-256, fingerprint, commit, object key, notes |

The checks live in [android/scripts/release.py](../../android/scripts/release.py), tested by `android/scripts/test_release.py` in CI's `android` job.

The manifest, as the API reads it:

| Field | Source |
|---|---|
| `version_code`, `version_name` | The tag, through `version-from-tag.sh` |
| `min_sdk` | The APK's badging, checked against `app/build.gradle.kts` |
| `size_bytes`, `sha256` | The APK file (lowercase hex) |
| `signing_cert_sha256` | `apksigner`, equal to `android/release-cert.sha256` (uppercase, with colons) |
| `apk_key` | `app/android/<versionCode>/watify-<versionName>.apk`, the backend's `apk_key()` |
| `released_at` | The UTC time the manifest is written, ISO-8601 (`2026-12-18T10:00:00Z`) |
| `commit` | The tagged commit |
| `notes` | The annotated tag's message |

## When a run fails

Everything before "Upload the APK and the mapping" runs before anything is written, so a failure there leaves R2 as it was. A failure or cancel after the upload but before the manifest deletes that version's files again ("Delete the uploads ..."). The published manifest still names the previous release, and no user sees anything. Read the red step's `::error` line: each one names what is wrong.

| Failed at | What to do |
|---|---|
| The tag, the notes, the commit not on `main` | Nothing was published. Delete the tag (`git push origin :refs/tags/android-vX.Y.Z`, then `git tag -d android-vX.Y.Z`), fix it, push the tag again |
| A missing secret | Set it (names only, [ci-cd.md](ci-cd.md) § 4 and A1), then Actions → the run → Re-run all jobs |
| `ci-gate` still running or red | Wait for a green `ci-gate` on that commit, then Re-run all jobs. A red one needs a fix on `main` and a new tag |
| Not above the published version | Tag a higher version. Moving the manifest back is never the answer |
| Wrong signing key | `ANDROID_RELEASE_KEYSTORE_BASE64` is not the release keystore, or `android/release-cert.sha256` is wrong. Compare with an offline copy (`keytool -list -v`), never by pasting the key anywhere |
| Build, badging, R2 errors | Fix and re-run. A re-run of the same tag overwrites its own unpublished files |
| "Uploads kept" warning | The cleanup could not read the manifest, so it left `app/android/<versionCode>/` alone. Nothing links to it unless the manifest names it. Re-run, or delete the two objects by hand with the AWS CLI |

A re-run of a release that did publish stops at "the version is above the published one". That is how it should be.

If `app/android/latest.json` is ever broken (only the workflow writes it, so it should not be), the API answers 503 and the workflow refuses to run. Write the last good manifest back from that release's log (step "Write the manifest ...") with `aws s3api put-object --bucket watify-media --key app/android/latest.json --body latest.json --content-type application/json --cache-control no-cache`, run with the `R2_*` values as `AWS_*` variables in your shell, never on the command line.

## Rolling forward

There is no rollback to an older `version_code`: Android does not install a lower version over a higher one, and the workflow refuses it. To undo a bad release, tag the next patch version on the last good commit of `main` (it is on `main` and its `ci-gate` passed, so the gates accept it), or revert or fix the change on `main`, wait for a green `ci-gate` and tag that. Installed apps then show "Update available". Older APKs stay under their own `app/android/<versionCode>/` prefix (no lifecycle rule touches `app/`), so the files of every release are kept.

## The signing key

The key is the app's identity. Android installs an update only when it is signed with the same key. The owner and JJaneq each hold an offline copy, and the CI secret is the only working copy (§ 2 of the plan). Never paste the keystore, its base64 or a password into an issue, a pull request, a chat or a log.

**Lost key** (the CI secret is gone and both offline copies are lost): no update can reach installed apps. Every user has to uninstall and install a new app signed with a new key, and loses the app's local data (queue, offline uploads, settings). Google's developer verification also cannot register the package then (the plan, Risks). A new key is a new decision (ADR and decisions log). It needs a new `android/release-cert.sha256`, new `assetlinks.json`, new Android OAuth client in Google Cloud and new secrets, and a release note on `/download`. Before that, check the second offline copy.

**Leaked key** (the keystore and its password may be known outside the owner and JJaneq): anyone holding it can sign an APK that Android accepts as an update. It still has to reach a user, through our download or a lookalike site.

1. Stop releases: delete the four `ANDROID_RELEASE_*` secrets. A pushed tag then fails at the secrets gate.
2. If the R2 keys may have leaked too, rotate them (Cloudflare → R2 → API tokens), update the three `R2_*` secrets and run Actions → Deploy → Run workflow on `main`, which stages them on Fly. Then check that `app/android/latest.json` names a release this workflow made (its `commit` and `sha256` match a run summary).
3. Tell the team and the users who installed the app: install only from Watify's own `/download`, and compare the fingerprint shown there.
4. Replacing the key is a decision of its own: either a new key with a reinstall for everyone, as above, or key rotation with APK Signature Scheme v3 lineage (out of scope in D-096). Either one ends with new secrets, a new `android/release-cert.sha256` and a new release.

Either holder may rotate the CI secrets or revoke a copy, and tells the other.
