# CI minutes per run

Measured for #45 on 2026-12-04, to check the free-tier budget (D-007: about 2,000 Linux minutes a month on GitHub Free; spike [001 § 8](../spikes/001-free-tier.md#8-actions-minutes-per-run) has the method and the earlier runs).

Billed minutes = each job's `completedAt - startedAt` rounded up to a whole minute, summed over the jobs that ran (skipped jobs cost nothing). Read with `gh run view <id> --repo github.com/Gemmon/Watify --json jobs`.

## Path filters and the gate, proved on throwaway branches

Each branch was cut from `main` with one trivial change, pushed, and deleted after the run (`git push origin --delete`). `ci.yml` itself was not touched, because a change to it triggers every part.

| Run | Branch (deleted) | Change | Jobs that ran (seconds) | Skipped | `ci-gate` | Billed min |
|---|---|---|---|---|---|---|
| [47321074398](https://github.com/Gemmon/Watify/actions/runs/47321074398) | `test/issue-45-web-only` | one comment line in `web/src/main.tsx` | changes 5, web 30, ci-gate 3 | backend, images | success | 3 |
| [47321677454](https://github.com/Gemmon/Watify/actions/runs/47321677454) | `test/issue-45-backend-green` | one comment line in `backend/src/watify/seed.py` | changes 8, backend 86, images 67, ci-gate 3 | web | success | 6 |
| [47321402100](https://github.com/Gemmon/Watify/actions/runs/47321402100) | `test/issue-45-stale-openapi` | API title changed, `openapi.json` not regenerated | changes 5, backend 61 (failed at "OpenAPI is up to date"), images 70, ci-gate 2 | web | **failure** | 6 |
| [47321104001](https://github.com/Gemmon/Watify/actions/runs/47321104001) | `test/issue-45-stale-openapi` (first try) | description line too long | backend failed earlier, at Lint; not a drift proof | web | failure | n/a |

What this shows:

- A web-only push runs `changes`, `web` and `ci-gate`; `backend` and `images` are skipped.
- A backend push runs `backend` and `images`; `web` is skipped.
- A stale `openapi.json` fails the backend job at "OpenAPI is up to date", and `ci-gate` turns red with it.
- `ci-gate` is green when every job that ran passed and skipped jobs do not count against it.

## Security scans (#46, D-044), measured

The three scans (`gitleaks`, `semgrep`, `trivy`) run on every push and are not path-filtered. Billed minutes below use the same rule as above.

| Run | Branch | Jobs that ran (seconds) | `ci-gate` | Billed min |
|---|---|---|---|---|
| [47335764226](https://github.com/Gemmon/Watify/actions/runs/47335764226) | `feat/issue-46-security` (backend touched) | changes 12, gitleaks 8, semgrep 25, trivy 22, backend 91, images 33, web 52, web-e2e 137, ci-gate 2 | success | 12 (3 of them the scans) |
| [47336220597](https://github.com/Gemmon/Watify/actions/runs/47336220597) | `test/issue-46-fake-key` (deleted; fake AWS key id in `tests/gitleaks_fake_key.test.txt`) | changes 7, gitleaks 10 (failed: `aws-access-token`), semgrep 23, trivy 19, ci-gate 2 | **failure** | 5 (3 of them the scans) |

What this shows:

- The scans add 3 billed minutes per run, because each job bills at least one minute. Running the three as one job would bill about 1 to 2 minutes instead; kept as three jobs so each shows its own red check and `ci-gate` names it.
- The fake-key proof: gitleaks reports `aws-access-token` in `tests/gitleaks_fake_key.test.txt` and `ci-gate` turns red. The branch was deleted after the run.
- Earlier attempts that do not count as proof: the first fake-key run (47335277331) was cut from `main` and had no scan jobs; run 47335361551 failed the gitleaks job with "missing gitleaks license" because the action's unauthenticated owner lookup hit the API rate limit. Passing `GITHUB_TOKEN` to the action (in `ci.yml`) removed that path.

## Fewer billed minutes (#92, D-057), measured

Measured on 2026-12-07 with the same rule (each job rounded up to a whole minute). Before: ten jobs per run, four of them a few seconds each (`changes`, `gitleaks`, `semgrep`, `trivy`) plus `ci-gate`; images built on every backend change; the 10,000-track benchmarks inside every backend run; every merge into `main` ran everything again. After: job `prepare` holds the filters, the verified-merge check and the scans; `images` builds the images and runs the compose check in one job; the benchmarks have their own step (see [ci-cd.md](ci-cd.md#verified-merges-on-main-d-057)).

| Run | What | Jobs that ran (seconds) | Billed min |
|---|---|---|---|
| [47572302562](https://github.com/Gemmon/Watify/actions/runs/47572302562) | before: `main`, merge of #89 (672be76), full run | changes 5, gitleaks 14, semgrep 25, trivy 68, backend 286, images 201, web 59, web-e2e 174, ci-gate 3 | 19 |
| [47838974949](https://github.com/Gemmon/Watify/actions/runs/47838974949) | before: #91 branch, full run with the compose job | changes 7, gitleaks 13, semgrep 28, trivy 24, backend 418, images 39, compose 161, web 54, web-e2e 168, ci-gate 3 | 20 |
| [47843936321](https://github.com/Gemmon/Watify/actions/runs/47843936321) | after: this branch, full run (`ci.yml` changed), first run of a new branch so the image layer cache was cold | prepare 56, backend 384 (integration 114, benchmarks 153), images 430 (worker image built from scratch, 244), web 69, web-e2e 209, ci-gate 3 | 23 |
| [47845337363](https://github.com/Gemmon/Watify/actions/runs/47845337363) | after: docs-only push (throwaway branch `test/issue-92-docs-only`, deleted) | prepare 49, ci-gate 4 | 2 |
| [47847247261](https://github.com/Gemmon/Watify/actions/runs/47847247261) | after: typical feature push, one comment line in `web/src/main.tsx` and one in `backend/src/watify/logs.py` (same throwaway branch) | prepare 60, backend 224 (no benchmarks), web 64, web-e2e 166, ci-gate 6 | 11 |

The throwaway branch compared with this branch instead of `main` (`base:` on the filter, `ci.yml` left out of the filters): every branch that carries this `ci.yml` before it is merged differs from `main` in `ci.yml`, which runs every part. Run [47845808696](https://github.com/Gemmon/Watify/actions/runs/47845808696) on that branch does not count: the backend comment line failed `ruff format --check`.

What this shows:

- A docs-only push bills 2 minutes instead of 5 (`changes`, three scans, `ci-gate`).
- A typical feature push (backend and web code, no lockfile or Dockerfile) bills 11 minutes instead of 19 to 20: no image builds, no benchmarks, one light job instead of four.
- A full run costs about the same as before (the images and compose check share one job; the benchmarks are a step of `backend`). Full runs happen on `main` when the merge is not verified, and on pushes that change `ci.yml`.
- A verified merge into `main` skips every part the branch run passed. What still runs is what the branch run skipped: for a typical feature, `images` (about 3 minutes with a warm cache) and the benchmarks (a `backend` job of about 4 minutes), plus `prepare` and `ci-gate`: about 9 minutes instead of about 20. Not measured yet: the first verified merge is the merge of #92 itself.

## Per run before #125

| Push touches | Billed min per run |
|---|---|
| docs only (`prepare`, `ci-gate`) | 2 |
| `web/` only (`prepare`, `web`, `web-e2e`, `ci-gate`) | 7 |
| `backend/` code (`prepare`, `backend` without benchmarks, `web-e2e`, `ci-gate`) | 9 |
| `backend/` and `web/` code | 11 |
| plus `watify/search`, `watify/recs` or `seed.py` (the benchmarks step) | +3 |
| plus a Dockerfile, a lockfile or the compose files (`images`) | +3 to 4 (+8 with a cold cache) |
| `main`, not a verified merge, or `ci.yml` itself (everything) | 19 to 23 |
| `main`, verified merge | 2 plus the parts the branch run skipped |

`prepare` and `ci-gate` bill a minute each; `prepare` does about 50 s of work (checkout, filters, three scans). At 2,000 minutes a month (D-007), a feature pushed twice and merged costs about 35 minutes with its deploy (2 × 11, about 9 for the verified merge, 3 to 5 for the deploy), so about 55 such features a month. `concurrency` (`ci-<ref>`) cancels a superseded branch run; runs on `main` are never cancelled in progress.

## Nightly runs before #125

`ci.yml` also runs on a `schedule` (02:17 UTC), as a full run like a non-verified push to `main`: 19 to 23 billed minutes. When `main`'s HEAD already has a green scheduled run, the nightly skips itself and bills 2 minutes (`prepare`, `ci-gate`). Worst case, a push to `main` every day: about 30 x 21 = 630 minutes a month, a third of the 2,000 free minutes (D-007). Typical for this team (a few merge days a week): about 4 full runs a week and idle nights at 2 minutes, roughly 350 to 400 minutes a month. This was the estimate at the time.

Recheck against Settings → Billing → Usage once a month, and add a row here when a job is added (Android #48).

## Under 1,000 a month

Issue #125 targets fewer than 1,000 billed minutes per month (D-079). The estimate uses the push mix from 2026-12-08 to 2026-12-15 inclusive, with 21 branch pushes and 8 pushes to `main` over eight days.

### Monthly estimate

| What | Per month | Billed minutes each | Minutes |
|---|---:|---:|---:|
| Branch pushes, mostly web or backend | ~56 | ~8 | ~450 |
| Dependabot pushes (monthly, six ecosystems) | ~6 | ~10 | ~60 |
| Pushes to `main` (half verified merges) | ~30 | ~5 | ~150 |
| Deploy by part | ~30 | ~3 | ~90 |
| Weekly CI | ~4 | ~25 | ~100 |
| Daily Cron | 30 | 1 | 30 |
| Total | | | ~880 |

### Measured runs

Fill in the `main` rows after the first docs-only push following the merge. For each run, record the run link, job durations and total billed minutes. The expected docs-only jobs are `prepare` and `ci-gate` in CI and `preflight` in Deploy.

| Run | Run link | Jobs and seconds | Billed minutes |
|---|---|---|---|
| Branch CI, everything (`ci.yml` changed) | [49819239103](https://github.com/chrapson551/Watify/actions/runs/49819239103) | `prepare` 56, `backend` 400 with benchmarks, `images` 350, `web-e2e` 276, `web` 106, `android` 340, `ci-gate` 4 | 28 |
| The same before the Playwright and benchmark changes | [49802046834](https://github.com/chrapson551/Watify/actions/runs/49802046834) | `prepare` 54, `backend` 580 with benchmarks, `images` 219, `web-e2e` 262, `web` 75, `android` 325, `ci-gate` 3 | 29 |
| Docs-only push to `main`, CI | Pending first post-merge docs push | Pending | Pending |
| Same docs-only push, Deploy | Pending first post-merge docs push | Pending | Pending |
