receipt: sha256 c2107c0c88dcf676caec943d16b3bfa855391197cf7d5440db0dd944d9c5d4eb

# Watify mobile app options (researched 2026-11-22)

## Summary
- Recommended default for both team profiles: React Native + Expo (SDK 58, released 2026-10-15) with react-native-track-player v5 (latest 5.13.0, 2026-10-28) for audio. Flutter is the strongest alternative for a Python-centric team that wants no TypeScript. Native Kotlin + Swift is the ceiling for audio quality and Android Auto/CarPlay, at roughly twice the build cost.
- TypeScript-centric team: React Native + Expo gives shared TypeScript, shared API client (generated from OpenAPI) and shared validation with the React web app. UI code is not shared 1:1 with the web unless react-native-web or a shared-logic-only approach is chosen (unconfirmed which is better; not researched).
- Python-centric team: the backend language does not constrain the mobile choice. React Native/Expo is still the lowest-risk option because of EAS tooling and the one-JS-toolchain argument. Flutter (Dart) is equally valid.
- RNTP v5.10.0+ needs React Native 0.76+ with bridgeless (New Architecture); the legacy architecture is dropped. expo-audio (SDK 58) now has lock-screen controls with playlists, but it is newer and thinner than RNTP for a music queue (see item 2).
- Store rules that become hard requirements: UGC filter, report, block and contact info (Apple 1.2); Sign in with Apple if Google sign-in is offered (4.8); in-app account deletion (Apple 5.1.1(v), Google Play); Play UGC EULA, in-app reporting, blocking; Android 14+ `mediaPlayback` foreground service type declared in manifest and in Play Console.
- Copyright: both stores treat user-uploaded music as an IP risk. Neither page read describes a mandatory DMCA process for an app. Plan a takedown workflow anyway (unconfirmed as a store requirement; see Risks).
- Resumable large uploads: no framework gives this out of the box. tus (protocol 1.0.0, 2016) or S3 multipart with presigned URLs is needed; expo-background-task is a poor fit for large uploads (Expo docs).
- Android Auto is feasible with a Media3 MediaLibraryService; CarPlay needs an Apple entitlement request. Neither is cheap in React Native (RNTP Android Auto/CarPlay support: unconfirmed).
- Release tooling: EAS Free plan has 15 Android + 15 iOS builds/month and 1,000 update MAUs; Starter is $19/month. Maestro (cli-2.12.1, 2026-11-02) is the lowest-effort E2E choice; Sentry has React Native 8.36.0 (2026-11-17).
- Pages marked "unconfirmed" below could not be verified with the fetch tool (tried: official page fetch).

## 1. Framework comparison

Criteria status "Y" = supported by a maintained, documented path; "Partial" = possible with caveats; "Unconfirmed" = I could not verify on a primary page.

