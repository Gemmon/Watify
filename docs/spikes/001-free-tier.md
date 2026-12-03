# Spike 001: free-tier assumptions

- Source: [plan.md § 1](../../plan.md#1-repository-tooling-and-local-stack) (the spike bullet)
- Issues: [#3](https://github.com/Gemmon/Watify/issues/3) local part (assumptions 1, 5, 7, 8), [#57](https://github.com/Gemmon/Watify/issues/57) account part (assumptions 2, 3, 4, 6 and the real-machine part of 1)
- Started: 2026-12-03
- Throwaway code: [`spikes/`](https://github.com/Gemmon/Watify/tree/cf51e67/spikes) and [`.github/workflows/spike-001.yml`](https://github.com/Gemmon/Watify/blob/cf51e67/.github/workflows/spike-001.yml); deleted before merge and kept at commit `cf51e67`, which the links point to. Only this file and the decision rows stay.

Research marked these assumptions "unconfirmed" or risky; the spike settles each one before code depends on it. Numbering is the same in #3 and #57. Each section says what was checked, with which command or page, the numbers, and the verdict. A refuted assumption gets a row in the [decisions log](../decisions-log.md).

## Summary

| # | Assumption | Issue | Verdict | Decision |
|---|---|---|---|---|
| 1 | `essentia-tensorflow` installs on `python:3.14-slim` x86_64; Discogs-EffNet, Genre Discogs400 and TempoCNN load; CPU time and peak RAM for a 4-minute track fit Fly shared-cpu-1x 1 GB or 2x 2 GB | #3, #57 | **Confirmed** (local part): installs on CPython 3.14 with `libatomic1`; all models load; a 4-minute track takes 7.5 CPU s and peaks at 586 MiB (cgroup) on 1 CPU / 1 GB, no OOM ([run 47200424134](https://github.com/Gemmon/Watify/actions/runs/47200424134)). Real Fly machines: #57 | none |
| 2 | Neon resumes from scale-to-zero fast enough | #57 | not checked yet | |
| 3 | Fly worker autostarts through Flycast, stops on exit, total cost within $5 | #57 | not checked yet | |
| 4 | R2 presigned PUT with CORS, Range GET returns 206, pinned `Content-Type` | #57 | not checked yet | |
| 5 | Procrastinate: licence, maintenance, and enqueue, retry with backoff and exit when idle on Postgres 18 | #3 | Licence (MIT) and maintenance: confirmed. Behaviour: confirmed with Procrastinate's in-memory connector; on Postgres 18.7 every check passed too ([run 47200424134](https://github.com/Gemmon/Watify/actions/runs/47200424134)) | none |
| 6 | Pages Function keeps cookies and `Set-Cookie`; `SameSite=Lax` refresh cookie works in three browsers | #57 | not checked yet | |
| 7 | Branch protection and required checks work on a private repository under GitHub Free | #3 | **Refuted** | [D-032](../adr/0032-no-branch-protection-on-free.md) |
| 8 | Actions minutes per run keep CI within the 2,000 included minutes | #3 | Confirmed for the jobs that exist (2 to 6 billed minutes per CI run, 5 per deploy); Android is an estimate | none |

Already confirmed on 2026-12-03 while linking Neon, before the spike: the Neon project in `eu-central-1` runs PostgreSQL 18.7, with `vector` 0.8.7, `pg_trgm`, `unaccent` and `citext` available. D-014's "PostgreSQL 18 if Neon offers it" therefore holds, and CI's `pgvector/pgvector:pg18` service container is the same major.

## 1. essentia-tensorflow on python:3.14-slim, models, CPU and RAM

### Local part (#3)

Measured on 2026-12-03 on a Windows 11 machine without Docker or WSL, so nothing could be imported; what can be checked without running Linux was checked directly.

**Wheels on PyPI** (`https://pypi.org/pypi/essentia-tensorflow/json`, read with a Python script):

| Release | Date | Linux x86_64 wheels | Other wheels |
|---|---|---|---|
| 2.1b6.dev1438 (latest) | 2026-05-19 | cp314 only, `manylinux_2_17` | cp314 macOS arm64 and x86_64 |
| 2.1b6.dev1389 | 2025-07-24 | cp39 to cp313 | macOS |

- No Linux arm64 wheel in any release, and no Windows wheel: the worker image stays x86_64, and developers cannot import essentia natively on Windows (D-031 already runs the worker only in CI and on Fly).
- Licence on PyPI: `AGPL-3.0-only` (D-005). Dependencies: `numpy>=1.25`, `pyyaml`, `six`.
- Resolution for the target, with uv 0.12.7:
  - `uv pip compile req.in --python-version 3.14 --python-platform x86_64-manylinux_2_28` resolves to essentia-tensorflow 2.1b6.dev1438, numpy 2.5.5, pyyaml 6.0.4, six 1.17.0.
  - `--python-version 3.13` fails: "we only found wheels for `essentia-tensorflow` (v2.1b6.dev1438) with the following Python implementation tag: `cp314`".
  - `--python-platform aarch64-manylinux_2_28` fails: wheels exist only for `manylinux_2_17_x86_64` and macOS.
- So the latest release needs CPython 3.14 exactly. D-013's Python 3.14 holds, and `backend/.python-version` and the Dockerfiles stay on 3.14. The flip side: the worker cannot move to Python 3.15 until essentia publishes cp315 wheels, or it pins the older release.

**Install size** (`uv pip install --target ess-target --python-version 3.14 --python-platform x86_64-manylinux_2_28 essentia-tensorflow==2.1b6.dev1438`): the wheel is 278 MiB to download, and installs to 669 MiB: 574 MiB is `essentia_tensorflow.libs/` (a bundled `libtensorflow` 2.5.0 and `libdrm`), 41 MiB `essentia/`, 53 MiB numpy. The worker image will be about 700 MiB larger than the API image before models.

**Shared libraries.** I read the ELF headers of `_essentia.cpython-314-x86_64-linux-gnu.so` and the bundled libraries with pyelftools:

- The highest glibc symbol version any of them needs is `GLIBC_2.17`. `python:3.14-slim` is Debian with glibc well above that.
- `_essentia` needs `libatomic.so.1`, which the wheel does not bundle.
- The `python:3.14-slim` linux/amd64 image (Python 3.14.10, 4 layers, 41.5 MiB compressed) does not contain `libatomic.so.1`. I checked by streaming its layers from Docker Hub and listing the file names. It does contain `libstdc++.so.6`, `libgcc_s.so.1`, `libc.so.6`, `libdl.so.2` and `librt.so.1`.
- Expected result, which the `Spike 001` run shows in its "Plain python:3.14-slim" step: `pip install` succeeds, but `import essentia` fails until `apt-get install libatomic1`. [`spikes/essentia/Dockerfile`](https://github.com/Gemmon/Watify/blob/cf51e67/spikes/essentia/Dockerfile) installs it, and #11 must do the same in `backend/Dockerfile.worker`.

**Models** (downloaded from `essentia.upf.edu/models/` and hashed on 2026-12-03; all files are dated 2023-05-16; weights are CC BY-NC-SA 4.0, D-005):

| File | Bytes | SHA-256 |
|---|---|---|
| `feature-extractors/discogs-effnet/discogs-effnet-bs64-1.pb` | 18,366,619 | `3ed9af50d5367c0b9c795b294b00e7599e4943244f4cbd376869f3bfc87721b1` |
| `classification-heads/genre_discogs400/genre_discogs400-discogs-effnet-1.pb` | 2,057,977 | `3885ba078a35249af94b8e5e4247689afac40deca4401a4bc888daf5a579c01c` |
| `classification-heads/genre_discogs400/genre_discogs400-discogs-effnet-1.json` | 14,951 | `2d367319d9b782ffa10f69abf0e805b3ac4e10899025e5bdbaceda3919b243e0` |
| `tempo/tempocnn/deepsquare-k16-3.pb` | 4,833,690 | `0086829d55c252262f2f768ce5c94512bf1ed759cdeb01a863766ed071478798` |

The models' JSON metadata settles two facts research had marked unconfirmed, and corrects one:

- The Discogs-EffNet embedding is **1280-d** (`PartitionedCall:1`, shape `[64, 1280]` per batch of 64 patches). It fits `halfvec(1280)` with an HNSW index (D-014). Genre Discogs400 takes it and outputs 400 styles (`PartitionedCall:0`).
- Discogs-EffNet and Genre Discogs400 expect **16 kHz** input.
- TempoCNN expects **11,025 Hz**, not 16 kHz. RhythmExtractor2013 and KeyExtractor run at 44.1 kHz. So "decode once to 16 kHz" (plan.md § 5) is really one decode plus resamples to 16 kHz and 11,025 Hz. #11 should resample from one decoded buffer.

**Model load, CPU time and peak RAM: confirmed** in [run 47200424134](https://github.com/Gemmon/Watify/actions/runs/47200424134) (GitHub-hosted x86_64 runner, 2026-12-03). These need x86_64 Linux. [`spikes/essentia/analyze.py`](https://github.com/Gemmon/Watify/blob/cf51e67/spikes/essentia/analyze.py) runs what `EssentiaAnalyzer` will run on a 4-minute track:

- RhythmExtractor2013 and KeyExtractor at 44.1 kHz;
- Discogs-EffNet and the Genre Discogs400 head at 16 kHz;
- TempoCNN at 11,025 Hz.

It reports CPU time (user plus system, all threads), wall time and peak RSS per stage, and the container's cgroup `memory.peak`. The `essentia` job of [`spike-001.yml`](https://github.com/Gemmon/Watify/blob/cf51e67/.github/workflows/spike-001.yml) runs it twice in each of two containers:

- `--cpus=1 --cpuset-cpus=0 --memory=1g --memory-swap=1g`, standing in for Fly shared-cpu-1x with 1 GB;
- `--cpus=2 --cpuset-cpus=0,1 --memory=2g --memory-swap=2g`, standing in for shared-cpu-2x with 2 GB.

It reports `oom_killed` if a run runs out of memory. The cpuset makes TensorFlow see one or two CPUs, as it would on the Fly machine. Results (wall time is the sum of the stages):

| Limit | Run | Exit / OOM | Total CPU s | Wall s (stages) | Peak RSS MiB | cgroup peak MiB | BPM (RE2013 / TempoCNN) |
|---|---|---|---|---|---|---|---|
| 1 CPU, 1 GB | 1 | 0 / no | 7.50 | 7.42 | 735 | 586 | 124 / 124 |
| 1 CPU, 1 GB | 2 | 0 / no | 7.49 | 7.41 | 735 | 586 | 124 / 124 |
| 2 CPU, 2 GB | 1 | 0 / no | 10.06 | 6.99 | 796 | 645 | 124 / 124 |
| 2 CPU, 2 GB | 2 | 0 / no | 9.97 | 6.92 | 799 | 647 | 124 / 124 |

The test track is synthetic by default: 240 s of 44.1 kHz stereo at 124 BPM, with kick, hi-hat, a chord and noise. Model CPU time depends on the track's length, not its content. A real CC0 track can be passed with the `track_url` input.

What the run shows:

- Every model loads (Discogs-EffNet, Genre Discogs400, TempoCNN). Both BPM estimators return 124, the key is A major, the embedding is `[240, 1280]` (one 1280-d row per patch, averaged to one vector by #11), and the top styles are Electronic sub-styles.
- Discogs-EffNet is more than half the cost: 3.9 CPU s of 7.5. RhythmExtractor2013 is 2.1 s; everything else is under 0.4 s each.
- A second CPU barely helps: wall time drops from 7.4 s to 7.0 s while CPU time rises to 10 s. **1 CPU and 1 GB is enough**, with about 400 MiB of headroom at the cgroup peak; at about 7.5 s per 4-minute track, analysis is not the bottleneck.
- The analysis image (`python:3.14-slim`, the wheel and four models) is 826 MiB.

### Real machines (#57)

#57 appends the same measurement on Fly shared-cpu-1x 1 GB and shared-cpu-2x 2 GB in `fra` here, and the chosen worker size for #47.

## 2. Neon resume time

Checked by #57.

## 3. Fly autostart through Flycast, stop on exit, cost

Checked by #57.

## 4. R2 presigned PUT, CORS, Range and Content-Type

Checked by #57.

## 5. Procrastinate

**Licence and maintenance** (PyPI JSON and `gh api repos/procrastinate-org/procrastinate`, 2026-12-03):

- Licence: MIT, from both the GitHub licence field and the PyPI classifier. It is permissive, so D-005 does not apply.
- Releases: 3.12.0 on 2026-11-19 and 3.11.0 on 2026-11-10; eight releases in 2026 (3.7.2 to 3.12.0). The last push to the repository was 2026-11-30; it is not archived; 1,470 stars, 72 open issues. The top human contributor has 1,190 commits.
- Requirements: Python >= 3.11, `psycopg[pool]`. Pure Python (`py3-none-any`), so there are no wheel constraints.

**Behaviour.** [`spikes/procrastinate/spike.py`](https://github.com/Gemmon/Watify/blob/cf51e67/spikes/procrastinate/spike.py) uses Procrastinate the way the worker would (plan.md § 2):

- enqueues 200 jobs, then drains them with `wait=False`;
- runs two workers at once over 200 more jobs;
- runs a job that fails twice under `RetryStrategy(max_attempts=4, exponential_wait=2)`, and a job that always fails;
- runs a waiting worker that exits once nothing has started for 3 s and nothing is left in `todo`;
- on Postgres only, measures how fast LISTEN/NOTIFY wakes an idle worker.

Results with Procrastinate 3.12.0's `InMemoryConnector`, run locally (`uv run --no-project --python 3.14 --with procrastinate==3.12.0 --with "psycopg[binary]" python spikes/procrastinate/spike.py`, CPython 3.14.7 on Windows):

| Check | Result |
|---|---|
| Worker with `wait=False` returns by itself once nothing is due | yes; 200 jobs (10 ms each) drained in 3.34 s |
| Every job ran exactly once; two concurrent workers never ran the same job | yes (400 of 400) |
| Retry with exponential backoff | attempts 2.04 s and 4.08 s apart, then success on the third attempt |
| A job that keeps failing ends `failed` | yes, after 3 runs with `max_attempts=2` |
| Waiting worker exits once idle and the queue is empty | yes, after 9.16 s (it stayed up for the scheduled retries, then 3 s idle) |
| Final statuses | 401 `succeeded`, 1 `failed` |

On Postgres 18 the same script also applies Procrastinate's schema and measures the time to enqueue one job and the LISTEN/NOTIFY wake-up. The `procrastinate` job of `Spike 001` ran it against `pgvector/pgvector:pg18`, the same service container as `ci.yml` ([run 47200424134](https://github.com/Gemmon/Watify/actions/runs/47200424134)):

| Check on Postgres 18 | Result |
|---|---|
| `server_version` / `apply_schema` seconds | 18.7 / 0.01 s |
| Enqueue ms per job / drain 200 jobs with `wait=False` | 1.06 ms / 2.86 s |
| Two workers, no double run / retry gaps / `failed` after max attempts | yes / 2.27 s and 4.03 s / yes, after 3 runs |
| LISTEN/NOTIFY pick-up ms (default poll is 5 s) | 12 ms |
| Script exit code (0 = every check passed) | 0; all 8 checks true; 402 `succeeded`, 1 `failed` as expected; the idle worker exited after 9.37 s |

Verdict: **confirmed**. Procrastinate works on Postgres 18, so #5 uses it and replaces the baseline's own `jobs` table (D-033) in its migration. Facts for #5:

- `max_attempts` counts **retries**, not runs: `max_attempts=2` runs a job three times ("The maximum number of attempts the job should be retried", the `RetryStrategy` docstring).
- The backoff is `wait + linear_wait * attempts + exponential_wait ** (attempts + 1)` seconds (`RetryStrategy.get_retry_decision` in 3.12.0). `exponential_wait=2` gives 2 s, 4 s, 8 s and so on.
- A worker with `wait=False` returns as soon as no job is due **now**. A retry scheduled for later is still `todo`. My first idle watchdog, which only looked at when a job last started, stopped the worker 3 s before the second retry was due. An exit-when-idle worker must check for `todo` jobs, including future ones, before it exits. A retry due later than `WORKER_EXIT_WHEN_IDLE_SECONDS` needs a wake: the worker can stay up until it is due, or the `/internal/cron` call can wake it. #5 picks one.
- On Neon, LISTEN/NOTIFY does not work through the pooled connection string: Neon's pooler is PgBouncer in transaction mode, and its page lists `LISTEN` / `NOTIFY` as not supported on pooled connections ([Neon connection pooling](https://neon.com/docs/connect/connection-pooling)). The worker must connect with the unpooled URL (`DATABASE_URL_UNPOOLED`), or turn off `listen_notify` and poll. The API only enqueues and can use either URL.

## 6. Pages Function cookies

Checked by #57.

## 7. Branch protection on a private repository under GitHub Free

Checked on 2026-12-03. Gemmon/Watify is owned by a user account, not an organisation, and is private (`gh api repos/Gemmon/Watify` → `"owner_type": "User", "private": true`).

| Check | Result |
|---|---|
| `gh api repos/Gemmon/Watify/rulesets` | HTTP 403 "Upgrade to GitHub Pro or make this repository public to enable this feature." |
| `gh api repos/Gemmon/Watify/rules/branches/main` | HTTP 403, same message |
| `gh api repos/Gemmon/Watify/branches/main` | `"protected": false`, `required_status_checks.enforcement_level: "off"` |
| `gh api repos/Gemmon/Watify/branches/main/protection` | HTTP 403 "Resource not accessible by personal access token": the fine-grained token in use has no Administration permission, so this call says nothing about the plan |
| [GitHub's plans](https://docs.github.com/en/get-started/learning-about-github/githubs-plans) | "Protected branches", "Required pull request reviewers" and "Code owners" appear only under GitHub Pro's "Advanced tools and insights in private repositories", not under GitHub Free |

Verdict: **refuted.** Neither rulesets nor protected branches, and so no required `ci-gate` check, are available while the repository is private under GitHub Free. A red `ci-gate` does not block a merge. Deploys still run only after a green CI run on `main` (D-031). The decision is [D-032](../adr/0032-no-branch-protection-on-free.md).

## 8. Actions minutes per run

**Budget.** GitHub Free includes $12 of Actions compute a month for private repositories ([GitHub's plans](https://docs.github.com/en/get-started/learning-about-github/githubs-plans)). At $0.006 a minute for a standard 2-core Linux runner, that is about 2,000 minutes. GitHub "rounds the minutes and partial minutes each job uses up to the nearest whole minute" ([Actions runner pricing](https://docs.github.com/en/billing/reference/actions-runner-pricing)).

**Method.** Every run so far (9 runs, 2026-12-03), from `gh api repos/Gemmon/Watify/actions/runs` and `.../runs/{id}/jobs`. A job's duration is `completed_at - started_at`, and the billed minutes are each job rounded up and summed. The run `timing` endpoint reports `billable.UBUNTU.total_ms: 0` for these runs, and the account billing usage endpoint answers 403 to the fine-grained token. So the numbers are derived from job times; the owner can compare them with Settings → Billing → Usage.

| Run | Trigger | Jobs that ran (seconds) | Billed minutes |
|---|---|---|---|
| CI, `skeleton_development` | push, all parts | changes 5, backend 46, images 74, web 33, ci-gate 5 | 6 |
| CI, `skeleton_development` | push, all parts | changes 8, backend 53, images 35, web 25, ci-gate 4 | 5 |
| CI, `main` | push (all jobs run on main) | changes 5, backend 44, images 84, web 25, ci-gate 3 | 6 |
| CI, `hotfix` | push, web only | changes 7, web 34, ci-gate 3 | 3 |
| CI, `main` | push | changes 9, backend 55, images 49, web 32, ci-gate 3 | 5 |
| CI, `docs/issue-57-account-spike` | push, docs only | changes 5, ci-gate 4 | 2 |
| Deploy, `main` | after green CI | preflight 11, api 65, web 39, smoke 28 | 5 |
| Deploy, `main` (failed) | after green CI | preflight 5, api 70, web 24 | 4 |
| Deploy, `main` (failed) | manual | preflight 5, api 12, web 20 | 3 |

Per job today:

- backend (lint, pyright, OpenAPI drift, pytest): 44 to 55 s;
- images (API build, `/healthz` check, worker build): 35 to 84 s;
- web (lint, typecheck, build): 25 to 34 s;
- each of these rounds to 1 or 2 billed minutes.

`changes` and `ci-gate` take 3 to 9 s but cost 1 billed minute each, so even a docs-only push costs 2 minutes.

**Android estimate (not measured).** There is no Android job yet, and no JDK on the planning machine. #35's `./gradlew lint testDebugUnitTest assembleDebug` on a 2-core runner, with `setup-java` and the Gradle cache, is estimated at about 6 to 10 billed minutes: the upper end on a cold cache, the lower end warm. #45 replaces this with a measurement in `docs/operations/ci-minutes.md`.

**Month estimate** (my assumptions about the rate of work, not measured):

| Item | Assumption | Minutes |
|---|---|---|
| Merges to `main` | 30 a month × (CI 6 + deploy 5) | 330 |
| Branch pushes | 150 a month × 4 on average (2 to 6) | 600 |
| Android job | 40 Android-touching pushes × 8 | 320 |
| Total | | about 1,250 of 2,000 |

Verdict: **confirmed**. The jobs that exist cost 2 to 6 billed minutes per CI run and 5 per deploy, and the month estimate stays under 2,000, close to plan.md § 14's figure of about 1,200. It gets tighter as the jobs grow:

- database-backed tests;
- the worker image with the 278 MiB essentia wheel and about 25 MB of models (the `Spike 001` essentia job reports how long a cold build of that image takes);
- E2E suites.

The budget workflow (#50) and #45's measurements keep watching it. Cutting the fixed 2 minutes of `changes` plus `ci-gate` on docs-only pushes is a cheap win if the budget gets tight.

## Spike runs and throwaway code

The `Spike 001` workflow ran once, on the push of `docs/issue-3-spike` ([run 47200424134](https://github.com/Gemmon/Watify/actions/runs/47200424134): essentia job and procrastinate job, both green, each under 2 minutes, far under the 10 to 20 minute estimate). The throwaway workflow and scripts (`.github/workflows/spike-001.yml`, `spikes/essentia/`, `spikes/procrastinate/`) were deleted before merge. They stay in history at commit `cf51e67`; #57 restores `spikes/essentia/` from there (`git checkout cf51e67 -- spikes/essentia`) to measure on real Fly machines.
