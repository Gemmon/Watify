"""The job worker: `python -m watify.worker` (plan.md § 2, D-015, D-035).

One process runs two things on one event loop:

- a Procrastinate worker that drains the queue. It connects with DATABASE_URL_UNPOOLED
  (else DATABASE_URL), because LISTEN/NOTIFY, which starts a new job within
  milliseconds, does not work through Neon's pooler; it also polls every few seconds.
- a tiny HTTP server on WORKER_PORT: `POST /wake` (202, or 503 while shutting down) and
  `GET /healthz`. On Fly a request to a stopped machine starts it (autostart).

With WORKER_EXIT_WHEN_IDLE_SECONDS set, the process exits once no job has run and no
wake has arrived for that long, and nothing is waiting: no `todo` job due within
`STAY_UP_FOR_JOBS_DUE_WITHIN_SECONDS` (a retry scheduled for later counts, spike 001
§ 5) and no `doing` job of another worker. To close the race with a job enqueued at
that moment, it first stops accepting wakes (`/wake` answers 503, so the API retries
and Fly starts a fresh machine), checks the queue once more and exits only if it is
still empty. Unset, the worker stays on (the VPS).
Expired originals are swept once per start, in the background after the wake server is
up, so wakes and jobs never wait for it; the worker does not exit idle while the sweep
runs, and the daily `tracks.delete_expired_originals` is the backstop (D-088).

Jobs of a worker that died (no heartbeat for `STALLED_WORKER_SECONDS`) go back to
`todo` at start and every `STALLED_WORKER_SECONDS` after.
"""

import asyncio
import contextlib
import signal
import sys
import time
from collections.abc import Awaitable, Callable, Generator
from typing import Any, Final, Literal

import procrastinate
import structlog
import uvicorn
from fastapi import FastAPI, Response
from procrastinate import JobContext
from pydantic import BaseModel
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from watify import queue
from watify.db import create_engine
from watify.logs import configure_logging
from watify.sentry import init_sentry
from watify.settings import Settings, get_settings
from watify.storage import Storage
from watify.tracks.jobs import delete_expired_originals

logger = structlog.stdlib.get_logger("watify.worker")

# A todo job due within this horizon keeps an idle worker up; later jobs wait for the
# next wake or cron. Above `queue.Backoff`'s cap, so retries never wait for the cron.
STAY_UP_FOR_JOBS_DUE_WITHIN_SECONDS: Final = 600.0
# Procrastinate's heartbeat is every 10 s; a worker silent for this long is dead.
STALLED_WORKER_SECONDS: Final = 30.0
POLL_INTERVAL_SECONDS: Final = 5.0

_PENDING_JOBS: Final = """
SELECT
  (SELECT count(*) FROM procrastinate_jobs
    WHERE status = 'todo'
      AND (scheduled_at IS NULL
           OR scheduled_at <= now() + make_interval(secs => %(horizon)s))) AS todo,
  (SELECT count(*) FROM procrastinate_jobs WHERE status = 'doing') AS doing
"""

type ExitReason = Literal["idle", "stopped", "failed"]


class WorkerHealth(BaseModel):
    status: Literal["ok"] = "ok"
    release: str
    accepting_wakes: bool


class _Server(uvicorn.Server):
    """uvicorn without its own signal handlers: `main` stops the whole worker instead."""

    @contextlib.contextmanager
    def capture_signals(self) -> Generator[None]:
        yield


