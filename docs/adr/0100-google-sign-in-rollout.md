# D-100. Google sign-in: Testing mode, one Android client per debug key, takeover as D-010

- Status: accepted
- Date: 2026-12-18
- Decided by: the owner, 2026-12-18 (the three rules under Decision); the implementation notes under Consequences were chosen while building #15 and are open to the owner's review in its pull request
- Log: [decisions log](../decisions-log.md)
- Amends: nothing; applies D-010 and D-022

## Context

D-010 decides how Google sign-in works and D-022 how tokens travel. Building it in #15 left three questions for the owner, after #17 set up the Google Cloud project `watify` (consent screen External in **Testing**, team members as test users, no logo, scopes `openid`, `email`, `profile`), the web client `watify-web` with its two redirect URIs, an Android client for the owner's debug keystore, one for the release key (D-096), and the repository secrets `GOOGLE_WEB_CLIENT_ID`, `GOOGLE_WEB_CLIENT_SECRET`, `GOOGLE_ANDROID_CLIENT_ID`:

1. Does the consent screen stay in Testing (only listed test users, at most 100) or move to Production (anyone with a Google account)?
2. How do other developers' debug builds sign in with Google: one Android OAuth client per debug keystore, or one shared debug keystore?
3. Does an unverified account that a Google sign-in meets get taken over exactly as D-010 says, or does the user first confirm by email?

## Decision

- **Testing until the closed beta.** The consent screen stays in Testing: only the Google accounts listed as test users can sign in with Google. It moves to Production for the closed beta (#53), which is a new owner step, not a new decision.
- **One Android OAuth client per developer debug keystore.** Every developer who runs a debug build gets an Android client of their own (package `app.watify`, the SHA-1 of their debug keystore); nobody shares a debug keystore. JJaneq needs his now. The steps are in [local development](../operations/local-dev.md#google-sign-in), names only.
- **Takeover exactly as D-010.** A Google sign-in whose verified email matches an account with an unverified email takes that account over: its password is cleared, every refresh-token family is revoked and its email is marked verified. No confirmation email is sent first.

## Reason

- Testing needs no brand verification and keeps sign-in to people the team knows while the app is an MVP for the team; the beta is when strangers arrive, so that is when Production is needed.
- A shared debug keystore is a key passed around between machines, and losing control of it means every developer's client changes at once. One client per keystore costs the owner two minutes per developer in the console, keeps each machine's key on that machine, and a developer who leaves loses access by deleting one client.
- The takeover rule already exists to stop pre-registration takeover (a squatter registers the address first and waits). An extra email round trip would keep the squatter's account alive until the real owner clicked, and Google has already proven the address.

## Alternatives considered

- Production now: any Google account could sign in to an unreleased MVP; Google may ask for verification later anyway.
- A shared debug keystore committed or passed around: simpler for the owner, but a key on every machine and in chats.
- Confirm by email before a takeover: one more email flow to build and test, and the squatter keeps access until the click.

## Consequences

- A Google account that is not a test user gets Google's "access blocked" page while the screen is in Testing; the clients show their generic Google error. Adding someone is an owner step in the Google Auth Platform (Audience, Test users).
- A developer without an Android client of their own gets a Credential Manager error in debug builds; release builds use the release-key client and work for every tester.
- A taken-over account keeps its display name and anything else the squatter set before confirming; an unverified account cannot sign in, upload or comment, so that is little.
- Implementation notes from #15 (not owner decisions; the owner can change them in the pull request review):
  - The Google ID token is checked with PyJWT (`pyjwt[crypto]`, RS256 only) against Google's JWKS fetched with the existing `httpx2`, instead of Authlib and google-auth as plan § 6 had said: google-auth fetches keys synchronously with `requests`, and Authlib's Starlette client wants session middleware and plain `httpx`. One crypto dependency (`cryptography`) is added; no provider SDK (D-006).
  - The web client id is public and the API hands it out (`GET /auth/google`), so the web knows whether to show the button and the Android app gets its Credential Manager `serverClientId` without a build-time value. An Android ID token's audience is the web client id.
  - A new Google account is created without accepted terms; the clients ask for them right after the first sign-in, and posting stays refused (`terms-not-accepted`) until they are accepted (D-029).

## Sources

- #15, #17 (owner steps and comment of 2026-12-18), #53
- [D-010](0010-sign-in-methods.md), [D-022](0022-auth-tokens.md), [D-029](0029-moderation-baseline.md), [D-096](0096-android-distribution-from-the-website.md)
