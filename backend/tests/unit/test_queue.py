"""The job queue and the worker without a database (#5): retries, wakes, the exit decision."""

import asyncio
import datetime
from collections.abc import Coroutine
from importlib import resources
from typing import Any

import httpx2 as httpx
import pytest
from fastapi.testclient import TestClient
from procrastinate.jobs import Job

from tests.conftest import BACKEND_OPTIONS, make_client, make_settings
from watify import queue
from watify.api import create_app
from watify.worker import Worker


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


def job(attempts: int) -> Job:
    return Job(
        id=1,
        queue="default",
        lock=None,
        queueing_lock=None,
        task_name="tests.any",
        attempts=attempts,
        task_kwargs={},
    )


def test_backoff_retries_counts_retries_then_gives_up() -> None:
    backoff = queue.Backoff(retries=2, base_seconds=10, jitter=0)
    before = datetime.datetime.now(datetime.UTC)

    decisions = [backoff.get_retry_decision(exception=RuntimeError(), job=job(n)) for n in range(3)]

    # attempts 0 and 1 are retried (three runs in all), attempts 2 ends `failed`.
    assert decisions[2] is None
    waits = [
        (decision.retry_at - before).total_seconds()
        for decision in decisions[:2]
        if decision is not None and decision.retry_at is not None
    ]
    assert waits == pytest.approx([10, 20], abs=1)


def test_backoff_doubles_with_bounded_jitter_and_a_cap() -> None:
    backoff = queue.Backoff(base_seconds=5, cap_seconds=300, jitter=0.2)

    for attempts, expected in ((0, 5), (1, 10), (2, 20), (10, 300)):
        delays = [backoff.delay_seconds(attempts) for _ in range(200)]
        assert expected * 0.8 <= min(delays) <= max(delays) <= expected * 1.2
        assert max(delays) > min(delays)  # jittered


def wake(base_url: str, transport: httpx.MockTransport) -> bool:
    """`wake_worker` with its three retries but no waiting between them."""
    return run(queue.wake_worker(base_url, retry_delays=(0.0, 0.0, 0.0), transport=transport))


type Answer = int | type[httpx.TransportError]


def replay(statuses: list[Answer]) -> tuple[httpx.MockTransport, list[str]]:
    calls: list[str] = []
    answers = iter(statuses)

    def handler(request: httpx.Request) -> httpx.Response:
        calls.append(f"{request.method} {request.url}")
        answer = next(answers)
        if isinstance(answer, int):
            return httpx.Response(answer)
        raise answer("worker unreachable", request=request)

    return httpx.MockTransport(handler), calls


def test_wake_retries_503_and_connection_errors_until_202() -> None:
    transport, calls = replay([503, httpx.ConnectError, 503, 202])

    woken = wake("http://worker:8080/", transport)

    assert woken is True
    assert calls == ["POST http://worker:8080/wake"] * 4


def test_wake_gives_up_after_three_retries() -> None:
    transport, calls = replay([httpx.ConnectError, 503, httpx.ConnectTimeout, 503, 202])

    assert wake("http://worker", transport) is False
    assert len(calls) == 4  # the first try and three retries


def test_wake_does_not_retry_other_answers() -> None:
    transport, calls = replay([500, 202])

    assert wake("http://worker", transport) is False
    assert len(calls) == 1


def test_enqueue_refuses_an_unknown_kind() -> None:
    with pytest.raises(queue.UnknownJobKindError):
        queue.find_task("no.such.kind")


def test_the_reindex_tasks_are_registered() -> None:
    for kind in ("search.reindex_owner_tracks", "search.reindex_all_tracks"):
        assert queue.find_task(kind).queue == queue.QUEUE
    for periodic in queue.PERIODIC_JOBS:
        assert queue.find_task(periodic.kind).name == periodic.kind


def test_wake_answers_202_until_the_worker_decides_to_exit() -> None:
    worker = Worker(make_settings(worker_exit_when_idle_seconds=60))
    with TestClient(worker.http) as client:
        assert client.post("/wake").status_code == 202
        assert client.get("/healthz").json()["accepting_wakes"] is True

        worker.accepting_wakes = False

        assert client.post("/wake").status_code == 503
        assert client.get("/healthz").json()["accepting_wakes"] is False


