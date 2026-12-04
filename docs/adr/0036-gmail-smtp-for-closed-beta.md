# D-036. Gmail SMTP sends account email during the closed beta

- Status: accepted
- Date: 2026-12-04
- Decided by: user (2026-12-04)
- Log: [decisions log](../decisions-log.md)

## Context

#14 sends verification and password-reset emails over any SMTP relay (`MAIL_BACKEND=smtp`, `SMTP_*`, `MAIL_FROM`); D-010 left the provider to #49. Transactional providers such as Resend send only from a domain you verify, and Watify has no domain yet: the web app runs on `watify.pages.dev`, which belongs to Cloudflare.

## Decision

- During the closed beta, the API sends account email through a Gmail account over SMTP: `smtp.gmail.com`, port 587 with STARTTLS, the Gmail address as `SMTP_USER`, a Google app password as `SMTP_PASSWORD`, and `MAIL_FROM` set to `Watify <the same Gmail address>`.
- The values are Fly secrets on `watify-api`, set by the owner (names in [ci-cd.md](../operations/ci-cd.md)); no value is stored in the repository.
- Revisit when Watify opens beyond the team or moves to a VPS: buy a domain (Cloudflare Registrar), verify it with a transactional provider (Resend was the candidate) and change only the six secrets; no code changes.

## Reason

It costs nothing, needs no domain, and Gmail's sending limit (about 500 messages a day) is far above what a closed beta under 1,000 users sends. The mailer speaks plain SMTP, so switching providers later is a configuration change.

## Alternatives considered

- Resend with a verified domain: better deliverability and a branded sender, but needs a domain (about $10 a year); kept as the revisit step.
- Resend's test sender (`onboarding@resend.dev`): delivers only to the account owner's own address, so real users would get nothing.
- Free domains (eu.org, FreeDNS subdomains): slow approval and poor reputation with mail providers.

## Consequences

- Email arrives from a Gmail address, not a Watify domain; some providers may file it as spam more often than mail from a verified domain.
- The Gmail account needs 2-Step Verification for the app password; whoever holds that account controls Watify's outgoing mail.
- #49's email-provider item is done with this decision.

## Sources

- [Google: sign in with app passwords](https://support.google.com/accounts/answer/185833)
- [D-010](0010-sign-in-methods.md), [ci-cd.md](../operations/ci-cd.md), #14
