"""The job queue: Procrastinate on PostgreSQL, woken on demand (D-015, D-035).

- Tasks are registered with `@task("<kind>")`: an explicit, stable name, `pass_context`
  so the task reaches the worker's resources, and `Backoff` retries. Every task must be
  idempotent: a job can run again after a crash or a retry.
- `enqueue_and_wake(session, kind, payload)` inserts the job in the caller's transaction
  and, after that transaction commits, posts `{WORKER_WAKE_URL}/wake` (`wake_worker`).
  The wake URL comes from `session.info`, which the API's sessionmaker fills in.
- The worker process (`watify.worker`) runs the jobs; `POST /internal/cron` enqueues the
  `PERIODIC_JOBS` and wakes it.

Procrastinate's own tables and functions are installed by migration 0003; its job states
are `todo`, `doing`, `succeeded`, `failed`, `cancelled` and `aborted`.
"""

import asyncio
import datetime
import random
from collections import deque
from collections.abc import Awaitable, Callable, Mapping
from dataclasses import dataclass, field
from typing import Any, Concatenate, Final, cast

import httpx2 as httpx
import procrastinate
import structlog
from procrastinate import JobContext, RetryDecision
from procrastinate.exceptions import AlreadyEnqueued
from procrastinate.jobs import Job
from procrastinate.tasks import Task
from procrastinate.types import JSONValue
from sqlalchemy import event, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker
from sqlalchemy.orm import Session

from watify.settings import Settings

logger = structlog.stdlib.get_logger("watify.queue")

QUEUE: Final = "default"
# Below the default 0: the analysis of tracks, which can already be played (D-051, D-081).
BACKGROUND_PRIORITY: Final = -10
# Above it: the short check whether an upload has arrived, which must not wait behind a batch
# of uploads being processed (D-074).
CHECK_PRIORITY: Final = 10

# Modules that register tasks. The worker imports them before it fetches a job, and
# `enqueue` imports them before it looks a kind up.
TASK_MODULES: Final = (
    "watify.queue",
    "watify.search_index",
    "watify.tracks.jobs",
    "watify.tracks.backfill",
    "watify.engagement.jobs",
    "watify.accounts.deletion",
    "watify.accounts.suspensions",
    "watify.recs.jobs",
)

# The connector here is never opened: the API defers jobs on the caller's own
# connection, and the worker swaps in an opened connector (`App.replace_connector`).
app = procrastinate.App(connector=procrastinate.PsycopgConnector(), import_paths=TASK_MODULES)

# Session.info key holding the worker's base URL (the API's sessionmaker sets it).
WAKE_URL_INFO_KEY: Final = "watify.worker_wake_url"
_WAKE_PENDING: Final = "watify.wake_pending"

WAKE_TIMEOUT_SECONDS: Final = 2.0
# After the first try: 3 retries on 503 or a connection error (plan.md § 2).
WAKE_RETRY_DELAYS: Final = (0.5, 1.0, 2.0)

# Additional-context key under which the worker hands its resources to every task.
RESOURCES_KEY: Final = "watify"


@dataclass(frozen=True, kw_only=True)
class Backoff(procrastinate.BaseRetryStrategy):
    """Exponential backoff with jitter; the job ends `failed` after `retries` retries.

    `retries` counts retries, not runs: `retries=3` runs a job at most four times.
    Delay before retry n (n = 0, 1, ...): `min(cap, base * 2**n)`, scaled by a random
    factor in [1 - jitter, 1 + jitter]. The cap stays under the worker's stay-up horizon
    (`watify.worker.STAY_UP_FOR_JOBS_DUE_WITHIN_SECONDS`), so a worker that is about to
    exit waits for a pending retry instead of leaving it to the next cron.
    """

    retries: int = 3
    base_seconds: float = 5.0
    cap_seconds: float = 300.0
    jitter: float = 0.2

    def delay_seconds(self, attempts: int) -> float:
        delay = min(self.cap_seconds, self.base_seconds * 2**attempts)
        return delay * random.uniform(1 - self.jitter, 1 + self.jitter)

    def get_retry_decision(self, *, exception: BaseException, job: Job) -> RetryDecision | None:
        del exception
        if job.attempts >= self.retries:
            return None
        delay = datetime.timedelta(seconds=self.delay_seconds(job.attempts))
        return RetryDecision(retry_at=datetime.datetime.now(datetime.UTC) + delay)


type TaskFunction[**P, R] = Callable[Concatenate[JobContext, P], Awaitable[R]]


def task[**P, R](
    kind: str, *, retries: int = 3, base_seconds: float = 5.0, priority: int = 0
) -> Callable[[TaskFunction[P, R]], Task[Concatenate[JobContext, P], Awaitable[R], P]]:
    """Register an async task under `kind`; it receives the JobContext first.

    The worker runs one job at a time, higher `priority` first, then the oldest. Someone
    waits for an upload to become playable, so slow work nobody waits for goes below 0
    (D-081): `BACKGROUND_PRIORITY`.

    Use `resources(context)` inside it for the settings and a database session.
    """

    def register(function: TaskFunction[P, R]) -> Task[Concatenate[JobContext, P], Awaitable[R], P]:
        return app.task(
            name=kind,
            queue=QUEUE,
            pass_context=True,
            priority=priority,
            retry=Backoff(retries=retries, base_seconds=base_seconds),
        )(function)

    return register


