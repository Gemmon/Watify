"""Offline evaluation of For you: `uv run python -m watify.recs.evaluate [--users N]`.

Needs a seeded catalogue with embeddings (`uv run python -m watify.seed --tracks 10000`).
Everything runs in one transaction that is rolled back at the end, so the database is
left as it was. For each of `--users` synthetic listeners:

1. three anchor tracks drawn at random; their `NEIGHBOURHOOD` nearest neighbours (the same
   kNN as More like this) are the listener's favourite neighbourhoods;
2. a session of `SESSION_LENGTH` distinct listens (`watify.domain.recs.synthetic_session`):
   `TASTE_SHARE` of them from the favourites, played to the end; the rest drawn by
   popularity (play count + 1), half of those skipped;
3. the first listens are stored as listen events within the last few days (so they are
   recent plays and excluded), the last `HELD_OUT` are hidden; the hidden completed tracks
   are the targets;
4. `refresh_taste`, then the For you shelf (top 10) and the popularity baseline (the 10
   most played tracks the listener has not played) are scored by hit-rate@10: the share of
   listeners with at least one target in their top 10. For you without MMR (lambda 1, same
   candidates and blend) is reported by default. Pass `--no-ablation` to skip that row.

The report is Markdown; the exit code is 1 when For you does not beat the baseline, so CI
fails (`tests/integration/test_recs_evaluate.py`). It also lists the logged impressions
and clicks per shelf of the last 30 days (empty on a fresh seed).

Refuses to run against production unless `--force` (`watify.seed.check_not_production`).
"""

import argparse
import asyncio
import os
import random
import sys
import time
import uuid
from dataclasses import dataclass, replace
from datetime import UTC, datetime, timedelta
from typing import Final
from uuid import UUID

import numpy as np
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

# Initialise the API package before loading recommendation services that reach its routers
# through tracks.service and api.problems.
import watify.api  # pyright: ignore[reportUnusedImport]  # noqa: F401
from watify.analysis.reads import EMBEDDING_TABLE
from watify.domain.listens import EndReason
from watify.domain.recs import HitRate, Listen, hit_rate, split_session, synthetic_session
from watify.recs import for_you, impressions, taste
from watify.recs.similar import nearest_candidates
from watify.seed import check_not_production
from watify.settings import Settings

USERS: Final = 500
ANCHORS: Final = 3
NEIGHBOURHOOD: Final = 40
SESSION_LENGTH: Final = 30
HELD_OUT: Final = 6
TASTE_SHARE: Final = 0.75
SKIP_SHARE: Final = 0.5
K: Final = 10
MIN_CATALOGUE: Final = 1_000
ONLINE_DAYS: Final = 30
SEED: Final = 25
# (key, label): the shelf as served first, the baseline last.
METHODS: Final = (
    ("for_you", "For you"),
    ("no_mmr", "For you without MMR (lambda 1)"),
    ("popularity", "Popularity baseline"),
)


@dataclass(frozen=True)
class Method:
    name: str
    score: HitRate
    p50_ms: float
    p95_ms: float


@dataclass(frozen=True)
class Report:
    catalogue: int
    users: int
    methods: list[Method]
    shelves: list[impressions.ShelfStats]
    coverage: float  # distinct For you tracks / catalogue

    @property
    def for_you(self) -> Method:
        """The shelf as served: the first method."""
        return self.methods[0]

    @property
    def popularity(self) -> Method:
        """The baseline: the last method."""
        return self.methods[-1]

    @property
    def passed(self) -> bool:
        return self.for_you.score.hit_rate > self.popularity.score.hit_rate

    def markdown(self) -> str:
        lines = [
            f"### For you: offline evaluation (hit-rate@{K}, {self.users} synthetic listeners, "
            f"{self.catalogue} tracks)",
            "",
            f"Sessions of {SESSION_LENGTH} listens, the last {HELD_OUT} held out; "
            f"{TASTE_SHARE:.0%} from {ANCHORS} favourite neighbourhoods of {NEIGHBOURHOOD} "
            f"tracks, the rest by popularity ({SKIP_SHARE:.0%} of those skipped).",
            "",
            f"| Method | listeners scored | hit-rate@{K} | recall@{K} | p50 ms | p95 ms |",
            "|---|---|---|---|---|---|",
        ]
        lines += [
            f"| {m.name} | {m.score.users} | {m.score.hit_rate:.3f} | {m.score.recall:.3f} "
            f"| {m.p50_ms:.1f} | {m.p95_ms:.1f} |"
            for m in self.methods
        ]
        lines += [
            "",
            f"For you covered {self.coverage:.1%} of the catalogue across listeners. "
            + (
                "For you beats the popularity baseline."
                if self.passed
                else "FAILED: For you does not beat the popularity baseline."
            ),
            "",
            f"Logged impressions and clicks, last {ONLINE_DAYS} days:",
            "",
        ]
        if self.shelves:
            lines += ["| Shelf | impressions | users | clicked | CTR |", "|---|---|---|---|---|"]
            lines += [
                f"| {s.shelf} | {s.impressions} | {s.users} | {s.clicked} "
                f"| {s.click_through_rate:.3f} |"
                for s in self.shelves
            ]
        else:
            lines.append("none.")
        return "\n".join(lines)


