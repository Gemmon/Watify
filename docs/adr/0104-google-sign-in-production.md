# D-104. Google sign-in opens to every Google account (consent screen In production)

- Status: accepted
- Date: 2026-12-19
- Decided by: the owner, 2026-12-19
- Log: [decisions log](../decisions-log.md)
- Amends: [D-100](0100-google-sign-in-rollout.md) (the consent screen no longer waits for the closed beta, #53)

## Context

D-100 kept the Google consent screen in **Testing** until the closed beta: only listed test users could sign in with Google. Google sign-in shipped in #176 (#15) and was confirmed on the deployed site on 2026-12-19. The owner wants it open to everyone now. AGENTS.md (D-005) asks for the licensing review to be closed before Watify opens beyond the team; the owner closed it the same day (#29, D-103), and approved the legal texts that the consent screen links to (#28, D-102).

## Decision

- The consent screen moves from Testing to **In production** now, ahead of the closed beta. Any Google account can reach it; the test-user list no longer matters.
- Branding in Google Auth Platform: app name `Watify`, home page `https://watify.pages.dev/`, privacy policy `https://watify.pages.dev/legal/privacy`, terms `https://watify.pages.dev/legal/terms`. No logo for now. Brand verification (Search Console ownership of the domain) is optional and done by the owner when wanted; it only decides whether Google shows the app name on the consent screen.
- Nothing changes in the code: the API, web and Android do not depend on the publishing status. D-101 still limits matching by email to addresses Google runs (Gmail or a Workspace `hd`), so "everyone" means every Gmail and Workspace account; other Google accounts sign up with email and password.
- Per-developer Android debug clients stay as D-100 says.

## Reason

- Only non-sensitive scopes are asked (`openid`, `email`, `profile`), so Google requires no app verification and shows no unverified-app screen or user cap (support.google.com/cloud/answer/13463073, /7454865). Publishing is an owner step in the console, with no cost.
- The two preconditions the repository sets for opening beyond the team now hold: the licensing review (D-103) and the approved legal texts (D-102).

## Alternatives considered

- Keep Testing until the closed beta (D-100 as it was): every new user would have to be added by hand.
- Brand verification first: delays opening by minutes to days, for the app name on one screen.

## Consequences

- The steps the owner follows are in the handoff for the console session (`.claude/handoffs/google-oauth-production.md`, local); the result is recorded in #53 or the PR that carries this decision.
- Without brand verification Google may show the domain instead of `Watify` on the consent screen.
- Android Google sign-in for everyone arrives with release `android-v1.1.0`; release 1.0.2 has no Google button.
- [local development](../operations/local-dev.md#google-sign-in) no longer says test users are needed, except for the per-developer debug client.

## Sources

- #15, #17, #28, #29, #53, PR #176
- [D-010](0010-sign-in-methods.md), [D-100](0100-google-sign-in-rollout.md), [D-101](0101-google-email-authority.md), [D-102](0102-approved-legal-texts.md), D-103 (licensing review, #29)
- https://support.google.com/cloud/answer/13463073, https://support.google.com/cloud/answer/7454865, https://developers.google.com/identity/protocols/oauth2/production-readiness/brand-verification