| Criterion | RN + Expo | Flutter | Native Kotlin + Swift | Compose Multiplatform (KMP) | PWA / Capacitor |
|---|---|---|---|---|---|
| Background playback | Y: RNTP, expo-audio (config plugin enables Android FGS permissions and iOS `audio` mode; expo-audio docs) | Y: just_audio + audio_service (audio_service 0.18.19, 2026-06-29) | Y: Media3 MediaSessionService; AVFoundation | Y via native Media3/AVFoundation behind expect/actual (no single cross-platform audio lib confirmed) | Partial/unconfirmed: iOS WebView/PWA background audio not verified |
| Lock-screen / notification controls | Y: RNTP; expo-audio `setActiveForLockScreen` (SDK 58 adds playlists) | Y: audio_service | Y: MediaSession, MPNowPlayingInfoCenter | Y natively | Unconfirmed for Capacitor; web Media Session API exists but not verified |
| Queue | Y: RNTP queue; expo-audio `useAudioPlaylist` | Y: just_audio ConcatenatingAudioSource (not verified in 2026 docs; just_audio page states gapless on Android/iOS/macOS) | Y | Y native | Weak (JS-managed) |
| Gapless | RNTP: unconfirmed in v5 docs; expo-audio docs say playlists support gapless, no detail | Y on Android, iOS, macOS (pub.dev just_audio) | Y: ExoPlayer, AVQueuePlayer (AVQueuePlayer gapless is not guaranteed; unconfirmed) | Y native | Unconfirmed |
| Caching / offline downloads | Partial: expo-audio `preload` and `downloadFirst`; RNTP caching: unconfirmed; app-level download manager needed | Partial: `LockCachingAudioSource` is experimental (pub.dev) | Y: Media3 download/cache modules (media3 1.11.0 notes mention download changes) | Y native | Partial (service worker cache, unconfirmed on iOS) |
| Pick file and upload (large, resumable) | Partial: expo-document-picker (`copyToCacheDirectory` defaults true, may hurt large files); resumable needs tus or S3 multipart; background upload: unconfirmed | Partial: file_picker + tus client (not verified) | Y: URLSession background uploads, WorkManager | Partial | Partial: browser file input, no background |
| OAuth Google/Apple with PKCE | Y: expo-auth-session supports code + PKCE; `expo-apple-authentication` is iOS only (no Android/web) | Y (plugins; not verified in this research) | Y: native SDKs | Partial | Partial |
| Push notifications | Y (expo-notifications; not re-verified in 2026) | Y (firebase_messaging; not verified) | Y | Partial | Partial; iOS web push needs installed PWA (unconfirmed) |
| Android Auto / CarPlay | Partial: native modules needed; RNTP support unconfirmed | Partial: community plugins, unconfirmed | Y: best path (MediaLibraryService; CarPlay entitlement) | Y via native layer | No |
| Code sharing with web | Best for TypeScript (logic, API client, types); UI via react-native-web optional | Flutter web exists but not researched; no JS sharing | None | Compose for Web is Beta (Kotlin/Wasm); iOS Stable (kotlinlang.org) | Highest: same web app |
| Learning curve | Low for TS team; medium for Python team (React + native config) | Medium (Dart) | High (two languages, two stacks) | High (Kotlin + Compose, Swift for glue) | Lowest |

Recommendation:
- Python-centric team: choose React Native + Expo if the team is willing to learn React once (shared with a React web app is a plus); choose Flutter if they prefer a single typed language with first-class audio packages (just_audio 0.10.6, 2026-06-29; audio_service 0.18.19). Skip native-only and KMP unless a mobile specialist is hired.
- TypeScript-centric team: React Native + Expo. Share generated OpenAPI client, zod/type schemas, business logic with the web app.
- What would change it: if Android Auto/CarPlay is a launch requirement, go native (or add a native module on top of RN). If the app is only a thin web wrapper at launch, Capacitor/PWA is cheapest but background audio on iOS is unverified; test before committing.

## 2. Audio libraries and status (2026-11-22)

| Library | Latest version / date | Maintainer | New Architecture / Expo | Notes and blockers |
|---|---|---|---|---|
| react-native-track-player (RNTP) | v5.13.0, 2026-10-28 (rntp.dev changelog); GitHub latest release tag `v5`, 2026-09-30 | doublesymmetry | v5.10.0 needs RN 0.76+ with bridgeless; legacy architecture dropped. Expo compatibility: unconfirmed (changelog silent); a dev build/config plugin is normally needed | v5.11.0 deprecates `handling`/`Remote*` events (removed in 6.0). Frequent releases. License: unconfirmed (not fetched) |
| expo-audio | Docs reference SDK 58 package, recommended ~58.0.12; SDK 58 released 2026-10-15 | Expo team | Tracks current Expo SDK (SDK 58 uses React Native 0.88 per expo.dev changelog) | Lock screen with playlists added in SDK 58. Only one player/playlist controls the lock screen; interruption mode must be `doNotMix`. Without lock-screen controls, Android background audio stops after about 3 minutes (docs). Stops on headphone disconnect |
| react-native-audio-api | 1.0.1, 2026-11-16 (GitHub) | Software Mansion | Prebuilt binaries; New Arch status unconfirmed | Web-Audio-style API (synthesis, processing), not a streaming player with queue. Use for analysis/visualisation, not as the main player (my reading; the release notes mention only low-level fixes) |
| react-native-video (audio use) | v6.19.3, 2026-09-18 (GitHub) | TheWidlarzGroup | unconfirmed | Video player; audio-only, queue and lock-screen features not verified. Not recommended as the music player |
| just_audio | 0.10.6, 2026-06-29 | Ryan Heise | n/a (Flutter) | License Apache-2.0 or MIT. Gapless on Android/iOS/macOS/Win/Linux; caching is experimental |
| audio_service | 0.18.19, 2026-06-29 | Ryan Heise | n/a | Background + notification/lock screen; release notes empty |
| media_kit | 1.2.6 ("11 months ago" on pub.dev, no exact date) | media-kit.dev | n/a | MIT; broader platform coverage; slower release cadence; maintainer health unconfirmed |
| Android Media3 / ExoPlayer | Stable 1.11.1, 2026-09-10; 1.12.0-beta01, 2026-11-11 | Google (AndroidX) | n/a | `MediaSessionService`/`MediaLibraryService`; 1.11.0 fixed `ForegroundServiceStartNotAllowedException` crashes in notification manager |
| iOS AVFoundation + MPNowPlayingInfoCenter | Platform APIs, no separate release | Apple | n/a | Apple documentation page returned no usable text; the audio background mode and `MPNowPlayingInfoCenter` / `MPRemoteCommandCenter` usage listed here is from general knowledge, unconfirmed from the page |

