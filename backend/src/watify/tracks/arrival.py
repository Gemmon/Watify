"""Finishing an upload whose client is gone (U5, D-082, D-074).

Storage tells nobody that a PUT ended, so the worker looks. Every draft gets a delayed job
`tracks.finish_upload` (`watify.tracks.service.watch_upload`), and queueing it wakes the
worker, which stays up while such a job is due soon. The job looks for the file
FIRST_ARRIVAL_CHECK after the draft was made and every ARRIVAL_CHECK_EVERY after that, until

- the file is there: `service.finish_if_arrived`, the code behind `complete` as well, or
- the track is no longer a draft (the client called `complete`), or
- no PUT can be running any more: UPLOAD_IN_FLIGHT after the link expired.

What slips through (the wake failed, a very slow PUT) is found by `finish_arrived_uploads`
in the periodic job `tracks.delete_stale_drafts`, every six hours.

An upload is finished only for an owner from whom `complete` would accept it: an active
account with the current terms and no upload ban. Otherwise it stays a draft. A draft with
`details_pending` is looked for only once its owner has sent the details (D-075).
"""

from datetime import UTC, datetime, timedelta
from uuid import UUID

import structlog
from botocore.exceptions import BotoCoreError, ClientError
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from watify.domain.tracks import ARRIVAL_CHECK_EVERY, COVER_GRACE, UPLOAD_IN_FLIGHT
from watify.storage import Storage
from watify.tracks import service
from watify.tracks.service import Arrival, Track

logger = structlog.stdlib.get_logger("watify.tracks")

_OPEN_DRAFTS = text(
    "SELECT id FROM tracks WHERE status = 'draft' AND NOT details_pending ORDER BY created_at"
)


def next_check(found: service.ArrivalCheck, track: Track, now: datetime) -> timedelta | None:
    """When to look again after `found`; None: never."""
    if found.arrival is Arrival.COVER_IN_FLIGHT:
        return found.cover_wait
    if found.arrival is not Arrival.NOT_ARRIVED:
        return None
    last = track.upload_expires_at + UPLOAD_IN_FLIGHT
    return ARRIVAL_CHECK_EVERY if now < last else None


async def check_upload(
    session: AsyncSession, storage: Storage, track_id: UUID
) -> service.Arrival | None:
    """Finish the draft if its file is there, else plan the next look. Commits.

    None when there is nothing to do: not a draft (any more), or an owner who may not upload.
    """
    # Imported here: importing watify.accounts.service before watify.api is circular.
    from watify.accounts.service import may_upload

    track = await service.open_draft_for_update(session, track_id)
    if track is None:
        await session.rollback()
        return None
    if not await may_upload(session, track.owner_id):
        await session.rollback()
        logger.info("upload not finished: the owner may not upload", track_id=str(track_id))
        return None
    found = await service.finish_if_arrived(session, storage, track, cover_grace=COVER_GRACE)
    again = next_check(found, track, datetime.now(UTC))
    if again is not None:
        await service.watch_upload(session, track_id, again)
    await session.commit()
    if found.arrival in (Arrival.FINISHED, Arrival.REJECTED):
        logger.info("upload ended by the server", track_id=str(track_id), arrival=found.arrival)
    return found.arrival


async def look_for_upload(
    sessions: async_sessionmaker[AsyncSession], storage: Storage, track_id: UUID
) -> Arrival | None:
    """`check_upload` for the job: a storage error only means looking again later."""
    async with sessions() as session:
        try:
            return await check_upload(session, storage, track_id)
        except (BotoCoreError, ClientError) as error:
            # The type alone: the message may name a URL.
            logger.warning(
                "storage error while looking for an upload",
                track_id=str(track_id),
                error=type(error).__name__,
            )
            await session.rollback()
            track = await service.open_draft_for_update(session, track_id)
            if track is None:
                return None
            missing = service.ArrivalCheck(Arrival.NOT_ARRIVED)
            again = next_check(missing, track, datetime.now(UTC))
            if again is not None:
                await service.watch_upload(session, track_id, again)
            await session.commit()
            return missing.arrival


async def finish_arrived_uploads(
    sessions: async_sessionmaker[AsyncSession],
    storage: Storage,
    unchecked: set[UUID] | None = None,
) -> int:
    """`check_upload` for every open draft; returns how many were finished or rejected.

    A storage error on one draft is logged and that draft is added to `unchecked`, so the
    caller keeps it; the other drafts are still checked.
    """
    async with sessions() as session:
        ids = list((await session.execute(_OPEN_DRAFTS)).scalars())
    ended = 0
    for track_id in ids:
        async with sessions() as session:
            try:
                found = await check_upload(session, storage, track_id)
            except (BotoCoreError, ClientError) as error:
                # The type alone: the message may name a URL.
                logger.warning(
                    "storage error while finishing an arrived upload",
                    track_id=str(track_id),
                    error=type(error).__name__,
                )
                await session.rollback()
                if unchecked is not None:
                    unchecked.add(track_id)
                continue
        ended += found in (Arrival.FINISHED, Arrival.REJECTED)
    return ended
