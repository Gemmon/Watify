# D-071. The Android app is built with Expo and replaces the Kotlin app

- Status: accepted
- Date: 2026-12-16
- Decided by: the user (2026-12-16)
- Log: [decisions log](../decisions-log.md)

## Context

D-004 chose native Kotlin, and D-068 brought in WatSound's Kotlin app as the base of the client.

## Decision

- The Android app is built with Expo (React Native) and fully replaces the Kotlin app. This supersedes D-004, D-025 and D-068.
- Android still comes first and iOS later, as in D-004.
- [The behaviour contract](../mobile/android-contract.md) stays the source for what the app does.
- Faster uploads come first; the Expo work gets its own plan. `android/` stays as it is until then.

## Reason

The user's choice. Their reasons were not recorded.

## Alternatives considered

- **Keep the Kotlin app:** it works and its uploads already run in the background, but the user chose Expo.

## Consequences

- About 28,600 lines of Kotlin, tests included, are replaced.
- Background playback and uploads that survive a killed app need native modules; the Kotlin uploader is a candidate for one. The Expo plan decides.
- The Android docs and CI job describe the Kotlin app until the Expo plan lands.

## Sources

- D-004, D-025, D-068
- [Expo FileSystem](https://docs.expo.dev/versions/latest/sdk/filesystem-legacy/)
