# D-040. CI triggers on push only, and `ci-gate` is the single verdict

- Status: accepted
- Date: 2026-12-04
- Decided by: worker for #45, within D-027 and D-031; the human can overrule
- Log: [decisions log](../decisions-log.md)

## Context

D-027 asked for pull-request CI with path-filtered jobs and one `ci-gate`; D-031 moved CI to a push trigger on every branch because developers merge and push without a pull-request step. #45 had to prove the filters and the gate with real runs (measurements: [ci-minutes.md](../operations/ci-minutes.md)).

## Decision

- `ci.yml` keeps `on: push` for all branches plus `workflow_dispatch`. No `pull_request` trigger is added: a pull request from a branch in this repository would run everything twice (once for the push, once for the pull request), doubling billed minutes.
- A pull request therefore shows the push run's checks for its head commit. Path filters compare the pushed branch with `main`, so a branch that only touches `web/` runs `changes`, `web` and `ci-gate`.
- `ci-gate` always runs. It is red when any job it needs ended `failure` or `cancelled`, and green when every job that ran passed; `skipped` jobs (a filtered-out part) do not count against it. It is the only check that may be required (see [ci-cd.md](../operations/ci-cd.md)), because the filtered jobs do not report when skipped.
- A change to `.github/workflows/ci.yml` runs every part, since the workflow is part of both filters.
- Superseded runs on the same ref are cancelled (`concurrency: ci-<ref>`).
- The OpenAPI drift check is the backend job step `python -m watify.export_openapi --check`; it fails the job, and so `ci-gate`, on a stale `openapi.json`.

## Reason

One trigger keeps the minutes budget (D-007) predictable, and one required check keeps the future ruleset independent of which parts a push touched.

## Alternatives considered

- Add `pull_request` and drop `push` on feature branches: needs a pull request for every branch run, against D-031's flow.
- Both triggers: every pull-request commit runs twice.
- Require `backend`, `images` and `web` individually: skipped required checks block merges on pushes that never needed them.

## Consequences

- The filters were proved on throwaway branches (run ids in ci-minutes.md); a new component (web tests #30, Android #48) adds its filter and joins `ci-gate`'s `needs`.
- If the team later wants required reviews, a pull-request rule can sit next to the required `ci-gate` without changing the workflow.

## Sources

- [D-027](0027-ci-cd-github-actions.md), [D-031](0031-push-to-deploy-without-local-docker.md), [D-032](0032-no-branch-protection-on-free.md)
