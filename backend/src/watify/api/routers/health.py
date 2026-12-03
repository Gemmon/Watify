"""Liveness and readiness (plan.md § 2, NFR-007).

`/healthz` answers while the process runs and touches nothing else, so the platform
does not restart a healthy API during a database outage. `/readyz` checks the database.
"""

import asyncio
from typing import Annotated, Literal

import structlog
from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel
from sqlalchemy.ext.asyncio import AsyncEngine

from watify.api.problems import ProblemError, problem_responses
from watify.db import get_engine, ping

router = APIRouter(tags=["health"])
logger = structlog.stdlib.get_logger("watify.api")


class Health(BaseModel):
    status: Literal["ok"] = "ok"
    release: str


@router.get("/healthz", summary="Process is up", operation_id="healthz")
async def healthz(request: Request) -> Health:
    return Health(release=request.app.state.release_sha)


async def check_database(
    engine: Annotated[AsyncEngine, Depends(get_engine)], request: Request
) -> None:
    """Dependency that answers 503 when the database does not reply in time."""
    timeout: float = request.app.state.readiness_timeout_seconds
    # Failures log one line without a traceback: probes poll this often.
    try:
        async with asyncio.timeout(timeout):
            await ping(engine)
    except TimeoutError as exc:
        logger.warning("database not ready", error=f"no reply within {timeout:g}s")
        raise ProblemError(503, "The database is not reachable.") from exc
    except Exception as exc:
        cause = exc.__cause__ or exc
        logger.warning("database not ready", error=f"{type(cause).__name__}: {cause}"[:300])
        raise ProblemError(503, "The database is not reachable.") from exc


@router.get(
    "/readyz",
    summary="Database is reachable",
    operation_id="readyz",
    dependencies=[Depends(check_database)],
    responses=problem_responses(503),
)
async def readyz(request: Request) -> Health:
    return Health(release=request.app.state.release_sha)
