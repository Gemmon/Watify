# Watify

Watify is an app for sharing and listening to music: accounts, uploading tracks, streaming playback, automatic grouping by genre and BPM, search, and taste-based recommendations, with a React web client and an Android (Kotlin) client over a Python FastAPI backend. It is built by a small team and its AI coding agents as a non-commercial MVP for under 1,000 users.

Read first: [plan.md](plan.md) (the current plan), [docs/decisions-log.md](docs/decisions-log.md) (every decision with its reason), [docs/README.md](docs/README.md) (documentation index, requirements and architecture).
Decisions: `docs/adr/`, one file per decision, plus one row in `docs/decisions-log.md` with the reason. When the human decides how something is done here, it goes in a new file there and a new row in the log.

## Commands

The application code does not exist yet; the first issues of the plan create it. Until an issue adds a command below, it does not run.

- Run locally: `docker compose up --build --wait` (created by the issue "Docker compose dev stack", plan.md § 1).
- Test: `docker compose -f compose.test.yaml run --rm tests` (created by the issue "Test strategy and compose test stack", plan.md § 13).
- Typecheck and lint: `docker compose -f compose.test.yaml run --rm lint` (same issue).
- Planning package check, exists now: `sh ./verify` (rook-loop done-check; read-only).

Every command runs through Docker so it behaves the same on Windows, macOS, Linux and in CI. A component may also document its native commands (`uv run pytest`, `pnpm test`, `./gradlew test`) in its own README.

## How work moves here

1. **Plan.** A piece of work starts as a plan: `plan.md` at the root, one at a time. A finished plan moves to `docs/plan/done/`, next to its issue split in `docs/plan/`.
2. **Split.** The plan is split into issues with the `split-plan` skill (`.agents/skills/split-plan/`). Every issue carries `Source: plan.md § <n>` and `Done when:`.
3. **Human review.** A human reviews the split before any issue is published. No issue is published without their yes.
4. **Workers.** One worker per issue, each on its own branch or worktree. Pick the model and the effort per issue: the strongest for logic, a cheaper one for views, copy and tests.
5. **Closing comment.** A worker closes its issue with a comment in exactly this shape:

   ```
   done: <what changed, one line>
   worker: <harness> · <model> · <effort>
   commit: <sha or "none">
   ```

   `<harness>` is the harness's own name (claude-code, codex, cursor), `<model>` the model id the harness reports, `<effort>` the reasoning effort it ran at.
6. **Closing.** An issue is closed only when its `Done when` holds. If it can't hold yet, it stays open and says what it waits on.

## Issues

Issues live in this repo's GitHub issues: Gemmon/Watify. One place per plan, never a mix. `docs/plan/issues.md` keeps the split table the human approved, with a link to each published issue; GitHub is the source of truth for issue state.

Every issue carries `Source:` and `Done when:`, and also a `Worker:` line with the suggested model and effort (`Worker: claude-opus-5-5 · high`), and `Depends on:` when another issue must land first. A step that waits on someone outside the team carries `Waits on:`, and the issues after it carry `Blocked by:`.

## Skills

Shared skills live in `.agents/skills/`, one folder each, with a `SKILL.md` inside. That folder is the one source for every harness on this repo. A harness that loads skills from somewhere else points there, with a link or a config entry. Never copy a skill: copies drift.

## Rules

- Never commit `.env`, tokens or keys. Secrets live in GitHub environment secrets and provider secret stores; docs and issues name a secret, never hold its value.
- Portability (D-006): the same Docker images run locally, in CI and on every host; configuration comes only from environment variables; object storage is reached only through the S3 API; the job queue lives in Postgres; no provider-specific SDK in application code (no Neon serverless driver, no Fly Machines API, no hosted auth). Moving from the free tier to a VPS must stay a half-day job.
- Licensing (D-005): Watify is non-commercial. The Essentia code (AGPL-3.0) and Essentia/Discogs-EffNet model weights (CC BY-NC-SA 4.0) may be used only while that holds, and only behind the pluggable analyzer interface. Before any monetisation or opening beyond the team, the licensing review issue must be closed.
- User-generated content (D-009, D-029): every feature that lets users publish (tracks, comments, playlists, profiles) ships with reporting, blocking and moderation hooks, and with terms accepted before posting.
- Every API change regenerates `openapi.json`, and the web and Android clients are generated from it; never hand-edit generated clients.
- Database changes go through Alembic migrations that are backward compatible for one release (expand, then contract).
- A new decision about how Watify is built gets an ADR in `docs/adr/` and a row in `docs/decisions-log.md` with its reason, in the same pull request.