@dataclass(frozen=True)
class WorkerResources:
    """What the worker lends to every task (`resources(context)`)."""

    settings: Settings
    sessionmaker: async_sessionmaker[AsyncSession]


def resources(context: JobContext) -> WorkerResources:
    additional = cast(dict[str, object], context.additional_context)  # pyright: ignore[reportUnknownMemberType]
    value = additional.get(RESOURCES_KEY)
    if not isinstance(value, WorkerResources):
        raise RuntimeError("Tasks run only inside the worker (python -m watify.worker).")
    return value


class UnknownJobKindError(ValueError):
    """`enqueue` was given a kind no task is registered under."""


def find_task(kind: str) -> Task[..., Any, ...]:
    app.perform_import_paths()
    tasks = cast(dict[str, Task[..., Any, ...]], app.tasks)  # pyright: ignore[reportUnknownMemberType]
    try:
        return tasks[kind]
    except KeyError:
        raise UnknownJobKindError(f"No task is registered as {kind!r}.") from None


async def enqueue(
    session: AsyncSession,
    kind: str,
    payload: Mapping[str, JSONValue] | None = None,
    *,
    idempotency_key: str | None = None,
    delay: datetime.timedelta | None = None,
) -> int | None:
    """Insert a `kind` job with `payload` as its arguments, in the session's transaction.

    The job becomes visible to the worker when the caller commits; a rollback removes it.
    With a `delay` it runs no sooner than that from now; a worker that stops when idle stays
    up for it only within `watify.worker.STAY_UP_FOR_JOBS_DUE_WITHIN_SECONDS`.
    With an `idempotency_key`, a second job of the same kind and key is not added while
    the first one still waits (`todo`): the call returns None instead of the job id.
    """
    deferrer_task = find_task(kind)
    queueing_lock = f"{kind}:{idempotency_key}" if idempotency_key is not None else None
    try:
        # A savepoint: a duplicate key must not abort the caller's transaction. The
        # session emits SAVEPOINT only once a connection is asked for inside the block.
        async with session.begin_nested():
            connection = await session.connection()
            raw = await connection.get_raw_connection()
            deferrer = deferrer_task.configure(
                connection=raw.driver_connection,
                queueing_lock=queueing_lock,
                schedule_at=datetime.datetime.now(datetime.UTC) + delay if delay else None,
            )
            return await deferrer.defer_async(**dict(payload or {}))
    except AlreadyEnqueued:
        logger.info("job already waiting", kind=kind, idempotency_key=idempotency_key)
        return None


async def enqueue_and_wake(
    session: AsyncSession,
    kind: str,
    payload: Mapping[str, JSONValue] | None = None,
    *,
    idempotency_key: str | None = None,
    delay: datetime.timedelta | None = None,
) -> int | None:
    """`enqueue`, then wake the worker once the session's transaction commits.

    The wake goes to `session.info[WAKE_URL_INFO_KEY]` (set from WORKER_WAKE_URL by the
    API); without it no wake is sent. One commit sends one wake, however many jobs it
    added. The wake runs in the background, so the request does not wait for it; tests
    await it with `wait_for_wakes()`.
    """
    job_id = await enqueue(session, kind, payload, idempotency_key=idempotency_key, delay=delay)
    wake_url = session.info.get(WAKE_URL_INFO_KEY)
    if isinstance(wake_url, str) and wake_url:
        _wake_after_commit(session.sync_session, wake_url)
    return job_id


_wakes: set[asyncio.Task[bool]] = set()
# Outcomes for `wait_for_wakes`; bounded, since nothing reads them in production.
_finished_wakes: deque[bool] = deque(maxlen=64)


def _wake_after_commit(session: Session, wake_url: str) -> None:
    """Wake the worker at the next commit of the session's outermost transaction."""
    session.info[_WAKE_PENDING] = wake_url
    if not event.contains(session, "after_commit", _after_commit):
        event.listen(session, "after_commit", _after_commit)
        event.listen(session, "after_rollback", _after_rollback)


def _after_commit(session: Session) -> None:
    # Releasing a savepoint (enqueue's own) also counts as a commit: wait for the root.
    if session.in_nested_transaction():
        return
    wake_url = session.info.pop(_WAKE_PENDING, None)
    if isinstance(wake_url, str):
        wake = asyncio.get_running_loop().create_task(wake_worker(wake_url))
        _wakes.add(wake)
        wake.add_done_callback(_wake_done)


def _after_rollback(session: Session) -> None:
    # The jobs of a rolled-back transaction are gone, so is the reason to wake.
    if not session.in_nested_transaction():
        session.info.pop(_WAKE_PENDING, None)