class CatalogueTooSmallError(RuntimeError):
    pass


async def _catalogue(
    session: AsyncSession, model_version: str
) -> tuple[list[UUID], list[UUID], list[float]]:
    """(tracks with an embedding, every published public track, their popularity weights)."""
    embedded = list(
        (
            await session.execute(
                # Only the constant table name is interpolated; values are bound.
                # nosemgrep: avoid-sqlalchemy-text
                text(
                    f"SELECT e.track_id FROM {EMBEDDING_TABLE} e JOIN tracks t "
                    "ON t.id = e.track_id WHERE e.model_version = :mv "
                    "AND t.status = 'published' AND t.visibility = 'public' ORDER BY e.track_id"
                ),
                {"mv": model_version},
            )
        ).scalars()
    )
    rows = (
        await session.execute(
            text(
                "SELECT t.id, coalesce(s.play_count, 0) AS plays FROM tracks t "
                "LEFT JOIN track_stats s ON s.track_id = t.id "
                "WHERE t.status = 'published' AND t.visibility = 'public' ORDER BY t.id"
            )
        )
    ).all()
    return embedded, [row.id for row in rows], [float(row.plays) + 1.0 for row in rows]


_USER = text(
    "INSERT INTO users (id, email, email_verified_at, display_name) "
    "VALUES (:id, :email, now(), 'Evaluation listener')"
)
_EVENT = text(
    "INSERT INTO listen_events (user_id, track_id, event, position_ms, listened_ms, reason, "
    "source, client_event_id, occurred_at) "
    "VALUES (:user, :track, :event, 0, :listened, :reason, 'track', :cid, :at)"
)


