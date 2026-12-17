"""Lift expired suspensions atomically, recording each automatic restoration once."""

from typing import Final
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue

LIFT_SUSPENSIONS: Final = "accounts.lift_suspensions"

# Whole literals: Semgrep blocks `text()` built from pieces (avoid-sqlalchemy-text).
_LIFT_ONE = text(
    "WITH restored AS ("
    "UPDATE users SET status = 'active', banned_until = NULL, updated_at = now() "
    "WHERE status = 'banned' AND banned_until <= now() AND id = :id "
    "RETURNING id) INSERT INTO moderation_actions (target_type, target_id, action, note) "
    "SELECT 'user', id, 'restore', 'Suspension expired' FROM restored RETURNING target_id"
)
_LIFT_DUE = text(
    # Take locks in the same order as admin role changes. The UPDATE tests expiry again.
    "WITH due AS (SELECT id FROM users WHERE status = 'banned' AND banned_until <= now() "
    "ORDER BY id FOR NO KEY UPDATE), restored AS ("
    "UPDATE users SET status = 'active', banned_until = NULL, updated_at = now() "
    "WHERE status = 'banned' AND banned_until <= now() AND id IN (SELECT id FROM due) "
    "RETURNING id) INSERT INTO moderation_actions (target_type, target_id, action, note) "
    "SELECT 'user', id, 'restore', 'Suspension expired' FROM restored RETURNING target_id"
)


async def lift_if_expired(session: AsyncSession, user_id: UUID) -> bool:
    """Return whether this transaction restored the user. The caller commits."""
    return (await session.execute(_LIFT_ONE, {"id": user_id})).first() is not None


_FORGET_ENDED = text("DELETE FROM banned_identities WHERE expires_at <= now()")


async def lift_due_suspensions(session: AsyncSession) -> int:
    restored = (await session.execute(_LIFT_DUE)).all()
    # A deleted account's suspension has ended too: its email hash is no longer needed.
    await session.execute(_FORGET_ENDED)
    await session.commit()
    return len(restored)


@queue.task(LIFT_SUSPENSIONS)
async def lift_suspensions_job(context: queue.JobContext) -> int:
    async with queue.resources(context).sessionmaker() as session:
        return await lift_due_suspensions(session)
