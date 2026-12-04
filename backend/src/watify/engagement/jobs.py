"""Queue tasks for listens and stats (#18), run nightly by `queue.PERIODIC_JOBS`.

`listens.nightly` closes starts left open for 24 hours, rolls events older than 180 days
into `listen_daily`, then refreshes `track_stats`. Every step is idempotent, so a retry
or a second cron run changes nothing.
"""

import structlog

from watify import queue
from watify.engagement import service

logger = structlog.stdlib.get_logger("watify.engagement")

NIGHTLY: str = "listens.nightly"


@queue.task(NIGHTLY)
async def nightly_job(context: queue.JobContext) -> dict[str, int]:
    resources = queue.resources(context)
    async with resources.sessionmaker() as session:
        closed = await service.close_open_starts(session)
        rolled_up = await service.roll_up_old_events(session)
        await service.refresh_track_stats(session)
    logger.info("listens nightly done", closed=closed, rolled_up=rolled_up)
    return {"closed": closed, "rolled_up": rolled_up}
