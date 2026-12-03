# D-010. Sign-in: email + password and Google

- Status: accepted
- Date: 2026-11-22
- Decided by: user (research: results/stack-researcher.md section 7, results/mobile-researcher.md section 3)
- Log: [decisions log](../decisions-log.md)

## Context

Accounts are core. Hosted identity providers are fast but lock users into a vendor; own auth moves with the database.

## Decision

Sign-in: email + password (own accounts, argon2 hashes, email verification and password reset) and Google (on the web the OIDC authorization-code flow with PKCE, handled by the API; on Android a Credential Manager Google ID token posted to the API and verified there, see D-025).

## Reason

User's choice. Own auth tables keep accounts portable between free tier and VPS (D-006). If iOS ships later, Apple guideline 4.8 requires Sign in with Apple next to Google. Needs a transactional email service on a free tier (provider chosen in its issue).

## Alternatives considered

- GitHub OAuth
- Hosted auth (Clerk, Supabase Auth, Firebase Auth)

## Consequences

- A free-tier transactional email provider reached over SMTP (portable); Mailpit catches mail locally.
- Google Cloud OAuth clients (web, Android) are an owner task (external accounts issue).
- Token design is D-022.
- Wording aligned on 2026-11-22 after the docs-writer review (results/docs-writer.md, Disagreements and gaps).

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- [results/mobile-researcher.md](../../results/mobile-researcher.md)
