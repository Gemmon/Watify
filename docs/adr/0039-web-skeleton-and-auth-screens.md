# D-039. Web skeleton: session handling, generated client check and the Playwright smoke test

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

Issue #30 builds the web app skeleton and the auth screens on D-003 (React + Vite), D-024 (TanStack, Tailwind + shadcn/ui, a client generated from `backend/openapi.json`), D-022 (access token in memory, refresh token only as an HttpOnly cookie) and D-023 (the `/api` proxy). Some details those leave open: how the session is restored, when the client repeats a request, how "the generated client is current" is enforced, and how CI proves the register, verify and login journey.

## Decision

- **Session.** The access token and its expiry live in one module (`web/src/lib/session.ts`), never in `localStorage`. The root route waits for one silent `POST /auth/refresh` per page load, so a signed-in visitor never sees the login form flash. Refresh tokens work once and reuse revokes the family (D-034), so every caller shares one in-flight refresh request; React's double effect in development cannot trigger a second one.
- **Token refresh in requests.** A request interceptor attaches the bearer token and refreshes first when fewer than 30 seconds remain. A 401 on a `GET` or `HEAD` triggers one refresh and one repeat; requests with a body are not repeated, because their body is spent.
- **Generated client.** `pnpm gen:api` runs openapi-ts (`@hey-api/client-fetch`, types and SDK) from `../backend/openapi.json` into `web/src/api/generated/`, which is committed and never edited by hand. CI runs `pnpm check:api`: it regenerates and fails on any difference from the committed files. The web job also runs when `backend/openapi.json` changes.
- **Components.** shadcn/ui is used the way it is designed: the few components needed (button, input, label) are copied into `web/src/components/ui/` on top of Radix and Tailwind, and more are added when a screen needs them. The pages are plain: labelled fields, errors announced with `role="alert"`, the password rules listed in text (met or not yet) while typing, a skip link, `prefers-reduced-motion` honoured.
- **No Google button yet.** Google sign-in is #15 and is not in `openapi.json`; its button arrives with that issue.
- **Sentry** starts only when `VITE_SENTRY_DSN` is set at build time; an error boundary at the root reports to it.
- **Playwright smoke test** (CI job `web-e2e`, required by `ci-gate`): the API runs in the job against the Postgres service with migrations applied, with `MAIL_BACKEND=console` and `LOG_FORMAT=json` writing to a log file; the web build is served by `vite preview`, whose `/api` proxy is the same as the dev server's. The test registers, reads the verification link from the console mailer's log line (the way a person reads their inbox), opens it, logs in through `/api`, reloads to prove the silent refresh and logs out. Playwright runs only in CI, not on developer machines (D-031).

## Reason

- Refresh tokens are single-use with family revocation (D-034), so two refreshes at once would sign the user out; one shared refresh request per page prevents that.
- A committed client generated from `backend/openapi.json`, with a drift check in CI, keeps builds offline and the web code in step with the API contract (AGENTS.md: never hand-edit generated clients).
- The Playwright smoke test follows the real emailed link from the console mailer's log, so one test covers the API, the `/api` proxy and the pages together.

## Alternatives considered

- Keeping the access token in `sessionStorage`: survives reloads but exposes it to page scripts; the silent refresh makes it unnecessary.
- Repeating requests with a body after a 401: needs buffering every body; the expiry check covers the case.
- Comparing the generated client in CI against a freshly generated copy outside git: same result, but a committed client is what builds and type checks use.
- Mocking the mailer in the browser test: would not test the real link the API emails.

## Consequences

- Any API change needs `uv run python -m watify.export_openapi` and then `corepack pnpm gen:api` in `web/`; CI fails when either is forgotten.
- The CI web E2E job needs Chromium (`playwright install --with-deps chromium`), about one minute extra.
- The e2e test depends on the console mailer's log format (`event: "email"` with `to` and `links`); changing it means changing `web/e2e/auth.spec.ts`.

## Sources

- [plan.md § 11](../../plan.md), D-003, D-022, D-023, D-024, D-031, D-034
