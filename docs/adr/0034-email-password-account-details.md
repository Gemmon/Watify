# D-034. Email and password accounts: the details D-022 leaves open

- Status: accepted
- Date: 2026-12-03
- Decided by: user at review (2026-12-04), on the proposal of the worker for #14 (claude-code), within D-022
- Log: [decisions log](../decisions-log.md)

## Context

Issue #14 builds email and password accounts on D-010 and D-022 (argon2id, a 15-minute HS256 access JWT with a key id, a rotating 30-day refresh token with reuse detection, rate limits, no account enumeration). Several choices are not written down there: how registration behaves for an address that already has an account, when login is allowed, where email links point, how long reset links live, how the signing keys are configured and rotated, what the rate limits are, and how a client learns the current terms version.

## Decision

- **Registration never tells whether an address has an account.** `POST /auth/register` always answers 202 with the same body. A new address gets a verification email. An address with a verified account gets a notice ("someone tried to sign up; sign in or reset your password") and nothing changes. An address with an unverified account is taken over by the new registration: new password and display name, earlier verification links void, a new link sent, so only whoever reads the mailbox can finish signing up. A banned identity (D-029) gets no email.
- **Login needs a verified email.** After a correct password, an unverified account gets 403 `email-not-verified`; registering again sends a new link. A wrong password and an unknown email get the same 401, after the same argon2 work.
- **Email links open the web app**, `PUBLIC_WEB_URL` + `/verify-email?token=` or `/reset-password?token=`; that page posts the token to `POST /auth/verify` or `POST /auth/password/reset`. Email tokens are random 256-bit values, stored as SHA-256, used once (one `UPDATE ... RETURNING`). Verification links live 24 hours, reset links 1 hour. A reset also confirms the email, voids the other reset links and revokes every refresh token of the account.
- **Emails go out after the response** (a FastAPI background task), so neither mail latency nor its timing shows in the answer. They move to the job queue (#5) if lost emails become a problem.
- **Signing keys:** `JWT_SIGNING_KEYS` is a JSON map of key id to key, each at least 32 bytes; `JWT_ACTIVE_KID` names the signing key (optional with one key). Any listed key verifies. Rotation is add, switch, remove ([docs/operations/auth-keys.md](../operations/auth-keys.md)). Local and test runs fall back to a built-in dev key; production without keys answers 503 on sign-in instead of failing to start.
- **Web and Android tokens:** the web gets the refresh token only as the cookie `watify_refresh` (HttpOnly, Secure, SameSite=Strict, `Path=/api/auth`, 30 days); a request with `X-Client: android` gets it only in the JSON body, and is refused with 400 if it also carries that cookie. Reuse detection is strict: a used refresh token presented again revokes its family, with no grace period (two tabs refreshing at the same moment sign that sign-in out).
- **Rate limits** are in-process fixed windows (plan.md § 2), keyed by the client IP (trusted `X-Client-IP` only with a matching `X-Proxy-Secret`, D-023) and by the lower-cased email: register 10/h per IP and 3/h per email; verify 20/h per IP; login 30 per 15 min per IP and 10 per 15 min per email; refresh 120 per 15 min per IP; forgot password 5/h per IP and 3/h per email; reset 10/h per IP. Over the limit: 429 problem with `Retry-After`.
- **Terms versions:** `terms_versions(version, published_at)`; the current version is the newest one already published. Clients read it from `GET /auth/terms` and send it as `terms_version` at registration; any other value gets 409 `terms-outdated` with `current_terms_version`. Posting endpoints use `require_current_terms` (403 `terms-not-accepted`). Migration 0002 seeds `2026-12-03-placeholder`; #27 publishes the real texts.
- **Passwords** are 8 to 128 characters and must contain a lowercase letter, an uppercase letter, a digit and a symbol (any character that is not a letter or digit; a space counts). The user chose these composition rules at review over NIST SP 800-63B's length-plus-blocklist approach. A 422 names what a new password lacks; login does not check the rules, so no existing password is locked out by a later change.

## Reason

Every answer that could reveal an account is identical, which is what D-022 and plan.md § 6 ask for; taking over an unverified account closes the pre-registration squatting gap the same way D-010 does for Google. Links that only open a page survive mail scanners that prefetch links. A key map with an active id rotates without signing anyone out. Strict reuse detection is what D-022 says; a grace window can be added if users hit it.

## Alternatives considered

- Register answers 409 for a taken email (reveals accounts).
- Allow login before verification and gate posting instead (more states to check in every posting endpoint).
- Verification by a GET link straight to the API (a mail scanner that opens links would spend the token).
- Signing with the last key in the map instead of `JWT_ACTIVE_KID` (implicit; JSON key order is easy to break).
- Fail at startup in production without signing keys (a missing secret would take the whole API down, health checks included).
- Rate limits in Postgres (not needed with one API machine; revisit on the VPS).

## Consequences

- Clients need `/verify-email`, `/reset-password` and `/forgot-password` pages (web issues) and must fetch `GET /auth/terms` before showing the sign-up form.
- Owner: set `JWT_SIGNING_KEYS`, `PROXY_SHARED_SECRET` (on Fly and as a Pages secret), `SMTP_*` and `MAIL_FROM` for production ([ci-cd.md](../operations/ci-cd.md)).
- Behind a misconfigured proxy secret every user shares one IP bucket; the per-IP limits then act as global limits.

## Sources

- [plan.md § 6](../../plan.md), D-010, D-022, D-023, D-029
- NIST SP 800-63B, section 3.1.1 (memorized secrets)
- RFC 7518, section 3.2 (HMAC key size)
