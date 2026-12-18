"""The queue end to end on Postgres (#5): enqueue_and_wake, the woken worker, retries with
backoff ending `failed`, recovery of a dead worker's job, and the exit when idle."""

import asyncio
import itertools
import time
from collections import defaultdict
from collections.abc import Coroutine, Iterator
from datetime import timedelta
from pathlib import Path
from typing import Any

import httpx2 as httpx
import pytest
from alembic import command
from procrastinate import JobContext
from sqlalchemy import create_engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import BACKEND_OPTIONS, create_user, make_client, make_settings, s3_settings
from tests.database import alembic_config, needs_database, scratch_database
from watify import queue
from watify.api import create_app
from watify.storage import Storage, original_key
from watify.worker import Worker

IDLE_SECONDS = 1.0
# Retries come 1.2-1.8 s and 2.4-3.6 s after a failure: longer than IDLE_SECONDS, so
# the worker has to stay up for a retry that is scheduled but not yet due.
FAILING_BASE_SECONDS = 1.5

runs: defaultdict[str, list[float]] = defaultdict(list)


@queue.task("tests.record", retries=0)
async def record(context: JobContext, key: str) -> None:
    del context
    runs[key].append(time.monotonic())


@queue.task("tests.always_fails", retries=2, base_seconds=FAILING_BASE_SECONDS)
async def always_fails(context: JobContext, key: str) -> None:
    del context
    runs[key].append(time.monotonic())
    raise RuntimeError("this job always fails")


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


@pytest.fixture(scope="module")
def queue_database_url() -> Iterator[str]:
    """A database of its own: the worker drains every queue it finds."""
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        yield url


def start(worker: Worker) -> asyncio.Task[Any]:
    return asyncio.create_task(worker.run())


def local_worker(url: str, **settings: Any) -> Worker:
    return Worker(
        make_settings(database_url=url, **settings),
        host="127.0.0.1",
        port=0,
        poll_interval=0.2,
        idle_check_interval=0.1,
    )


async def job_states(sessions: async_sessionmaker[AsyncSession]) -> dict[str, tuple[str, int]]:
    async with sessions() as session:
        rows = await session.execute(
            text("SELECT args->>'key', status::text, attempts FROM procrastinate_jobs")
        )
        return {str(key): (str(status), int(attempts)) for key, status, attempts in rows}


async def end_to_end(url: str) -> None:
    engine = create_async_engine(url)
    sessions = async_sessionmaker(engine, expire_on_commit=False)
    try:
        # A job a dead worker left in `doing`: the new worker gives it back to the queue.
        async with sessions() as session:
            await queue.enqueue(session, "tests.record", {"key": "stalled"})
            await session.execute(text("UPDATE procrastinate_jobs SET status = 'doing'"))
            await session.commit()

        worker = local_worker(url, worker_exit_when_idle_seconds=IDLE_SECONDS)
        running = start(worker)
        await asyncio.wait_for(worker.started.wait(), 30)
        wake_url = f"http://127.0.0.1:{worker.port}"

        async with sessions(info={queue.WAKE_URL_INFO_KEY: wake_url}) as session:
            await queue.enqueue_and_wake(session, "tests.record", {"key": "rolled-back"})
            await session.rollback()

            first = await queue.enqueue_and_wake(
                session, "tests.record", {"key": "once"}, idempotency_key="once"
            )
            duplicate = await queue.enqueue_and_wake(
                session, "tests.record", {"key": "once"}, idempotency_key="once"
            )
            failing = await queue.enqueue_and_wake(session, "tests.always_fails", {"key": "fails"})
            assert await queue.wait_for_wakes() == []  # nothing is sent before the commit
            await session.commit()

        assert first is not None
        assert duplicate is None
        assert failing is not None
        assert await queue.wait_for_wakes() == [True]  # one commit, one wake, answered 202

        reason = await asyncio.wait_for(running, 60)
        exited_at = time.monotonic()

        assert reason == "idle"
        assert len(runs["once"]) == 1
        assert len(runs["stalled"]) == 1
        assert "rolled-back" not in runs
        assert await job_states(sessions) == {
            # `attempts` counts runs; the interrupted run of the dead worker counts too.
            "stalled": ("succeeded", 2),
            "once": ("succeeded", 1),
            "fails": ("failed", 3),  # two retries: three runs
        }

        attempts = runs["fails"]
        gaps = [later - earlier for earlier, later in itertools.pairwise(attempts)]
        assert len(attempts) == 3
        assert gaps[0] >= FAILING_BASE_SECONDS * 0.8 - 0.05
        assert gaps[1] > gaps[0]  # exponential: the second wait is about twice the first

        last_run = max(at for at_list in runs.values() for at in at_list)
        assert exited_at - last_run >= IDLE_SECONDS
        assert worker.accepting_wakes is False
        assert await queue.wake_worker(wake_url, retry_delays=()) is False  # it is gone
    finally:
        await engine.dispose()


@needs_database
def test_woken_worker_runs_jobs_retries_failures_and_exits_when_idle(
    queue_database_url: str,
) -> None:
    run(end_to_end(queue_database_url))


