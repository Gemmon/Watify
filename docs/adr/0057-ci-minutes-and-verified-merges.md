# D-057. Fewer billed CI minutes: one light job, narrower filters, verified merges on main

- Status: proposed
- Date: 2026-12-07
- Decided by: owner's request in issue #92 (2026-12-07), on the worker's proposal; waits for the user's review. Amends D-040, which stays accepted; also changes how D-044's scans and D-056's compose check are run, not what they check.
- Log: [decisions log](../decisions-log.md)

## Context

Gemmon/Watify is private, so Actions minutes are billed, and GitHub rounds every job up to a whole minute. 1 to 7 December 2026 used 1,563 billed minutes: about 1,040 on branches and 520 on `main`; by job, backend 369, images 220, web-e2e 212, `changes` 133 and `ci-gate` 132 (each a few seconds of work), gitleaks, Semgrep and Trivy about 61 each, deploy about 161. A full run cost 19 to 20 billed minutes in ten jobs (runs 47571219250, 47572302562, 47573170246 on `main`; 47838974949 on the #91 branch with the compose job). Every merge into `main` then ran the same tests again on files the branch run had already tested, because the merge commit (made with `gh pr merge --merge` after `origin/main` was merged into the branch) has the branch head's tree.

## Decision

- **Superseded runs.** `concurrency: ci-<ref>`, with `cancel-in-progress` only off `main`. On `main` runs are never cancelled in progress and queue in push order, so deploys follow the same order. The deploy workflow keeps its own group without cancelling.
- **One light job.** Job `prepare` replaces `changes`, `gitleaks`, `semgrep` and `trivy`: it checks out the full history, runs the path filters (not on `main`), the verified-merge check (only on a push to `main`), decides what runs, and then runs the three scans as steps (D-044), each even when an earlier one failed. The heavy jobs need it with `!cancelled()`, so a scan finding still lets the tests run. `ci-gate` still always runs, needs every job, is red on any `failure` or `cancelled` and treats `skipped` as passed (D-040).
- **Images when needed.** Job `images` builds the API and worker images, checks the API image's `/healthz`, then starts the compose stack (D-056) from the same images, in one job instead of two. It runs when `backend/Dockerfile.*`, `backend/.dockerignore`, `backend/uv.lock`, the compose files, `.env.compose`, `infra/compose/`, `web/pnpm-lock.yaml` or `ci.yml` change, and on `main`; no longer on every backend change.
- **Benchmarks when needed.** The 10,000-track tests (`test_search_benchmark.py`, `test_similar.py`) carry the pytest marker `benchmark`. The backend job runs `-m "not benchmark"` in its integration step and `-m benchmark` in its "Benchmarks" step, which runs only when `watify/search`, `watify/search_index.py`, `watify/recs`, `seed.py`, the benchmark tests or `ci.yml` change, and on `main`. Locally `uv run pytest` still runs them.
- **Verified merges.** On a push to `main`, `prepare` checks that the commit has exactly two parents, that `HEAD^{tree}` equals the second parent's tree, and that the second parent has a successful run of `ci.yml` (GitHub API with the workflow token and `actions: read`). Then each part that passed in that run is skipped: `backend` when its "Integration tests" step passed, the benchmarks when their step passed, `web`, `web-e2e`, `images` when the job passed, the scans when the three "Scan" steps passed. A part that was skipped in the branch run still runs, because every part runs on `main`. `ci-gate` passes with a notice and a job summary linking that run. Squash and rebase merges, direct pushes, a tree that differs, a missing or failed branch run, `workflow_dispatch` and any error in the check mean full CI. The deploy is unchanged: it follows a green CI run on `main` and smoke-tests the deployment.
- **Workers.** Run the local checks first and push as few times as practical (AGENTS.md).
- **Measured** ([ci-minutes.md](../operations/ci-minutes.md)): a docs-only push bills 2 minutes instead of 5, a typical feature push (backend and web code) 11 instead of 19 to 20; a full run stays at about 20.

## Reason

Most of the bill was fixed per-job cost and repeated work, not slow tests: four jobs of seconds each billed a minute apiece, the image builds ran for every backend change, the benchmarks seeded 10,000 tracks twice on every backend push, and every merge re-ran tests on a tree that had just passed. Equal trees are a precise test of "already tested": the same files, the same `ci.yml`, so the cited run checked exactly what is on `main`. Skipping only what passed there, and running everything the branch run skipped, keeps `main` the full backstop for the path filters while dropping the duplicate.

## Alternatives considered

- Trust the previous `main` run for parts whose paths a verified merge did not change: would also make a docs-only merge cheap, but drops the backstop on `main` for the filters; kept for later if the budget needs it.
- Keep the scans as three jobs (D-044's reason: one red check per scanner): 2 more billed minutes per run; the step names in `prepare` still show which scanner failed.
- Fold `web` into `web-e2e`: saves about a minute on web pushes, but mixes a fast lint and unit check with the slow end-to-end one.
- A `pull_request` trigger with merge-queue checks instead of the push trigger: against D-040 and D-031's push flow.
- Path filters for the security scans: a secret or a vulnerable lockfile can sit anywhere (D-044).
- Move CI to self-hosted or another provider: against D-006's portability-with-free-tiers plan, and not needed at this size.
