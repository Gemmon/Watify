# D-068. The Android client starts from WatSound's app

- Status: accepted
- Date: 2026-12-14
- Decided by: the user (base app, Kotlin, English interface, no backend change); the kept structure on the main agent's recommendation; accepted by the owner 2026-12-16, who kept the Kotlin app and withdrew D-071 (Expo)
- Log: [decisions log](../decisions-log.md)

## Context

`android/` held an empty skeleton. WatSound, a sibling project of a team member, has a working native app: Compose, a Media3 background player with a queue, encrypted token storage and 998 JVM tests. It fits D-004 (native Kotlin), and the web already took WatSound's look (D-065). Issue #109 mentioned Expo, which would reverse D-004 and leave nothing to reuse.

## Decision

- The app is copied from WatSound commit `c0ff44b` and moved to the Watify API.
- It keeps its manual dependency container (`AppContainer`) and hand-written fakes. This amends D-025, which named Hilt and MockK.
- The generated client lives in its own module, `:api`, and is committed. Gradle applies two fixes to the generator's output.
- The backend does not change. Creator names and liked state, which a track does not carry, are read from `GET /users/{id}` and `GET /me/likes`.
- The interface is in English only, like the web.
- [The behaviour contract](../mobile/android-contract.md) is the source for both code and tests.

## Reason

The player, the queue and their tests are the costly part and do not depend on the API. Moving to Hilt and MockK would rewrite every constructor and test for no change in behaviour.

## Alternatives considered

- **Expo (issue #109):** a rewrite, and it reverses D-004.
- **Write from the empty skeleton with Hilt:** follows D-025 to the letter, and repeats work that is done and tested.
- **Add the creator's name and a liked flag to the track answer:** fewer requests, but needs a backend release first. It can still come later.

## Consequences

- A list makes one extra request per new creator, cached for the life of the process.
- Ratings, like counts and editing or deleting a track leave the app until the API has them (#121, #122).
- Fixes made in WatSound later are not carried over by themselves.

## Sources

- WatSound: <https://github.com/JJaneq/watsound>, `mobile/`
- D-004, D-022, D-025, D-065