Recommendation:
- Python-centric team: if React Native, use RNTP v5 for the player; if Flutter, just_audio + audio_service.
- TypeScript-centric team: RNTP v5 as primary player; expo-audio only for simple clip playback or if the team wants fewer native modules and accepts a thinner queue/caching feature set. Pin Expo SDK 58 and RNTP 5.13.x and test on a real device.
- What would change it: if RNTP lags behind a future Expo SDK, or if expo-audio gains gapless/offline caching that is proven in testing, move to expo-audio. If Android Auto is required, plan for Media3 `MediaLibraryService` natively.

## 3. Store and platform rules

| Topic | Apple | Google Play / Android | Source |
|---|---|---|---|
| UGC | Guideline 1.2: filter objectionable material, reporting mechanism with timely responses, block abusive users, published contact info | UGC policy: users accept terms (EULA) before uploading, ongoing moderation, in-app report of objectionable content and users, blocking where public UGC or one-on-one interaction | Apple guidelines; Play UGC policy |
| Third-party login | 4.8: if Google (or other social) login is the primary account method, offer an equivalent login service limiting data to name/email, allowing hidden email, no ad tracking (Sign in with Apple qualifies); not required if only own account system | No equivalent rule found | Apple guidelines |
| Account deletion | 5.1.1(v): in-app deletion required if account creation exists; must delete entire record, not just deactivate; customer-service-only flows not acceptable; revoke Sign in with Apple tokens | Prominent in-app path plus a web link for deletion requests; Data safety form questions | Apple deletion page; Play account deletion page |
| Background audio | `UIBackgroundModes` = `audio`; must really play audio (unconfirmed from Apple page; general knowledge) | Foreground service with `mediaPlayback` type, permission `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, no runtime prerequisite; declare types in Play Console App content (Android 14+/target 34+) | Android FGS types page |
| Notification permission | n/a here | Android 13+: `POST_NOTIFICATIONS` runtime permission; media-session notifications are exempt; a foreground-service notification is still required | Android notification-permission page |
| Music copyright | 4.5.2(ii): cover art/metadata only in connection with playback or playlists; 5.2.3: no facilitating illegal file sharing; 5.2: only content you created or have a license to use | IP policy: no apps that infringe or induce infringement; developers may be asked to prove rights; Google responds to clear copyright notices. No DMCA procedure for apps spelled out on the page read | Apple guidelines; Play IP policy |

Apple guidelines page text was read in full to the 5.3 section; page footer shows "Last Updated: October 16, 2026".

Recommendation:
- Python-centric team: build the moderation backend first (report, block, takedown, deletion endpoints); the mobile framework does not affect these obligations.
- TypeScript-centric team: same; additionally use Sign in with Apple natively on iOS (`expo-apple-authentication` is iOS-only) and a web OAuth flow for Android.
- What would change it: if Google sign-in is dropped in favor of email/password only, 4.8 no longer applies. If a licensing deal is made with rights-holders, copyright handling changes.

## 4. Release and test tooling

| Tool | Version / date or pricing | What it covers | Notes |
|---|---|---|---|
| Expo EAS (Build, Submit, Update) | Pricing page seen 2026-11-22: Free $0 (15 Android + 15 iOS builds, 1,000 update MAUs), Starter $19/month + usage ($45 build credit, 3,000 MAUs), Production $199/month + usage (50,000 MAUs) | Cloud builds, store submission, OTA updates | OTA updates must not change native code |
| Fastlane / Codemagic | Not researched (no pages fetched) | Flutter and native pipelines | Unconfirmed |
| Maestro | cli-2.12.1, 2026-11-02 | YAML-based mobile E2E, any framework | License unconfirmed (not fetched) |
| Detox | 20.51.3, 2026-05-30 (about 6 months old) | RN-focused grey-box E2E | Slower cadence than Maestro |
| Patrol | 4.11.0 (pub.dev "19 days ago", no exact date), Apache-2.0 | Flutter E2E with native interactions | Flutter only |
| Sentry (React Native) | 8.36.0, 2026-11-17 | Crash and performance monitoring | Pricing not researched |
| Firebase Crashlytics | Not researched | Crash reporting | Unconfirmed |

Recommendation:
- Python-centric team: Expo EAS + Maestro + Sentry (if RN), or Codemagic + Patrol + Sentry/Crashlytics (if Flutter).
- TypeScript-centric team: EAS + Maestro + Sentry; Detox only if grey-box RN tests are needed.
- What would change it: Free-tier build limits (15 per platform per month) will be exceeded by an active team; budget Starter or higher.

## Requirements the stores impose
- [ ] Report mechanism for tracks and users in the app, with timely moderation responses (Apple 1.2; Play UGC).
- [ ] Block users (Apple 1.2; Play UGC for public UGC).
- [ ] Filter objectionable material at upload (Apple 1.2); define it in terms of use users accept before uploading (Play UGC).
- [ ] Published contact information in app and listing (Apple 1.2).
- [ ] Terms of use / EULA accepted before upload (Play UGC).
- [ ] Offer Sign in with Apple (or equivalent privacy-preserving login) if Google login is offered (Apple 4.8).
- [ ] In-app account deletion removing the whole account record and personal data, including user-generated content, unless law requires retention; no support-only flow (Apple 5.1.1(v) and deletion page).
- [ ] Revoke Sign in with Apple tokens at deletion (Apple deletion page).
- [ ] Account deletion in-app plus a public web deletion URL, and Play Data safety form deletion answers (Play account deletion page).
- [ ] Android: `mediaPlayback` foreground service type and `FOREGROUND_SERVICE_MEDIA_PLAYBACK` permission in manifest; declare in Play Console App content (Android FGS types page).
- [ ] Android 13+: request `POST_NOTIFICATIONS` in context before push notifications (media-session notifications exempt).
- [ ] iOS: `audio` background mode (unconfirmed from Apple page; verify in Xcode docs).
- [ ] Rights: upload terms must require the uploader to hold rights; cover art/metadata used only with playback (Apple 4.5.2); a takedown process for infringement notices (Play IP policy; DMCA process requirement itself unconfirmed).
- [ ] Android Auto: media app design requirements before listing for Auto (developer.android.com car media page).
- [ ] CarPlay: entitlement request form to Apple before building (Apple CarPlay page).

## Risks and open questions
- Apple "background audio" page and Apple CarPlay audio-entitlement details were not fully verifiable (the fetch returned only titles or generic summaries); verify directly.
- RNTP license, Expo New Architecture default status for SDK 58 and RNTP-with-Expo compatibility are unconfirmed (changelog and Expo SDK 58 post were silent).
- Flutter latest stable version could not be read (docs page showed "Loading..."; footer suggests docs for Flutter 3.50, unconfirmed as the release).
- Capacitor: latest 8.6.2 (2026-11-12) but no audio plugin evaluated; iOS background audio in WebView unverified.
- No framework gives resumable background upload of large files; tus 1.0.0 dates from 2016 (still described as ready for general adoption); an iOS background URLSession upload may need a native module. Not researched: S3 multipart with presigned URLs.
- expo-background-task is a poor fit for large uploads (system-timed, may be interrupted).
- Expo `expo-apple-authentication` does not support Android or web; Android Apple login needs web flow.
- Copyright: both stores place the infringement burden on developers; a takedown/repeat-infringer process and a rights-holder contact are advisable. Legal advice recommended.
- Instruction-like text in fetched pages: none found that tried to direct this research; fetched pages were treated as data.
- Python-vs-TS team size and language not decided; the recommendation above is the same default (RN + Expo) for both, with Flutter as alternate.

## Sources
1. https://api.github.com/repos/doublesymmetry/react-native-track-player/releases/latest · RNTP latest release v5, 2026-09-30 · seen 2026-11-22
2. https://rntp.dev/changelog · RNTP versions through 5.13.0, bridgeless requirement from 5.10.0 · 2026-11-22
3. https://docs.expo.dev/versions/latest/sdk/audio/ · expo-audio background, lock screen, playlists, preload, 3-minute Android limit · 2026-11-22
4. https://expo.dev/changelog · Expo SDK 58 dated 2026-10-15 · 2026-11-22
5. https://expo.dev/changelog/sdk-58 · SDK 58 on RN 0.88, expo-audio lock screen with playlists · 2026-11-22
6. https://expo.dev/pricing · EAS plan prices and limits · 2026-11-22
7. https://developer.apple.com/app-store/review/guidelines/ · Apple 1.2, 4.8, 5.1.1(v), 4.5.2, 5.2.3; last updated 2026-10-16 · 2026-11-22
8. https://developer.apple.com/support/offering-account-deletion-in-your-app/ · Apple account deletion rules and token revocation · 2026-11-22
9. https://support.google.com/googleplay/android-developer/answer/9876937 · Play UGC policy · 2026-11-22
10. https://support.google.com/googleplay/android-developer/answer/13327111 · Play account deletion requirement · 2026-11-22
11. https://developer.android.com/develop/background-work/services/fgs/service-types · `mediaPlayback` FGS type, permission, Play Console declaration · 2026-11-22
12. https://developer.android.com/develop/ui/views/notifications/notification-permission · POST_NOTIFICATIONS; media sessions exempt · 2026-11-22
13. https://api.github.com/repos/software-mansion/react-native-audio-api/releases/latest · audio-api 1.0.1, 2026-11-16 · 2026-11-22
14. https://api.github.com/repos/ryanheise/audio_service/releases/latest · audio_service 0.18.19, 2026-06-29 · 2026-11-22
15. https://api.github.com/repos/ryanheise/just_audio/releases · just_audio 0.10.6, 2026-06-29 · 2026-11-22
16. https://pub.dev/packages/just_audio · license, gapless, caching, background support · 2026-11-22
17. https://pub.dev/packages/media_kit · media_kit 1.2.6, MIT · 2026-11-22
18. https://developer.android.com/jetpack/androidx/releases/media3 · Media3 1.11.1 stable, 1.12.0-beta01 · 2026-11-22
19. https://api.github.com/repos/expo/expo/releases/latest · Expo packages released 2026-11-17 (58.x) · 2026-11-22
20. https://api.github.com/repos/mobile-dev-inc/Maestro/releases/latest · Maestro cli-2.12.1, 2026-11-02 · 2026-11-22
21. https://api.github.com/repos/wix/Detox/releases/latest · Detox 20.51.3, 2026-05-30 · 2026-11-22
22. https://pub.dev/packages/patrol · Patrol 4.11.0, Apache-2.0 · 2026-11-22
23. https://api.github.com/repos/getsentry/sentry-react-native/releases/latest · Sentry RN 8.36.0, 2026-11-17 · 2026-11-22
24. https://kotlinlang.org/docs/multiplatform/supported-platforms.html · Compose Multiplatform iOS Stable, web Beta · 2026-11-22
25. https://api.github.com/repos/ionic-team/capacitor/releases/latest · Capacitor 8.6.2, 2026-11-12 · 2026-11-22
26. https://support.google.com/googleplay/android-developer/answer/9888072 · Play IP/copyright policy · 2026-11-22
27. https://developer.android.com/training/cars/media · Android Auto media app architecture and requirements · 2026-11-22
28. https://developer.apple.com/carplay/ · CarPlay entitlement request process · 2026-11-22
29. https://tus.io/protocols/resumable-upload · tus protocol 1.0.0 (2016-03-25), MIT · 2026-11-22
30. https://api.github.com/repos/TheWidlarzGroup/react-native-video/releases/latest · react-native-video v6.19.3, 2026-09-18 · 2026-11-22
31. https://docs.expo.dev/versions/latest/sdk/apple-authentication/ · Sign in with Apple iOS-only in Expo · 2026-11-22
32. https://docs.expo.dev/guides/authentication/ · expo-auth-session code + PKCE guidance · 2026-11-22
33. https://docs.expo.dev/versions/latest/sdk/document-picker/ · picker options, large file caveat · 2026-11-22
34. https://docs.expo.dev/versions/latest/sdk/background-task/ · background task limits · 2026-11-22
35. https://developer.apple.com/documentation/xcode/configuring-background-execution-modes · fetched, returned title only; background audio claims unconfirmed · 2026-11-22
