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

## Per run, typical

| Push touches | Billed min per run |
|---|---|
| docs only (`changes`, `ci-gate`) | 2 |
| `web/` only | 3 |
| `backend/` (backend, images) | 5 to 6 |
| `main`, or `ci.yml` itself (everything) | 5 to 6 |
| any push, plus 3 for the security scans (#46) | +3 |

`changes` and `ci-gate` each bill a full minute for 2 to 9 s of work. At 6 minutes for the heaviest run, 2,000 minutes allow about 330 full runs a month; with the deploy workflow (3 to 5 minutes per `main` push) that is still well above the expected push rate for a small team. `concurrency` (`ci-<ref>`, cancel in progress) stops a superseded push from being billed to the end.

Recheck against Settings → Billing → Usage once a month, and add a row here when a job is added (web unit tests #30, Android #48).
