# Load test results (k6)

Status: **one local run, red; the workflow run is pending.** A run by hand on a developer machine (2026-12-11) failed every p95 threshold, with no failed requests; the cause is below. The first dispatched workflow run fills the table under Results (issue #44, D-064).

## Method

- **Workflow.** `.github/workflows/load.yml`, started by hand (Actions, Load, Run workflow). `workflow_dispatch` only and no URL input: the API starts inside the job, so a run cannot reach production (never against production without the owner's yes). Run it before the VPS move and before launch; each run bills about 5 to 8 minutes (D-057).
- **Setup.** `ubuntu-24.04` runner (2 vCPU shared by the API, Postgres, SeaweedFS and k6), `pgvector/pgvector:pg18` service, SeaweedFS for storage, 10,000 seeded tracks (`python -m watify.seed --tracks 10000`), one API process, k6 2.4.0 from `grafana/setup-k6-action`. No worker: uploads stop at `POST /tracks/{id}/complete`, because running the analyzer would measure Essentia, not the API.
- **Data.** `infra/k6/prepare.py` registers 20 users (the seed's users have no password) and gives 500 seeded tracks a `stream` file row (the seed makes none, so every stream request would be a 409). Each user has its own client address through `X-Proxy-Secret` and `X-Client-IP`. The job raises `REGISTER_PER_IP_PER_HOUR` and `UPLOAD_DAILY_QUOTA`, so a 429 means the test is wrong or a limit is too tight, and fails the run.
- **Scenarios** (`infra/k6/load.js`, run together; think time about 1 s):

  | Scenario | VUs | Requests |
  |---|---|---|
  | browse | 15 (half signed in) | `GET /genres`, `/bpm-buckets`, `/tracks?sort=new` and its next page, `/tracks?genre&bpm_min&bpm_max` |
  | search | 15 (half signed in) | `GET /search?q=` for the terms of the in-process benchmark (words, a tag, an artist, typos), alone and with `genre` and a BPM range |
  | stream URL | 15 (signed in) | `GET /tracks/{id}/stream` on random tracks; the presigned URL is not fetched (that load belongs to storage) |
  | upload | 5 (signed in), 20 uploads each | `POST /tracks`, PUT of a 1 KiB WAV to the presigned URL, `POST /tracks/{id}/complete` |

  Browse, search and stream run for 2 minutes; upload ends after its 100 uploads.
- **Thresholds.** p95 under 300 ms for browse, search, stream URL, `POST /tracks` and `complete` (JSON endpoints of the API); `http_req_failed` under 1 percent; checks over 99 percent; zero 429 answers. The PUT to storage has no threshold. A red run is not loosened silently: the numbers go in the table with the cause.

## Reading the numbers

- A shared 2-vCPU runner with a local Postgres measures the code, not Neon's free compute, Fly or the VPS. Do not compare it with those; compare runs of this workflow with each other.
- The in-process search benchmark (`docs/architecture/search.md`, p95 73 ms over all requests, 102 ms worst scenario, budget 200 ms) goes through `TestClient` without a network hop and with one client; here the API serves 50 users at once, so higher numbers are expected. Similar (`/tracks/{id}/similar`, budget 100 ms) is not a scenario here.
- The stream scenario covers the API's presigning only; the real stream files are not there.

## Results

| Date | Run | Commit | Runner | Seed | VUs |
|---|---|---|---|---|---|
| pending the first run | | | | | |

| Scenario | Requests | p50 | p95 | max | Threshold (p95 < 300 ms) |
|---|---|---|---|---|---|
| browse | | | | | pending the first run |
| search | | | | | pending the first run |
| stream URL | | | | | pending the first run |
| upload: create draft | | | | | pending the first run |
| upload: complete | | | | | pending the first run |
| upload: PUT to storage (not gated) | | | | | n/a |

Failed requests: pending. 429 answers (expected 0): pending. Notes and cause of any red threshold: pending.

## Local runs (by hand, not the workflow)

Numbers from a developer machine are not comparable with the workflow's runner; they are here because they found a cause worth fixing.

| Date | Commit | Machine | Seed | VUs |
|---|---|---|---|---|
| 2026-12-11 | `a774290` (feat/issue-47-k6-load-test) | WSL2, 8 vCPU; one native `uvicorn` process; Postgres and SeaweedFS in the compose stack, reached through Docker's port proxy | 10,000 | 50 |

| Scenario | Requests | p50 | p95 | max | p95 < 300 ms |
|---|---|---|---|---|---|
| browse | 1,600 | 1,057 ms | 2,000 ms | 3,869 ms | FAIL |
| search | 998 | 1,286 ms | 2,201 ms | 3,423 ms | FAIL |
| stream URL | 1,009 | 752 ms | 1,678 ms | 4,761 ms | FAIL |
| upload: create draft | | 921 ms | 2,024 ms | 3,159 ms | FAIL |
| upload: complete | | 1,006 ms | 1,963 ms | 3,421 ms | FAIL |
| upload: PUT to storage (not gated) | | 12 ms | 20 ms | 1,159 ms | n/a |

Requests: 3,907 (31.8/s). Failed: 0.00 %. 429 answers: 0. Checks passed: 100.00 %.

**Cause.** Every scenario is slow by the same amount, including the stream URL (3 queries, about 30 ms alone), so the one API process was saturated rather than any single endpoint being slow. The track lists are the reason: a page of 20 tracks from `GET /tracks` or `GET /search` runs 62 to 65 SQL statements, because each track loads its analysis, its overrides and its cover and peaks files with one query each (3 x 20). No statement took over 20 ms (`log_min_duration_statement`), but each round trip cost about 3.6 ms here, so one page took about 225 ms with no load at all, and about 30 requests a second filled the process. A service container on the workflow's runner has shorter round trips, but on Neon every round trip crosses the network, so batching these three lookups per page is the fix, not a looser threshold.
