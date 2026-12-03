"""Throwaway: spike #3, assumption 5 (docs/spikes/001-free-tier.md). Delete after the write-up.

Checks Procrastinate the way the Watify worker would use it (plan.md section 2, D-015):
schema on Postgres 18, enqueue cost, retry with exponential backoff, a job that ends `failed`,
two workers never running the same job, LISTEN/NOTIFY pick-up latency, and a worker that
drains the queue and exits once idle.

    SPIKE_DATABASE_URL=postgresql://... python spike.py   # real Postgres (CI service container)
    python spike.py                                       # procrastinate's in-memory connector

Prints a JSON report and exits 1 if any check fails.
"""

import asyncio
import collections
import json
import logging
import os
import sys
import time

import procrastinate
from procrastinate import App, RetryStrategy
from procrastinate.testing import InMemoryConnector

URL = os.environ.get("SPIKE_DATABASE_URL")
IDLE_EXIT_S = 3.0
connector = procrastinate.PsycopgConnector(conninfo=URL) if URL else InMemoryConnector()
app = App(connector=connector)
logging.getLogger("procrastinate").setLevel(logging.CRITICAL)  # failing jobs are expected here

runs: collections.Counter[str] = collections.Counter()
attempt_times: dict[str, list[float]] = collections.defaultdict(list)
last_activity = time.monotonic()
T0 = time.monotonic()


def touch(key: str) -> None:
    global last_activity
    last_activity = time.monotonic()
    runs[key] += 1
    attempt_times[key].append(round(last_activity - T0, 2))


@app.task(queue="spike")
async def ok(i: int) -> None:
    touch(f"ok-{i}")
    await asyncio.sleep(0.01)


@app.task(queue="spike", retry=RetryStrategy(max_attempts=4, exponential_wait=2))
async def flaky(key: str) -> None:
    touch(key)
    if runs[key] < 3:
        raise RuntimeError(f"flaky attempt {runs[key]}")


# max_attempts counts retries: this job runs 1 + 2 times, then ends `failed`.
@app.task(queue="spike", retry=RetryStrategy(max_attempts=2, wait=1))
async def always_fails(key: str) -> None:
    touch(key)
    raise RuntimeError("always fails")


async def todo_count() -> int:
    return len(list(await app.job_manager.list_jobs_async(queue="spike", status="todo")))


async def worker_until_idle(idle_s: float, **opts) -> float:
    """Run a waiting worker; stop it once no job has started for idle_s seconds and no job is
    left in `todo` (a retry scheduled in the future counts as work). Returns seconds run."""
    start = time.monotonic()
    task = asyncio.create_task(app.run_worker_async(queues=["spike"], install_signal_handlers=False, **opts))
    while not task.done():
        await asyncio.sleep(0.1)
        if time.monotonic() - max(last_activity, start) >= idle_s and await todo_count() == 0:
            break
    task.cancel()  # procrastinate turns cancellation into a graceful stop
    try:
        await task
    except asyncio.CancelledError:
        pass
    return round(time.monotonic() - start, 2)


async def statuses() -> dict[str, int]:
    jobs = await app.job_manager.list_jobs_async(queue="spike")
    return dict(collections.Counter(j.status for j in jobs))


async def main() -> int:
    report: dict[str, object] = {"procrastinate": procrastinate.__version__, "backend": "postgres" if URL else "memory"}
    checks: dict[str, bool] = {}
    async with app.open_async():
        if URL:
            rows = await connector.execute_query_all_async("SELECT current_setting('server_version') AS v")
            report["server_version"] = rows[0]["v"]
            t = time.monotonic()
            await app.schema_manager.apply_schema_async()
            report["apply_schema_s"] = round(time.monotonic() - t, 2)

        # 1. enqueue cost, then drain with wait=False: the worker must return on its own
        n = 200
        t = time.monotonic()
        for i in range(n):
            await ok.defer_async(i=i)
        report["enqueue_ms_per_job"] = round((time.monotonic() - t) / n * 1000, 2)
        t = time.monotonic()
        await asyncio.wait_for(
            app.run_worker_async(queues=["spike"], wait=False, install_signal_handlers=False), timeout=120
        )
        report["drain_200_jobs_wait_false_s"] = round(time.monotonic() - t, 2)
        checks["wait_false_worker_exits_when_queue_empty"] = True  # wait_for did not time out
        checks["all_200_ran_once"] = all(runs[f"ok-{i}"] == 1 for i in range(n))

        # 2. two concurrent workers never run the same job (FOR UPDATE SKIP LOCKED inside procrastinate)
        for i in range(n, 2 * n):
            await ok.defer_async(i=i)
        await asyncio.gather(
            *(
                app.run_worker_async(queues=["spike"], wait=False, install_signal_handlers=False, name=f"w{k}")
                for k in range(2)
            )
        )
        checks["two_workers_no_double_run"] = all(runs[f"ok-{i}"] == 1 for i in range(n, 2 * n))

        # 3. retries with backoff, a job ending failed, and exit after IDLE_EXIT_S idle seconds
        await flaky.defer_async(key="flaky")
        await always_fails.defer_async(key="always")
        ran_s = await worker_until_idle(IDLE_EXIT_S, fetch_job_polling_interval=0.5)
        gaps = [round(b - a, 2) for a, b in zip(attempt_times["flaky"], attempt_times["flaky"][1:], strict=False)]
        report["flaky_attempt_gaps_s"] = gaps
        report["always_fails_attempts"] = runs["always"]
        report["idle_worker_ran_s"] = ran_s
        checks["flaky_succeeds_on_third_attempt"] = runs["flaky"] == 3
        checks["backoff_grows"] = len(gaps) == 2 and gaps[1] > gaps[0]
        checks["always_fails_stops_after_max_attempts"] = runs["always"] == 3

        # 4. LISTEN/NOTIFY: a job deferred while a waiting worker idles starts well before the 5 s poll
        if URL:
            started = time.monotonic()
            waiter = asyncio.create_task(worker_until_idle(1.5))
            await asyncio.sleep(1.0)
            t = time.monotonic()
            await ok.defer_async(i=-1)
            while runs["ok--1"] == 0 and time.monotonic() - t < 10:
                await asyncio.sleep(0.01)
            report["notify_pickup_ms"] = round((time.monotonic() - t) * 1000)
            await waiter
            report["notify_worker_ran_s"] = round(time.monotonic() - started, 2)
            checks["notify_pickup_under_1s"] = report["notify_pickup_ms"] < 1000

        report["final_statuses"] = await statuses()
        checks["final_statuses_as_expected"] = report["final_statuses"].get("failed") == 1 and report[
            "final_statuses"
        ].get("succeeded") == (2 * n + 1 + (1 if URL else 0))
    report["checks"] = checks
    print(json.dumps(report, indent=2))
    return 0 if all(checks.values()) else 1


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
