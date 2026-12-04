"""Endpoints for the platform, not for users, behind a shared secret (D-015, #5).

`POST /internal/cron` is called by a scheduled GitHub Actions workflow with the
`X-Cron-Secret` header (CRON_SHARED_SECRET): it enqueues the periodic jobs and wakes
the worker, which also picks up jobs scheduled too far ahead to keep it up.
"""

import hmac
from typing import Annotated

from fastapi import APIRouter, Depends, Header, Request
from pydantic import BaseModel, Field
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue
from watify.api.problems import ProblemError, problem_responses
from watify.db import get_session
from watify.settings import Settings

router = APIRouter(prefix="/internal", tags=["internal"])


def require_cron_secret(
    request: Request,
    x_cron_secret: Annotated[str | None, Header(description="CRON_SHARED_SECRET")] = None,
) -> None:
    settings: Settings = request.app.state.settings
    expected = settings.cron_shared_secret
    if (
        expected is None
        or x_cron_secret is None
        or not hmac.compare_digest(x_cron_secret.encode(), expected.get_secret_value().encode())
    ):
        raise ProblemError(401, "Missing or wrong X-Cron-Secret header.")


class CronRun(BaseModel):
    enqueued: list[str] = Field(description="Periodic job kinds added to the queue")
    already_waiting: list[str] = Field(description="Kinds skipped: one still waits in the queue")
    worker_woken: bool = Field(description="The worker answered the wake with 202")


@router.post(
    "/cron",
    summary="Enqueue the periodic jobs and wake the worker",
    operation_id="runCron",
    status_code=202,
    dependencies=[Depends(require_cron_secret)],
    responses=problem_responses(401),
)
async def run_cron(
    request: Request, session: Annotated[AsyncSession, Depends(get_session)]
) -> CronRun:
    enqueued, waiting = await queue.enqueue_periodic_jobs(session)
    await session.commit()
    settings: Settings = request.app.state.settings
    woken = await queue.wake_worker(settings.worker_wake_url) if settings.worker_wake_url else False
    return CronRun(enqueued=enqueued, already_waiting=waiting, worker_woken=woken)