def _wake_done(wake: asyncio.Task[bool]) -> None:
    _wakes.discard(wake)
    if not wake.cancelled() and wake.exception() is None:
        _finished_wakes.append(wake.result())


async def wait_for_wakes() -> list[bool]:
    """Wait for the background wakes; return the outcome of each since the last call."""
    while _wakes:
        await asyncio.gather(*_wakes, return_exceptions=True)
    outcomes = list(_finished_wakes)
    _finished_wakes.clear()
    return outcomes


async def wake_worker(
    base_url: str,
    *,
    retry_delays: tuple[float, ...] = WAKE_RETRY_DELAYS,
    transport: httpx.AsyncBaseTransport | None = None,
) -> bool:
    """POST `{base_url}/wake`; True once the worker answers 202.

    A 503 (the worker is shutting down) or a connection error is retried after each of
    `retry_delays`; on Fly the retry reaches a freshly autostarted machine. Any other
    answer, or running out of retries, returns False: the job then waits in the queue
    for the next wake or cron, nothing is lost.
    """
    url = base_url.rstrip("/") + "/wake"
    outcome = "not tried"
    async with httpx.AsyncClient(timeout=WAKE_TIMEOUT_SECONDS, transport=transport) as client:
        for delay in (0.0, *retry_delays):
            if delay:
                await asyncio.sleep(delay)
            try:
                response = await client.post(url)
            except httpx.TransportError as exc:
                outcome = type(exc).__name__
                continue
            if response.status_code == 202:
                return True
            outcome = str(response.status_code)
            if response.status_code != 503:
                break
    logger.warning("worker wake failed; the job waits for the next wake", outcome=outcome)
    return False


@dataclass(frozen=True)
class PeriodicJob:
    """A cron job, optionally due only once per UTC day after a successful run."""

    kind: str
    payload: Mapping[str, JSONValue] = field(default_factory=dict[str, JSONValue])
    daily: bool = False


FINISHED_JOBS_KEPT_HOURS: Final = 7 * 24


@task("queue.prune_finished_jobs")
async def prune_finished_jobs(context: JobContext) -> None:
    """Delete succeeded, cancelled and aborted jobs older than a week (Neon's 0.5 GB).

    `failed` jobs stay until an admin retries or deletes them.
    """
    await context.app.job_manager.delete_old_jobs(
        nb_hours=FINISHED_JOBS_KEPT_HOURS, include_cancelled=True, include_aborted=True
    )


PERIODIC_JOBS: Final = (
    PeriodicJob("queue.prune_finished_jobs"),
    # Uploads that arrived while nobody was looking are finished (D-074); then drafts older
    # than 24 hours go, with their objects (#9).
    PeriodicJob("tracks.delete_stale_drafts"),
    # Tracks left `uploaded` without a job, and a backstop for expired originals (D-090).
    PeriodicJob("tracks.requeue_uploaded"),
    PeriodicJob("tracks.delete_expired_originals"),
    # Ready tracks whose analysis job was lost (D-051).
    PeriodicJob("tracks.requeue_unanalysed"),
    # Close orphaned listen starts, roll up events older than 180 days, refresh stats (#18).
    PeriodicJob("listens.nightly"),
    # Deleted accounts whose deletion job was lost or failed (#16).
    PeriodicJob("accounts.requeue_deletions"),
    PeriodicJob("accounts.lift_suspensions", daily=True),
    # Evidence of deleted accounts, once its reports are resolved or after 90 days (#16).
    PeriodicJob("accounts.purge_evidence"),
    # Tracks their owners deleted while a report was open, once it is closed or after 90 days
    # (#122).
    PeriodicJob("tracks.purge_deleted"),
    # Recompute every taste vector, delete impressions older than 180 days (#25).
    PeriodicJob("recs.nightly"),
)


async def enqueue_periodic_jobs(session: AsyncSession) -> tuple[list[str], list[str]]:
    """Enqueue every `PERIODIC_JOBS` entry; returns (enqueued kinds, kinds already waiting)."""
    enqueued: list[str] = []
    waiting: list[str] = []
    for periodic in PERIODIC_JOBS:
        if periodic.daily:
            done = await session.scalar(
                text(
                    "SELECT EXISTS (SELECT 1 FROM procrastinate_jobs j "
                    "JOIN procrastinate_events e ON e.job_id = j.id "
                    "WHERE j.task_name = :kind AND e.type = 'succeeded' "
                    "AND e.at >= date_trunc('day', now(), 'UTC'))"
                ),
                {"kind": periodic.kind},
            )
            if done:
                continue
        job_id = await enqueue(session, periodic.kind, periodic.payload, idempotency_key="cron")
        (enqueued if job_id is not None else waiting).append(periodic.kind)
    return enqueued, waiting


def libpq_url(url: str) -> str:
    """psycopg's own connection string: the SQLAlchemy `+psycopg` driver tag removed."""
    return url.replace("postgresql+psycopg://", "postgresql://", 1)