class Worker:
    def __init__(
        self,
        settings: Settings,
        *,
        host: str = "0.0.0.0",  # reached only over Fly's private network (Flycast)
        port: int | None = None,
        poll_interval: float = POLL_INTERVAL_SECONDS,
        idle_check_interval: float = 1.0,
    ) -> None:
        self.settings = settings
        self.host = host
        self.port = settings.worker_port if port is None else port
        self.poll_interval = poll_interval
        self.idle_check_interval = idle_check_interval
        self.accepting_wakes = True
        self.in_flight = 0
        self._sweep: asyncio.Task[None] | None = None
        self.last_activity = time.monotonic()
        self.started = asyncio.Event()
        self._stop = asyncio.Event()
        self.http = self._http_app()

    # --- HTTP -------------------------------------------------------------------------

    def _http_app(self) -> FastAPI:
        http = FastAPI(title="Watify worker", openapi_url=None, docs_url=None, redoc_url=None)

        @http.post("/wake", status_code=202)
        async def wake() -> Response:  # pyright: ignore[reportUnusedFunction]
            return Response(status_code=202 if self.wake() else 503)

        @http.get("/healthz")
        async def healthz() -> WorkerHealth:  # pyright: ignore[reportUnusedFunction]
            return WorkerHealth(
                release=self.settings.release_sha, accepting_wakes=self.accepting_wakes
            )

        return http

    def wake(self) -> bool:
        """Handle `POST /wake`: False (503) once the worker has decided to exit.

        New jobs are picked up by LISTEN/NOTIFY or the poll; the wake keeps an idle
        worker up for another WORKER_EXIT_WHEN_IDLE_SECONDS, and on Fly the request
        itself is what starts a stopped machine.
        """
        if not self.accepting_wakes:
            return False
        self.last_activity = time.monotonic()
        return True

    def stop(self) -> None:
        """Stop gracefully: running jobs finish first (SIGTERM, SIGINT)."""
        self._stop.set()

    # --- Lifecycle ----------------------------------------------------------------------

    async def run(self) -> ExitReason:
        settings = self.settings
        connector = procrastinate.PsycopgConnector(
            conninfo=queue.libpq_url(settings.worker_database_url.get_secret_value()),
            min_size=1,
            max_size=4,
        )
        engine = create_engine(settings)
        resources = queue.WorkerResources(
            settings=settings,
            sessionmaker=async_sessionmaker[AsyncSession](engine, expire_on_commit=False),
        )
        server = _Server(
            uvicorn.Config(
                self.http,
                host=self.host,
                port=self.port,
                log_config=None,
                access_log=False,
                lifespan="off",
            )
        )
        reason: ExitReason = "failed"
        try:
            with queue.app.replace_connector(connector):
                async with queue.app.open_async():
                    await self._recover_stalled_jobs()
                    jobs = asyncio.create_task(
                        queue.app.run_worker_async(
                            name="watify-worker",
                            concurrency=1,
                            listen_notify=True,
                            fetch_job_polling_interval=self.poll_interval,
                            install_signal_handlers=False,
                            stalled_worker_timeout=STALLED_WORKER_SECONDS,
                            worker_middleware=[self._track],
                            additional_context={queue.RESOURCES_KEY: resources},
                        ),
                        name="procrastinate worker",
                    )
                    http = asyncio.create_task(server.serve(), name="wake server")
                    try:
                        await self._until_serving(server, http)
                        self._sweep = asyncio.create_task(
                            self._sweep_originals(resources.sessionmaker), name="originals sweep"
                        )
                        reason = await self._watch(jobs)
                    finally:
                        self.accepting_wakes = False
                        server.should_exit = True
                        jobs.cancel()  # Procrastinate turns this into a graceful stop
                        # A sweep cut short is safe: each batch commits after its deletes,
                        # and deleting an object that is already gone succeeds.
                        if self._sweep is not None:
                            self._sweep.cancel()
                        sweep = [self._sweep] if self._sweep is not None else []
                        await asyncio.gather(jobs, http, *sweep, return_exceptions=True)
        finally:
            await engine.dispose()
        logger.info("worker exited", reason=reason)
        return reason

    async def _until_serving(self, server: uvicorn.Server, http: asyncio.Task[None]) -> None:
        while not server.started:
            if http.done():
                raise RuntimeError(f"The wake server did not start on port {self.port}.")
            await asyncio.sleep(0.02)
        sockets = [sock for listener in server.servers for sock in listener.sockets]
        if sockets:
            self.port = int(sockets[0].getsockname()[1])
        self.last_activity = time.monotonic()
        self.started.set()
        logger.info(
            "worker started",
            port=self.port,
            exit_when_idle_seconds=self.settings.worker_exit_when_idle_seconds,
        )

    async def _watch(self, jobs: asyncio.Task[None]) -> ExitReason:
        next_recovery = time.monotonic() + STALLED_WORKER_SECONDS
        while True:
            with contextlib.suppress(TimeoutError):
                await asyncio.wait_for(self._stop.wait(), self.idle_check_interval)
            if self._stop.is_set():
                return "stopped"
            if jobs.done():
                logger.error("the queue worker stopped", error=repr(_exception_of(jobs)))
                return "failed"
            if time.monotonic() >= next_recovery:
                await self._recover_stalled_jobs()
                next_recovery = time.monotonic() + STALLED_WORKER_SECONDS
            if await self._should_exit():
                return "idle"

    async def _should_exit(self) -> bool:
        limit = self.settings.worker_exit_when_idle_seconds
        if limit is None or self.in_flight or time.monotonic() - self.last_activity < limit:
            return False
        if self._sweep is not None and not self._sweep.done():
            return False  # the originals sweep is work too; it ends by itself
        if await self._has_pending_jobs():
            return False
        # From here on /wake answers 503: a job committed after the check below is
        # announced by a wake that fails, and the API's retry starts a fresh worker.
        self.accepting_wakes = False
        pending = await self._has_pending_jobs()
        if not pending and not self.in_flight:  # in_flight read after the check
            return True
        self.accepting_wakes = True
        self.last_activity = time.monotonic()
        return False

    async def _has_pending_jobs(self) -> bool:
        row = await queue.app.connector.execute_query_one_async(
            _PENDING_JOBS, horizon=STAY_UP_FOR_JOBS_DUE_WITHIN_SECONDS
        )
        # `doing` jobs other than ours belong to a worker that runs or has died; the
        # stalled-job recovery turns the latter back into `todo`.
        return int(row["todo"]) > 0 or int(row["doing"]) > self.in_flight

    async def _sweep_originals(self, sessions: async_sessionmaker[AsyncSession]) -> None:
        try:
            async with sessions() as session:
                await delete_expired_originals(session, Storage(self.settings))
        except Exception:
            logger.exception("could not sweep expired originals")

    async def _recover_stalled_jobs(self) -> None:
        manager = queue.app.job_manager
        for job in await manager.get_stalled_jobs(seconds_since_heartbeat=STALLED_WORKER_SECONDS):
            logger.warning("retrying a job of a dead worker", job_id=job.id, kind=job.task_name)
            await manager.retry_job(job)

    async def _track(
        self, call_next: Callable[[], Awaitable[Any]], context: JobContext, worker: object
    ) -> Any:
        """Worker middleware: counts running jobs and marks activity for the idle timer."""
        del context, worker
        self.in_flight += 1
        self.last_activity = time.monotonic()
        try:
            return await call_next()
        finally:
            self.in_flight -= 1
            self.last_activity = time.monotonic()


def _exception_of(task: asyncio.Task[None]) -> BaseException | None:
    return None if task.cancelled() else task.exception()


async def serve(settings: Settings) -> ExitReason:
    worker = Worker(settings)
    loop = asyncio.get_running_loop()
    for signum in (signal.SIGTERM, signal.SIGINT):
        with contextlib.suppress(NotImplementedError):  # Windows: Ctrl+C cancels instead
            loop.add_signal_handler(signum, worker.stop)
    return await worker.run()


def main() -> int:
    settings = get_settings()
    configure_logging(settings.log_level, settings.log_format)
    init_sentry(settings)
    # psycopg's async driver cannot run on Windows' default Proactor event loop.
    loop_factory = asyncio.SelectorEventLoop if sys.platform == "win32" else None
    reason = asyncio.run(serve(settings), loop_factory=loop_factory)
    return 1 if reason == "failed" else 0


if __name__ == "__main__":
    sys.exit(main())
