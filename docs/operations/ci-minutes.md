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

## Per run, typical

| Push touches | Billed min per run |
|---|---|
| docs only (`changes`, `ci-gate`) | 2 |
| `web/` only | 3 |
| `backend/` (backend, images) | 5 to 6 |
| `main`, or `ci.yml` itself (everything) | 5 to 6 |

`changes` and `ci-gate` each bill a full minute for 2 to 9 s of work. At 6 minutes for the heaviest run, 2,000 minutes allow about 330 full runs a month; with the deploy workflow (3 to 5 minutes per `main` push) that is still well above the expected push rate for a small team. `concurrency` (`ci-<ref>`, cancel in progress) stops a superseded push from being billed to the end.

Recheck against Settings → Billing → Usage once a month, and add a row here when a job is added (web unit tests #30, Android #48).