@needs_database
@pytest.mark.parametrize("when", ["startup", "later", "already missing"])
def test_worker_sweeps_due_originals_and_exits_idle(
    queue_database_url: str, tmp_path: Path, when: str
) -> None:
    storage_settings = s3_settings()
    storage = Storage(make_settings(**storage_settings))
    storage.ensure_bucket()
    engine = create_engine(queue_database_url)
    try:
        owner = create_user(engine)
        delay = timedelta(minutes=5) if when == "later" else timedelta(0)
        with engine.begin() as connection:
            track_id = connection.execute(
                text(
                    "INSERT INTO tracks (owner_id, title, status) "
                    "VALUES (:owner, 'Sweep test', 'ready') RETURNING id"
                ),
                {"owner": owner},
            ).scalar_one()
            key = original_key(str(track_id))
            connection.execute(
                text(
                    "INSERT INTO track_files (track_id, kind, storage_key, delete_after) "
                    "VALUES (:id, 'original', :key, now() + :delay)"
                ),
                {"id": track_id, "key": key, "delay": delay},
            )

        path = tmp_path / "original"
        path.write_bytes(b"original")
        if when != "already missing":
            storage.upload_file(path, key, "audio/flac")

        async def check() -> None:
            worker = local_worker(
                queue_database_url, worker_exit_when_idle_seconds=IDLE_SECONDS, **storage_settings
            )
            running = start(worker)
            try:
                await asyncio.wait_for(worker.started.wait(), 30)
                # The sweep runs in the background; the worker exits idle only after it.
                assert await asyncio.wait_for(running, 30) == "idle"
            finally:
                worker.stop()
                await asyncio.wait([running], timeout=30)

        try:
            run(check())
            with engine.connect() as connection:
                row = connection.execute(
                    text(
                        "SELECT storage_key, object_deleted_at FROM track_files "
                        "WHERE track_id = :id AND kind = 'original'"
                    ),
                    {"id": track_id},
                ).one()
            if when == "later":
                assert row.storage_key == key and row.object_deleted_at is None
                assert storage.head(key) == path.stat().st_size
            else:
                assert row.storage_key is None and row.object_deleted_at is not None
                assert storage.head(key) is None
        finally:
            storage.delete(key)
            with engine.begin() as connection:
                connection.execute(text("DELETE FROM users WHERE id = :id"), {"id": owner})
    finally:
        engine.dispose()


@needs_database
def test_wakes_are_answered_while_the_originals_sweep_runs(
    queue_database_url: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    """A slow object store must not hold up wakes, and an idle exit waits for the sweep."""
    release = asyncio.Event()
    sweeping = asyncio.Event()

    async def slow_sweep(session: AsyncSession, storage: object) -> int:
        del session, storage
        sweeping.set()
        await release.wait()
        return 0

    monkeypatch.setattr("watify.worker.delete_expired_originals", slow_sweep)

    async def check() -> None:
        worker = local_worker(queue_database_url, worker_exit_when_idle_seconds=IDLE_SECONDS)
        running = start(worker)
        try:
            await asyncio.wait_for(worker.started.wait(), 30)
            await asyncio.wait_for(sweeping.wait(), 30)
            wake_url = f"http://127.0.0.1:{worker.port}"
            assert await queue.wake_worker(wake_url, retry_delays=()) is True
            await asyncio.sleep(IDLE_SECONDS * 3)
            assert not running.done()  # idle for long enough, but the sweep still runs
            release.set()
            assert await asyncio.wait_for(running, 30) == "idle"
        finally:
            release.set()
            worker.stop()
            await asyncio.wait([running], timeout=30)

    run(check())


async def stays_on(url: str) -> None:
    worker = local_worker(url)  # WORKER_EXIT_WHEN_IDLE_SECONDS unset
    running = start(worker)
    await asyncio.wait_for(worker.started.wait(), 30)
    base = f"http://127.0.0.1:{worker.port}"
    async with httpx.AsyncClient() as client:
        assert (await client.post(f"{base}/wake")).status_code == 202
        health = (await client.get(f"{base}/healthz")).json()
    assert health["accepting_wakes"] is True

    await asyncio.sleep(IDLE_SECONDS * 3)
    assert not running.done()

    worker.stop()
    assert await asyncio.wait_for(running, 30) == "stopped"


@needs_database
def test_without_an_idle_limit_the_worker_stays_on(queue_database_url: str) -> None:
    run(stays_on(queue_database_url))


@needs_database
def test_cron_enqueues_the_periodic_jobs_once(migrated_database_url: str) -> None:
    settings = make_settings(database_url=migrated_database_url, cron_shared_secret="cron-secret")
    headers = {"X-Cron-Secret": "cron-secret"}
    kinds = [periodic.kind for periodic in queue.PERIODIC_JOBS]

    with make_client(create_app(settings)) as client:
        first = client.post("/internal/cron", headers=headers)
        second = client.post("/internal/cron", headers=headers)

    assert first.status_code == 202
    assert first.json() == {"enqueued": kinds, "already_waiting": [], "worker_woken": False}
    assert second.json() == {"enqueued": [], "already_waiting": kinds, "worker_woken": False}