async def _store_history(
    session: AsyncSession, user_id: UUID, listens: list[Listen[UUID]], now: datetime
) -> None:
    rows: list[dict[str, object]] = []
    for i, listen in enumerate(listens):
        at = now - timedelta(hours=2 * (len(listens) - i))
        listened = 180_000 if listen.reason is EndReason.COMPLETE else 5_000
        rows.append(
            {
                "user": user_id,
                "track": listen.track_id,
                "event": "start",
                "listened": None,
                "reason": None,
                "cid": uuid.uuid4(),
                "at": at,
            }
        )
        rows.append(
            {
                "user": user_id,
                "track": listen.track_id,
                "event": "end",
                "listened": listened,
                "reason": listen.reason.value,
                "cid": uuid.uuid4(),
                "at": at + timedelta(seconds=listened // 1000),
            }
        )
    if rows:
        await session.execute(_EVENT, rows)


def _ms(times: list[float]) -> tuple[float, float]:
    if not times:
        return 0.0, 0.0
    return float(np.percentile(times, 50)), float(np.percentile(times, 95))


async def evaluate(
    sessions: async_sessionmaker[AsyncSession],
    params: for_you.RecParams,
    *,
    users: int = USERS,
    seed: int = SEED,
    ablation: bool = True,
) -> Report:
    """Run the evaluation in one transaction and roll it back (see the module)."""
    rng = random.Random(seed)
    now = datetime.now(UTC)
    async with sessions() as session:
        await session.begin()
        try:
            embedded, popular, weights = await _catalogue(session, params.model_version)
            if len(embedded) < MIN_CATALOGUE:
                raise CatalogueTooSmallError(
                    f"{len(embedded)} tracks with embeddings of version {params.model_version}; "
                    f"seed at least {MIN_CATALOGUE} (python -m watify.seed --tracks 10000)"
                )
            no_mmr = replace(params, lam=1.0) if ablation else None
            enabled_methods = METHODS if ablation else (METHODS[0], METHODS[-1])
            recommended: dict[str, list[list[UUID]]] = {key: [] for key, _ in enabled_methods}
            times: dict[str, list[float]] = {key: [] for key, _ in enabled_methods}
            targets: list[set[UUID]] = []
            shown: set[UUID] = set()
            for _ in range(users):
                user_id = uuid.uuid4()
                await session.execute(
                    _USER, {"id": user_id, "email": f"eval-{user_id.hex}@eval.watify.test"}
                )
                hoods = [
                    [anchor]
                    + [
                        c.track_id
                        for c in await nearest_candidates(
                            session,
                            anchor,
                            None,
                            model_version=params.model_version,
                            candidates=NEIGHBOURHOOD,
                            ef_search=params.ef_search,
                        )
                    ]
                    for anchor in rng.sample(embedded, ANCHORS)
                ]
                listens = synthetic_session(
                    rng,
                    hoods,
                    popular,
                    weights,
                    length=SESSION_LENGTH,
                    taste_share=TASTE_SHARE,
                    skip_share=SKIP_SHARE,
                )
                history, wanted = split_session(listens, HELD_OUT)
                await _store_history(session, user_id, history, now)
                await taste.refresh_taste(
                    session, user_id, model_version=params.model_version, now=now
                )
                targets.append(wanted)

                started = time.perf_counter()
                answer = await for_you.for_you(session, user_id, params, limit=K)
                times["for_you"].append((time.perf_counter() - started) * 1000)
                picks = [item.track_id for item in answer.items]
                recommended["for_you"].append(picks)
                shown.update(picks)

                # Ablation: the same candidates and blend without MMR's diversity.
                if no_mmr is not None:
                    started = time.perf_counter()
                    plain = await for_you.for_you(session, user_id, no_mmr, limit=K)
                    times["no_mmr"].append((time.perf_counter() - started) * 1000)
                    recommended["no_mmr"].append([item.track_id for item in plain.items])

                started = time.perf_counter()
                baseline = await for_you.popular_tracks(
                    session,
                    user_id,
                    genres=[],
                    exclude=await for_you.excluded_tracks(session, user_id),
                    model_version=params.model_version,
                    limit=K,
                )
                times["popularity"].append((time.perf_counter() - started) * 1000)
                recommended["popularity"].append([p.track_id for p in baseline])
            shelves = await impressions.shelf_stats(session, now - timedelta(days=ONLINE_DAYS))
        finally:
            await session.rollback()
    methods = [
        Method(
            label,
            hit_rate(recommended[key], targets, K),
            *_ms(times[key]),
        )
        for key, label in enabled_methods
    ]
    return Report(
        catalogue=len(embedded),
        users=users,
        methods=methods,
        shelves=shelves,
        coverage=len(shown) / len(embedded),
    )


async def run(settings: Settings, *, users: int, seed: int, ablation: bool = True) -> Report:
    engine = create_async_engine(settings.database_url.get_secret_value())
    try:
        params = for_you.RecParams(
            model_version=settings.active_analyzer_version,
            candidates=settings.similar_candidates,
            ef_search=settings.similar_ef_search,
            lam=settings.similar_mmr_lambda,
        )
        return await evaluate(
            async_sessionmaker(engine), params, users=users, seed=seed, ablation=ablation
        )
    finally:
        await engine.dispose()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m watify.recs.evaluate")
    parser.add_argument("--users", type=int, default=USERS, help="synthetic listeners")
    parser.add_argument("--seed", type=int, default=SEED, help="random seed of the sessions")
    parser.add_argument(
        "--no-ablation", action="store_true", help="skip the For you without MMR row"
    )
    parser.add_argument("--force", action="store_true", help="skip the production check")
    args = parser.parse_args(argv)
    settings = Settings()
    check_not_production(settings.environment, os.environ.get("NEON_BRANCH"), args.force)
    loop_factory = asyncio.SelectorEventLoop if sys.platform == "win32" else None
    try:
        report = asyncio.run(
            run(settings, users=args.users, seed=args.seed, ablation=not args.no_ablation),
            loop_factory=loop_factory,
        )
    except CatalogueTooSmallError as exc:
        print(f"cannot evaluate: {exc}", file=sys.stderr)
        return 2
    print(report.markdown())
    return 0 if report.passed else 1


if __name__ == "__main__":
    sys.exit(main())