def idle_worker(
    pending_answers: list[bool], *, in_flight_during_check: int = 0
) -> tuple[Worker, list[bool]]:
    """A worker idle for longer than its limit whose queue checks answer `pending_answers`.

    Also returns, per queue check, whether /wake was still accepted during it.
    """
    worker = Worker(make_settings(worker_exit_when_idle_seconds=1))
    worker.last_activity -= 5
    answers = iter(pending_answers)
    accepting_at_check: list[bool] = []

    async def has_pending_jobs() -> bool:
        accepting_at_check.append(worker.accepting_wakes)
        if len(accepting_at_check) == 2:
            worker.in_flight = in_flight_during_check
        return next(answers)

    worker._has_pending_jobs = has_pending_jobs  # pyright: ignore[reportPrivateUsage]
    return worker, accepting_at_check


def test_idle_worker_rechecks_the_queue_with_wakes_refused_then_exits() -> None:
    worker, accepting_at_check = idle_worker([False, False])

    assert run(worker._should_exit()) is True  # pyright: ignore[reportPrivateUsage]
    # The second check ran while /wake answered 503, and the worker stays closed.
    assert accepting_at_check == [True, False]
    assert worker.accepting_wakes is False


def test_a_job_arriving_during_the_recheck_keeps_the_worker_up() -> None:
    worker, _ = idle_worker([False, True])

    assert run(worker._should_exit()) is False  # pyright: ignore[reportPrivateUsage]
    assert worker.accepting_wakes is True


def test_a_job_started_during_the_recheck_keeps_the_worker_up() -> None:
    worker, _ = idle_worker([False, False], in_flight_during_check=1)

    assert run(worker._should_exit()) is False  # pyright: ignore[reportPrivateUsage]
    assert worker.accepting_wakes is True


def test_pending_jobs_keep_an_idle_worker_up_without_closing_wakes() -> None:
    worker, accepting_at_check = idle_worker([True])

    assert run(worker._should_exit()) is False  # pyright: ignore[reportPrivateUsage]
    assert accepting_at_check == [True]
    assert worker.accepting_wakes is True


def test_without_an_idle_limit_the_worker_never_decides_to_exit() -> None:
    worker = Worker(make_settings())
    worker.last_activity -= 10**6

    assert run(worker._should_exit()) is False  # pyright: ignore[reportPrivateUsage]


def test_the_worker_queue_connection_prefers_the_unpooled_url() -> None:
    pooled = "postgresql://u:p@ep-pooler.example/db"
    direct = "postgresql://u:p@ep-direct.example/db"

    with_both = make_settings(database_url=pooled, database_url_unpooled=direct)
    only_pooled = make_settings(database_url=pooled, database_url_unpooled="")

    assert queue.libpq_url(with_both.worker_database_url.get_secret_value()) == direct
    assert queue.libpq_url(only_pooled.worker_database_url.get_secret_value()) == pooled


def test_empty_queue_variables_mean_unset() -> None:
    settings = make_settings(
        worker_wake_url="", worker_exit_when_idle_seconds="", cron_shared_secret=""
    )

    assert settings.worker_wake_url is None
    assert settings.worker_exit_when_idle_seconds is None
    assert settings.cron_shared_secret is None


def test_the_vendored_schema_is_the_installed_procrastinates() -> None:
    """Upgrading Procrastinate needs a migration that runs its new SQL migration files."""
    installed = resources.files("procrastinate.sql").joinpath("schema.sql").read_text("utf-8")
    vendored = (
        resources.files("watify.migrations")
        .joinpath("sql", "procrastinate-3.12.0.sql")
        .read_text("utf-8")
    )

    assert vendored.replace("\r\n", "\n").endswith(installed.replace("\r\n", "\n")), (
        "The installed Procrastinate ships another schema: add a migration that runs its new "
        "files from procrastinate/sql/migrations/, then update the vendored copy and its name."
    )


@pytest.mark.parametrize("secret", [None, "wrong"])
def test_cron_needs_the_shared_secret(secret: str | None) -> None:
    app_settings = make_settings(cron_shared_secret="right")
    headers = {"X-Cron-Secret": secret} if secret else {}
    with make_client(create_app(app_settings), raise_server_exceptions=False) as client:
        response = client.post("/internal/cron", headers=headers)

    assert response.status_code == 401
    assert response.headers["content-type"] == "application/problem+json"


def test_cron_is_refused_when_no_secret_is_configured() -> None:
    with make_client(create_app(make_settings()), raise_server_exceptions=False) as client:
        response = client.post("/internal/cron", headers={"X-Cron-Secret": ""})

    assert response.status_code == 401


def test_worker_imports_every_task_module_in_a_fresh_interpreter() -> None:
    """The worker imports TASK_MODULES first thing; an import cycle there stops it (#31)."""
    import subprocess
    import sys

    code = "from watify import queue; queue.app.perform_import_paths()"
    result = subprocess.run(
        [sys.executable, "-c", code], capture_output=True, text=True, check=False, timeout=60
    )
    assert result.returncode == 0, result.stderr
