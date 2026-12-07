"""Queue tasks for recommendations (#25, D-058).

- `recs.refresh_taste` (`user_id`): recompute one user's taste vector; queued by likes and
  listen batches (`watify.recs.taste.schedule_refresh`).
- `recs.nightly` (in `queue.PERIODIC_JOBS`): recompute every user's taste, since the
  recency weights move with time, and delete impressions older than 180 days.

Both are idempotent: a rerun computes the same vectors from the same rows.
"""

from uuid import UUID

import structlog

from watify import queue
from watify.recs import impressions, taste

logger = structlog.stdlib.get_logger("watify.recs")

NIGHTLY: str = "recs.nightly"


@queue.task(taste.REFRESH_TASTE)
async def refresh_taste_job(context: queue.JobContext, user_id: str) -> bool:
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        stored = await taste.refresh_taste(
            session, UUID(user_id), model_version=resources.settings.active_analyzer_version
        )
        await session.commit()
    return stored


@queue.task(NIGHTLY)
async def nightly_job(context: queue.JobContext) -> dict[str, int]:
    resources = queue.resources(context)
    version = resources.settings.active_analyzer_version
    async with resources.sessionmaker() as session:
        users = await taste.users_to_refresh(session)
        await session.rollback()
    stored = 0
    for user_id in users:
        async with resources.sessionmaker() as session:
            stored += await taste.refresh_taste(session, user_id, model_version=version)
            await session.commit()
    async with resources.sessionmaker() as session:
        deleted = await impressions.delete_old_impressions(session)
        await session.commit()
    logger.info("recs nightly done", users=len(users), tastes=stored, impressions_deleted=deleted)
    return {"users": len(users), "tastes": stored, "impressions_deleted": deleted}
