"""The taste vector of a listener (#25, D-021, D-058).

`refresh_taste` reads the user's signals (likes, completed and skipped listens, raw and
rolled up), weighs them in `watify.domain.recs`, and stores the weighted mean of the
tracks' unit embeddings of the active version in `user_taste`. A user with nothing positive
left has no row. Runs in the caller's session; the caller commits.

`schedule_refresh` is what the API calls after a like or a listen batch: one waiting job
per user (an idempotency key), and a worker wake only when the stored taste is missing or
older than `WAKE_AFTER`, so a listening session does not keep the worker up.
"""

from collections.abc import Hashable
from datetime import UTC, datetime, timedelta
from typing import Any, Final
from uuid import UUID

import numpy as np
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue
from watify.analysis.reads import EMBEDDING_TABLE
from watify.domain.recs import Signal, TasteSignal, heaviest, taste_weights
from watify.recs.similar import Vector, decode_halfvec

REFRESH_TASTE: Final = "recs.refresh_taste"
# The API wakes the worker for a refresh only when the stored taste is older than this.
WAKE_AFTER: Final = timedelta(minutes=15)

_SIGNALS = text(
    """
    SELECT l.track_id, 'like' AS kind, l.created_at AS at, 1 AS n
      FROM likes l WHERE l.user_id = :user
    UNION ALL
    SELECT e.track_id, e.reason, e.occurred_at, 1
      FROM listen_events e
     WHERE e.user_id = :user AND e.event = 'end' AND e.reason IN ('complete', 'skip')
    UNION ALL
    SELECT d.track_id, 'complete', d.day::timestamptz, d.completions
      FROM listen_daily d WHERE d.user_id = :user AND d.completions > 0
    UNION ALL
    SELECT d.track_id, 'skip', d.day::timestamptz, d.skips
      FROM listen_daily d WHERE d.user_id = :user AND d.skips > 0
    """
)

# Only the constant table name is interpolated; values are bound.
# nosemgrep: avoid-sqlalchemy-text
_VECTORS = text(
    f"SELECT track_id, halfvec_send(embedding) AS vector FROM {EMBEDDING_TABLE} "
    "WHERE track_id = ANY(:ids) AND model_version = :model_version"
)

_UPSERT = text(
    "INSERT INTO user_taste (user_id, model_version, taste, updated_at) "
    "VALUES (:user, :model_version, CAST(:taste AS halfvec), now()) "
    "ON CONFLICT (user_id, model_version) DO UPDATE "
    "SET taste = EXCLUDED.taste, updated_at = EXCLUDED.updated_at"
)

_DELETE = text("DELETE FROM user_taste WHERE user_id = :user AND model_version = :model_version")


async def signals(session: AsyncSession, user_id: UUID) -> list[TasteSignal]:
    rows = (await session.execute(_SIGNALS, {"user": user_id})).all()
    return [TasteSignal(row.track_id, Signal(row.kind), row.at, int(row.n)) for row in rows]


def weighted_mean(weights: list[float], vectors: list[Vector]) -> Vector | None:
    """sum(w * unit(v)) / sum(|w|), or None when no weight is positive or the result is the
    zero vector. Unit vectors keep one loud embedding from outweighing the rest; dividing by
    the absolute weights keeps lengths comparable between users (cosine ignores them)."""
    if not any(w > 0 for w in weights):
        return None
    stacked = np.stack(vectors).astype(np.float64)
    norms = np.linalg.norm(stacked, axis=1, keepdims=True)
    unit = stacked / np.where(norms == 0, 1.0, norms)
    w = np.asarray(weights, dtype=np.float64)
    mean: np.ndarray[Any, np.dtype[np.float64]] = (w[:, None] * unit).sum(axis=0) / np.abs(w).sum()
    length: float = np.linalg.norm(mean).item()
    if length < 1e-6:
        return None
    return mean.astype(np.float32)


def as_halfvec_text(vector: Vector) -> str:
    return "[" + ",".join(f"{x:.6g}" for x in vector.tolist()) + "]"


async def refresh_taste(
    session: AsyncSession, user_id: UUID, *, model_version: str, now: datetime | None = None
) -> bool:
    """Recompute and store the user's taste vector; False (and no row) when there is none."""
    weights = heaviest(taste_weights(await signals(session, user_id), now or datetime.now(UTC)))
    vectors: dict[Hashable, Vector] = {}
    if weights:
        rows = await session.execute(
            _VECTORS, {"ids": list(weights), "model_version": model_version}
        )
        vectors = {row.track_id: decode_halfvec(bytes(row.vector)) for row in rows}
    used = [track for track in weights if track in vectors]
    taste = weighted_mean([weights[t] for t in used], [vectors[t] for t in used]) if used else None
    params = {"user": user_id, "model_version": model_version}
    if taste is None:
        await session.execute(_DELETE, params)
        return False
    await session.execute(_UPSERT, {**params, "taste": as_halfvec_text(taste)})
    return True


async def schedule_refresh(session: AsyncSession, user_id: UUID, *, model_version: str) -> None:
    """Queue a taste refresh for the user in the caller's transaction (see the module)."""
    updated_at = (
        await session.execute(
            text(
                "SELECT updated_at FROM user_taste "
                "WHERE user_id = :user AND model_version = :model_version"
            ),
            {"user": user_id, "model_version": model_version},
        )
    ).scalar_one_or_none()
    stale = updated_at is None or updated_at < datetime.now(UTC) - WAKE_AFTER
    enqueue = queue.enqueue_and_wake if stale else queue.enqueue
    await enqueue(session, REFRESH_TASTE, {"user_id": str(user_id)}, idempotency_key=str(user_id))


_USERS_WITH_SIGNALS = text(
    """
    SELECT user_id FROM likes
    UNION SELECT user_id FROM listen_events
      WHERE user_id IS NOT NULL AND event = 'end' AND reason IN ('complete', 'skip')
    UNION SELECT user_id FROM listen_daily
      WHERE user_id IS NOT NULL AND (completions > 0 OR skips > 0)
    UNION SELECT user_id FROM user_taste
    """
)


async def users_to_refresh(session: AsyncSession) -> list[UUID]:
    """Every user with a signal or a stored taste (a stale row is removed by its refresh)."""
    return list((await session.execute(_USERS_WITH_SIGNALS)).scalars())
