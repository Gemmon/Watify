# D-004. Mobile: Android first, native Kotlin + Jetpack Compose + Media3

- Status: superseded by D-071 (2026-12-16, the user: Expo)
- Date: 2026-11-22
- Decided by: user (research: results/mobile-researcher.md section 1)
- Log: [decisions log](../decisions-log.md)

## Context

The team knows Kotlin. Background playback, lock-screen controls and queues are the hard parts of a music app.

## Decision

Mobile: Android first, native Kotlin + Jetpack Compose + Media3; iOS later.

## Reason

Team knows Kotlin; Media3 MediaSessionService is the best-supported path for background playback and lock-screen controls; no Mac or $99/yr Apple account needed for v1.

## Alternatives considered

- Compose Multiplatform for Android + iOS
- Kotlin Multiplatform + SwiftUI
- React Native + Expo (research default for TypeScript teams)
- Flutter

## Consequences

- Android CI runs on Linux runners: no macOS minutes (matters on a private repo, D-007).
- iOS later means Sign in with Apple (guideline 4.8) and a Mac at that time.
- Android details are in D-025.

## Sources

- [results/mobile-researcher.md](../../results/mobile-researcher.md)
