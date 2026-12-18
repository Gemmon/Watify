# D-096. The Android app is downloaded from Watify's website, not from Google Play

- Status: accepted
- Date: 2026-12-18
- Decided by: the owner, 2026-12-18
- Log: [decisions log](../decisions-log.md)
- Plan: [Android app from the website](../plan/next/android-website-distribution.md)

## Context

D-025 ends with "distribution through Google Play internal testing", and D-027 plans a "signed AAB to Play internal testing on version tags". Both wait on #39: a Play developer account, the app in Play Console, its forms and declarations, Play App Signing and an upload key, all owner steps that have not happened. #48 (the release pipeline) and the Android line of the beta checklist in #53 are blocked behind it. Meanwhile the release APK builds today and is 6.6 MB unsigned (`:app:assembleRelease`, R8 on, no native libraries, measured 2026-12-18). The owner wants the app in people's hands without Play.

## Decision

The Android app is distributed from Watify's own website. Google Play is dropped for now; bringing it back is a new decision.

- **Download page.** The web client sends an Android phone, on its first page load, to `/download`, which offers "Download the app" and "Continue in the browser". The choice is remembered on the device, and "Continue in the browser" opens the page that was asked for. iPhone and desktop are never sent there (there is no iOS app, D-004), and neither are crawlers. A footer link reaches the page at any time.
- **Storage.** The APK and a small version manifest live in R2 under `app/android/`, written and read only through the S3 API (D-006).
- **Signing.** The APK is signed with Watify's own release key, created by the owner, kept offline by the owner and by JJaneq (a team member), and in CI as repository secrets. Its certificate fingerprint is published on the download page.
- **Releases.** A tag `android-v<X.Y.Z>` builds the signed APK and uploads it, then the manifest, to R2; a failed run changes nothing users see.
- **Updates.** At start the app checks the latest released version and, if it is newer, shows "Update available" and opens the download. The update is never forced.

This supersedes, in D-025, the clause "distribution through Google Play internal testing" (and with it the alternative "Firebase App Distribution instead of Play internal testing" and the consequence "Play Console needs the foreground-service declaration, Data safety form, UGC declaration and an account-deletion URL (owner task)"), and, in D-027, the sentence part "signed AAB to Play internal testing on version tags". The rest of D-025 and D-027 stays. D-029's safety rules stay for every client, store or no store.

The owner settled the details on 2026-12-18, and the plan lists each: the clients learn the latest version from an API endpoint over the private bucket, with presigned URLs; the redirect is for phones only, and nobody is asked again after "Continue in the browser"; release notes are in English only, from the tag message; the release workflow reuses the existing `R2_*` secrets; only admins can create `android-v*` tags; the app sends its version in an `X-Client-Version` header; #39 is closed as not planned, #48 is rewritten in place, #53 is kept with one line changed.

## Reason

Play blocks the Android release on several owner steps with a store and its forms, for an app that a non-commercial MVP for under 1,000 users (D-001) can hand out itself. The web is already the way people reach Watify, so it is the natural place to offer the app, and a page with a choice keeps the web usable on Android for those who do not want to install. R2 already holds Watify's files with no egress fee, and a 6.6 MB APK costs nothing to store or serve there. Without Play, nothing updates the app, so the app has to say itself when a new version is out.

## Alternatives considered

- **Keep Google Play internal testing (D-025):** waits on the developer account and Play Console, and internal testing reaches only listed testers.
- **Firebase App Distribution:** a Google account per tester and a provider SDK path, against D-006's portability rule, and still limited to invited testers.
- **GitHub Releases:** needs a public repository for anonymous downloads, and puts the download outside Watify's own site.
- **An in-app installer (`REQUEST_INSTALL_PACKAGES`):** fewer taps per update, but a sensitive permission that Play restricts, and more code; opening the download in the browser reuses the permission the user gave the browser for the first install.
- **A banner on every page instead of a one-time page:** the owner chose a page with a choice.

## Consequences

- The owner and JJaneq hold the only key that can update the app, each with an offline copy, plus the CI secret. Losing every copy means every user uninstalls to update; the key is handed over only in person or through an end-to-end-encrypted channel.
- Users must allow their browser to install unknown apps once, and Play Protect may warn about an app from outside Play. Google's developer verification (checked 2026-12-18) does not yet apply to an APK installed from a website, and is to reach all certified phones in 2027; the owner registers `app.watify` with the release key's fingerprint before the first release reaches people outside the team (plan § 12).
- Old app versions stay in use longer, because updates are not automatic; the API's backward-compatibility rule has to hold across app versions for longer.
- #39 is closed as not planned, #48 is rewritten for R2, and #53 keeps its checklist with the Android line changed.
- `android.md`'s Play checklist becomes a store-and-safety checklist; D-005 is unchanged (the app holds no Essentia code or weights).
- `web/public/.well-known/assetlinks.json` with the release fingerprint lets shared playlist links (D-087) open the installed app.
