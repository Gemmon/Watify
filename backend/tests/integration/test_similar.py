"""More like this on the 10,000-track seed: correctness, recall and latency (#24, D-050).

The module seeds its own scratch database with `watify.seed --tracks 10000` (synthetic,
clustered embeddings: blocks of 20 tracks of one uploader share a cluster and an offset;
23 clusters of about 22 blocks, each block from a different uploader), then:

- checks the plan drives the kNN from the HNSW index;
- compares the answer with MMR over the exact (sequential scan) neighbours;
- checks the per-uploader cap, and that the seed makes it matter;
- measures kNN recall against the exact neighbours and latency for several
  `hnsw.ef_search` values, and the endpoint's p95 (budget: 100 ms);
- last, because it adds rows: unpublished, private, removed, blocked, banned-owner and
  own tracks never appear, even when they flood the nearest neighbours.

The numbers are printed and, in GitHub Actions, written to the job summary.
"""

import asyncio
import os
import time
import uuid
from collections import Counter
from collections.abc import Callable, Coroutine, Iterator
from typing import Any
from uuid import UUID

import numpy as np
import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import (
    BACKEND_OPTIONS,
    bearer,
    block,
    create_user,
    make_client,
    make_settings,
    make_track,
    set_row,
)
from tests.database import alembic_config, needs_database, scratch_database
from watify import seed
from watify.analysis.reads import EMBEDDING_TABLE, HNSW_INDEX
from watify.domain.similar import PER_UPLOADER
from watify.recs import similar
from watify.settings import Settings

pytestmark = [needs_database, pytest.mark.benchmark]

BULK_TRACKS = 10_000
# Every 50th bulk track: 200 query tracks spread over all clusters and uploaders.
QUERY_TRACKS = [uuid.uuid5(seed.NAMESPACE, f"bulk/{n}") for n in range(1, BULK_TRACKS + 1, 50)]
EF_SEARCH_VALUES = (40, 64, 100, 200, 400)
LATENCY_BUDGET_MS = 100.0
SETTINGS: dict[str, Any] = {"active_analyzer_version": seed.MODEL_VERSION}
CATALOGUE: dict[str, str] = {}


def report(capsys: pytest.CaptureFixture[str], lines: list[str]) -> None:
    with capsys.disabled():
        print("\n" + "\n".join(lines))
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n\n")


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


def with_sessions[T](
    url: str, work: Callable[[async_sessionmaker[AsyncSession]], Coroutine[Any, Any, T]]
) -> T:
    async def go() -> T:
        engine = create_async_engine(url)
        try:
            return await work(async_sessionmaker[AsyncSession](engine))
        finally:
            await engine.dispose()

    return run(go())


def p95(values: list[float]) -> float:
    return float(np.percentile(values, 95))


@pytest.fixture(scope="module")
def catalogue() -> Iterator[str]:
    """A migrated scratch database with the seed and 10,000 bulk tracks."""
    if "TEST_DATABASE_URL" not in os.environ:
        pytest.skip("needs TEST_DATABASE_URL (Postgres + pgvector)")
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        engine = create_engine(url)
        started = time.perf_counter()
        with engine.begin() as connection:
            seed.seed(connection, extra_tracks=BULK_TRACKS)
        seeded_s = time.perf_counter() - started
        with engine.connect() as connection:
            connection.execute(text("ANALYZE"))
            connection.commit()
            version = connection.execute(
                text("SELECT extversion FROM pg_extension WHERE extname = 'vector'")
            ).scalar_one()
            server = connection.execute(text("SHOW server_version")).scalar_one()
        engine.dispose()
        CATALOGUE["about"] = (
            f"Postgres {server}, pgvector {version}; seeding {BULK_TRACKS} tracks took "
            f"{seeded_s:.1f} s."
        )
        yield url


@pytest.fixture(scope="module")
def engine(catalogue: str) -> Iterator[Engine]:
    db = create_engine(catalogue)
    yield db
    db.dispose()


@pytest.fixture(scope="module")
def settings(catalogue: str) -> Settings:
    return make_settings(database_url=catalogue, **SETTINGS)


@pytest.fixture(scope="module")
def api(settings: Settings) -> Iterator[tuple[FastAPI, TestClient]]:
    from watify.api import create_app

    app = create_app(settings)
    with make_client(app, raise_server_exceptions=False) as client:
        yield app, client


def similar_ids(
    client: TestClient, track: UUID, headers: dict[str, str] | None = None
) -> list[UUID]:
    response = client.get(f"/tracks/{track}/similar", headers=headers or {})
    assert response.status_code == 200, response.text
    return [UUID(item["track"]["id"]) for item in response.json()["items"]]


def owners_of(engine: Engine, ids: list[UUID]) -> dict[UUID, UUID]:
    with engine.connect() as connection:
        rows = connection.execute(
            text("SELECT id, owner_id FROM tracks WHERE id = ANY(:ids)"), {"ids": ids}
        )
        return {row.id: row.owner_id for row in rows}


async def candidates_for(
    sessions: async_sessionmaker[AsyncSession],
    track: UUID,
    settings: Settings,
    *,
    ef_search: int,
    exact: bool = False,
    viewer: UUID | None = None,
) -> list[similar.Candidate]:
    async with sessions() as session, session.begin():
        return await similar.nearest_candidates(
            session,
            track,
            viewer,
            model_version=settings.active_analyzer_version,
            candidates=settings.similar_candidates,
            ef_search=ef_search,
            exact=exact,
        )


def test_the_knn_runs_on_the_hnsw_index(catalogue: str, settings: Settings) -> None:
    async def explain(sessions: async_sessionmaker[AsyncSession]) -> str:
        async with sessions() as session, session.begin():
            await session.execute(
                text("SELECT set_config('hnsw.iterative_scan', 'relaxed_order', true)")
            )
            rows = await session.execute(
                # Only the module's constant SQL is interpolated; values are bound.
                # nosemgrep: avoid-sqlalchemy-text
                text("EXPLAIN " + similar.CANDIDATES_SQL),
                similar.candidate_params(
                    QUERY_TRACKS[0],
                    None,
                    model_version=settings.active_analyzer_version,
                    candidates=settings.similar_candidates,
                ),
            )
            return "\n".join(row[0] for row in rows)

    plan = with_sessions(catalogue, explain)
    assert HNSW_INDEX in plan, plan


def test_the_answer_is_mmr_over_the_nearest_neighbours(
    catalogue: str, settings: Settings, api: tuple[FastAPI, TestClient]
) -> None:
    """The answer is exactly MMR over the kNN's candidates, and those are the true neighbours.

    Not "MMR over the exact neighbours": past each query's own block the seed's candidates
    are near ties (ranks 20 to 100 within about 0.02 cosine similarity), and MMR is greedy,
    so one candidate swapped at rank 90 changes later picks through the redundancy term
    (down to 5 of 10 in common in a numpy replay of the seed). HNSW's recall@100 of about
    0.998 makes such a swap likely somewhere among 40 queries; comparing the two MMR answers
    failed on that, not on a wrong answer.
    """
    _, client = api
    queries = QUERY_TRACKS[:40]

    async def fetch(
        sessions: async_sessionmaker[AsyncSession],
    ) -> list[tuple[list[similar.Candidate], list[similar.Candidate]]]:
        return [
            (
                await candidates_for(sessions, track, settings, ef_search=40, exact=True),
                await candidates_for(
                    sessions, track, settings, ef_search=settings.similar_ef_search
                ),
            )
            for track in queries
        ]

    fetched = with_sessions(catalogue, fetch)
    for track, (exact, knn) in zip(queries, fetched, strict=True):
        exact_ids = [c.track_id for c in exact]
        knn_ids = [c.track_id for c in knn]
        rank = {t: i for i, t in enumerate(exact_ids)}
        about = (
            f"query {track}: {len(knn)} kNN and {len(exact)} exact candidates; farthest "
            f"distance kNN {knn[-1].distance if knn else None}, exact "
            f"{exact[-1].distance if exact else None}; exact top 10 missing from the kNN at "
            f"exact ranks {sorted(rank[t] for t in set(exact_ids[:10]) - set(knn_ids))}; "
            f"kNN candidates past the exact 100: {len(set(knn_ids) - set(exact_ids))}"
        )
        # The kNN is approximate, but holds the true neighbourhood.
        assert len(knn) == len(exact) == settings.similar_candidates, about
        assert len(set(knn_ids[:10]) & set(exact_ids[:10])) >= 9, about
        assert len(set(knn_ids) & set(exact_ids)) >= 0.9 * len(exact_ids), about

        want = [c.track_id for c in similar.rerank(knn, lam=settings.similar_mmr_lambda, limit=10)]
        got = similar_ids(client, track)
        assert len(got) == 10
        assert track not in got
        assert got == want, f"{about}; endpoint {got}, MMR over the kNN {want}"


def test_a_cached_plan_never_decides_between_index_and_exact(
    catalogue: str, settings: Settings
) -> None:
    """psycopg prepares a statement on its sixth run; Postgres may then reuse one generic
    plan for it, built under the settings of the transaction that first ran it. CI once
    measured the "index" kNN at the speed and recall of the exact one this way. With
    `plan_cache_mode = force_generic_plan` on the connection, a plan cached by one mode would
    always leak into the other: an exact kNN must still scan the table, an index kNN not."""

    async def work(
        sessions: async_sessionmaker[AsyncSession], modes: tuple[bool, bool]
    ) -> list[tuple[bool, int]]:
        # Counts not yet flushed to the cumulative statistics, which can outlive a
        # transaction: compare before and after the kNN.
        count = text("SELECT pg_stat_get_xact_numscans(CAST(:table AS regclass))")

        async def table_scans(*, exact: bool) -> int:
            async with sessions() as session, session.begin():
                table = {"table": EMBEDDING_TABLE}
                before = (await session.execute(count, table)).scalar_one()
                found = await similar.nearest_candidates(
                    session,
                    QUERY_TRACKS[0],
                    None,
                    model_version=settings.active_analyzer_version,
                    candidates=settings.similar_candidates,
                    ef_search=settings.similar_ef_search,
                    exact=exact,
                )
                assert len(found) == settings.similar_candidates
                after = (await session.execute(count, table)).scalar_one()
                return int(after) - int(before)

        async with sessions() as session, session.begin():
            # Session level: kept by the pool's only connection for every call below.
            await session.execute(text("SET plan_cache_mode = force_generic_plan"))
            await session.execute(text("SET max_parallel_workers_per_gather = 0"))
        runs: list[tuple[bool, int]] = []
        for exact in modes:
            runs += [(exact, await table_scans(exact=exact)) for _ in range(8)]
        return runs

    async def go(modes: tuple[bool, bool]) -> list[tuple[bool, int]]:
        engine = create_async_engine(catalogue, pool_size=1, max_overflow=0)
        try:
            return await work(async_sessionmaker[AsyncSession](engine), modes)
        finally:
            await engine.dispose()

    for modes in ((True, False), (False, True)):
        runs = run(go(modes))
        # (exact, sequential scans of the embedding table in that transaction)
        for exact, scans in runs:
            assert (scans >= 1) if exact else (scans == 0), runs


def test_at_most_two_tracks_per_uploader_and_the_seed_needs_the_cap(
    catalogue: str, engine: Engine, settings: Settings, api: tuple[FastAPI, TestClient]
) -> None:
    _, client = api
    queries = QUERY_TRACKS[:50]
    capped_away = 0

    async def nearest_ten(sessions: async_sessionmaker[AsyncSession]) -> list[list[UUID]]:
        return [
            [c.owner_id for c in (await candidates_for(sessions, t, settings, ef_search=100))[:10]]
            for t in queries
        ]

    raw_owners = with_sessions(catalogue, nearest_ten)
    for track, raw in zip(queries, raw_owners, strict=True):
        got = similar_ids(client, track)
        assert len(got) == 10
        owners = owners_of(engine, got)
        assert max(Counter(owners.values()).values()) <= PER_UPLOADER
        capped_away += max(Counter(raw).values()) > PER_UPLOADER
    # Each uploader's tracks are each other's nearest neighbours, so without the cap
    # one uploader would fill the top 10.
    assert capped_away == len(queries)


def test_recall_and_latency(
    catalogue: str,
    engine: Engine,
    settings: Settings,
    api: tuple[FastAPI, TestClient],
    capsys: pytest.CaptureFixture[str],
) -> None:
    async def measure(
        sessions: async_sessionmaker[AsyncSession],
    ) -> tuple[list[str], dict[int, float]]:
        exact: dict[UUID, list[UUID]] = {}
        exact_ms: list[float] = []
        for track in QUERY_TRACKS:
            started = time.perf_counter()
            found = await candidates_for(sessions, track, settings, ef_search=40, exact=True)
            exact_ms.append((time.perf_counter() - started) * 1000)
            exact[track] = [c.track_id for c in found]
        for track in QUERY_TRACKS:  # warm the index pages, unmeasured
            await candidates_for(sessions, track, settings, ef_search=settings.similar_ef_search)
        lines = [
            f"### More like this: kNN recall and latency on the seed ({BULK_TRACKS} tracks, "
            f"{len(QUERY_TRACKS)} queries, {settings.similar_candidates} candidates)",
            "",
            "| hnsw.ef_search | recall@10 | recall@100 | kNN p50 ms | kNN p95 ms |",
            "|---|---|---|---|---|",
        ]
        recall_10: dict[int, float] = {}
        for ef_search in EF_SEARCH_VALUES:
            r10: list[float] = []
            r100: list[float] = []
            times: list[float] = []
            for track in QUERY_TRACKS:
                started = time.perf_counter()
                found = await candidates_for(sessions, track, settings, ef_search=ef_search)
                times.append((time.perf_counter() - started) * 1000)
                got = [c.track_id for c in found]
                truth = exact[track]
                r10.append(len(set(got[:10]) & set(truth[:10])) / 10)
                r100.append(len(set(got) & set(truth)) / len(truth))
            recall_10[ef_search] = float(np.mean(r10))
            lines.append(
                f"| {ef_search} | {np.mean(r10):.3f} | {np.mean(r100):.3f} "
                f"| {np.percentile(times, 50):.1f} | {p95(times):.1f} |"
            )
        lines.append(
            f"| exact (seq scan) | 1.000 | 1.000 | {np.percentile(exact_ms, 50):.1f} "
            f"| {p95(exact_ms):.1f} |"
        )
        return lines, recall_10

    lines, recall_10 = with_sessions(catalogue, measure)

    # The endpoint, signed in, as a client calls it (auth, visibility, kNN, MMR, track JSON).
    app, client = api
    listener = create_user(engine)
    headers = bearer(app, listener)
    for track in QUERY_TRACKS[:20]:
        similar_ids(client, track, headers)  # warm the pool and caches
    times: list[float] = []
    for track in QUERY_TRACKS:
        started = time.perf_counter()
        similar_ids(client, track, headers)
        times.append((time.perf_counter() - started) * 1000)
    endpoint_p95 = p95(times)
    lines += [
        "",
        f"`GET /tracks/{{id}}/similar` at hnsw.ef_search = {settings.similar_ef_search}, "
        f"lambda = {settings.similar_mmr_lambda}: p50 {np.percentile(times, 50):.1f} ms, "
        f"p95 {endpoint_p95:.1f} ms, max {max(times):.1f} ms "
        f"(budget p95 < {LATENCY_BUDGET_MS:.0f} ms).",
        "",
        CATALOGUE.get("about", ""),
    ]
    report(capsys, lines)
    assert endpoint_p95 < LATENCY_BUDGET_MS
    assert recall_10[settings.similar_ef_search] >= 0.95


HARD_NOISE = 1.5
HARD_QUERIES = list(range(1, BULK_TRACKS + 1, 50))


def test_recall_on_harder_vectors(
    engine: Engine, settings: Settings, capsys: pytest.CaptureFixture[str]
) -> None:
    """The seed's clusters are easy for HNSW; here 10,000 vectors in 40 clusters with noise
    three times the seed's, so a vector's true neighbours are near-ties among its ~250
    cluster mates. The index alone, no filters: how recall moves with `hnsw.ef_search`."""
    with engine.begin() as connection:
        connection.execute(
            text("CREATE TABLE bench_hard (id int PRIMARY KEY, embedding halfvec(1280) NOT NULL)")
        )
        connection.execute(text("SELECT setseed(0.5)"))
        connection.execute(
            text(
                "WITH centres AS MATERIALIZED ("
                " SELECT c, array_agg(random() * 2 - 1 ORDER BY d) AS v"
                " FROM generate_series(0, 39) c, generate_series(1, 1280) d GROUP BY c)"
                " INSERT INTO bench_hard (id, embedding)"
                " SELECT i, CAST(CAST(ARRAY("
                "  SELECT centres.v[d] + (random() * 2 - 1) * :noise"
                "  FROM generate_series(1, 1280) d ORDER BY d) AS vector) AS halfvec)"
                " FROM generate_series(1, :n) i JOIN centres ON centres.c = i % 40"
            ),
            {"noise": HARD_NOISE, "n": BULK_TRACKS},
        )
        connection.execute(
            text("CREATE INDEX ON bench_hard USING hnsw (embedding halfvec_cosine_ops)")
        )
    with engine.connect() as connection:
        connection.execute(text("ANALYZE bench_hard"))
        connection.commit()

    knn = text(
        "WITH q AS MATERIALIZED (SELECT embedding FROM bench_hard WHERE id = :id)"
        " SELECT b.id, b.embedding <=> (SELECT embedding FROM q) AS distance"
        " FROM bench_hard b WHERE b.id <> :id"
        " ORDER BY b.embedding <=> (SELECT embedding FROM q) LIMIT :k"
    )

    def neighbours(query: int, ef_search: int | None) -> tuple[list[int], float]:
        with engine.connect() as connection:
            # As in `similar.nearest_candidates`: no cached plan across the two modes.
            connection.execute(
                text("SELECT set_config('plan_cache_mode', 'force_custom_plan', true)")
            )
            if ef_search is None:
                connection.execute(text("SELECT set_config('enable_indexscan', 'off', true)"))
            else:
                connection.execute(
                    text(
                        "SELECT set_config('hnsw.ef_search', :ef, true),"
                        " set_config('hnsw.iterative_scan', 'relaxed_order', true)"
                    ),
                    {"ef": str(ef_search)},
                )
            started = time.perf_counter()
            rows = connection.execute(knn, {"id": query, "k": settings.similar_candidates})
            found: list[tuple[float, int]] = [(float(r[1]), int(r[0])) for r in rows]
            elapsed = (time.perf_counter() - started) * 1000
            connection.rollback()
        return [track for _, track in sorted(found)], elapsed

    exact = {query: neighbours(query, None)[0] for query in HARD_QUERIES}
    for query in HARD_QUERIES:
        neighbours(query, settings.similar_ef_search)  # warm the index pages
    lines = [
        f"### kNN recall on harder vectors ({BULK_TRACKS} vectors, 40 clusters, "
        f"noise {HARD_NOISE}, {len(HARD_QUERIES)} queries, top {settings.similar_candidates})",
        "",
        "| hnsw.ef_search | recall@10 | recall@100 | kNN p50 ms | kNN p95 ms |",
        "|---|---|---|---|---|",
    ]
    recall_100: dict[int, float] = {}
    for ef_search in EF_SEARCH_VALUES:
        r10: list[float] = []
        r100: list[float] = []
        times: list[float] = []
        for query in HARD_QUERIES:
            got, elapsed = neighbours(query, ef_search)
            truth = exact[query]
            times.append(elapsed)
            r10.append(len(set(got[:10]) & set(truth[:10])) / 10)
            r100.append(len(set(got) & set(truth)) / len(truth))
        recall_100[ef_search] = float(np.mean(r100))
        lines.append(
            f"| {ef_search} | {np.mean(r10):.3f} | {np.mean(r100):.3f} "
            f"| {np.percentile(times, 50):.1f} | {p95(times):.1f} |"
        )
    report(capsys, lines)
    # More breadth never costs recall on the same data (small dips are HNSW noise).
    assert recall_100[max(EF_SEARCH_VALUES)] >= recall_100[min(EF_SEARCH_VALUES)] - 0.02


# --- filters: last, because they add rows to the catalogue --------------------------------


def copy_embedding(
    engine: Engine, source: UUID, target: UUID, *, model_version: str, jitter: float = 0.0
) -> None:
    """Give `target` the embedding of `source`, plus uniform noise up to ± `jitter`."""
    set_row(
        engine,
        "INSERT INTO track_embeddings_discogs_effnet (track_id, model_version, embedding) "
        "SELECT :target, :mv, CAST(CAST(ARRAY("
        " SELECT x + (random() * 2 - 1) * :jitter"
        " FROM unnest(CAST(CAST(embedding AS vector) AS real[])) WITH ORDINALITY AS u(x, d)"
        " ORDER BY d) AS vector) AS halfvec) "
        "FROM track_embeddings_discogs_effnet WHERE track_id = :source",
        target=target,
        source=source,
        mv=model_version,
        jitter=jitter,
    )


def test_hidden_and_own_tracks_never_appear(
    catalogue: str, engine: Engine, settings: Settings, api: tuple[FastAPI, TestClient]
) -> None:
    """The filters run inside the scan: checked on the exact scan, where nothing is
    approximate, and on the endpoint's HNSW answer. `visible` is one of about 160
    near-duplicates of the query, and HNSW may miss one of those (CI did once), so only the
    exact scan must hold it; the endpoint must still fill its 10 and hold the source."""
    app, client = api
    mv = settings.active_analyzer_version
    source = QUERY_TRACKS[-1]
    viewer = create_user(engine)
    uploader = create_user(engine)
    other = create_user(engine)
    blocked = create_user(engine)
    blocker = create_user(engine)
    banned = create_user(engine)
    block(engine, viewer, blocked)
    block(engine, blocker, viewer)
    set_row(engine, "UPDATE users SET status = 'banned' WHERE id = :id", id=banned)

    query = make_track(engine, uploader)
    copy_embedding(engine, source, query, model_version=mv)
    visible = make_track(engine, other)
    hidden = {
        "own": make_track(engine, viewer),
        "ready": make_track(engine, other, status="ready"),
        "held": make_track(engine, other, status="held_for_review"),
        "removed": make_track(engine, other, status="removed"),
        "private": make_track(engine, other, visibility="private"),
        "blocked by viewer": make_track(engine, blocked),
        "blocks viewer": make_track(engine, blocker),
        "banned owner": make_track(engine, banned),
    }
    for track in [visible, *hidden.values()]:
        copy_embedding(engine, query, track, model_version=mv, jitter=0.001)
    other_version = make_track(engine, other)
    copy_embedding(engine, query, other_version, model_version="another-version")
    # The caller's own tracks flood the neighbourhood: more than the candidates fetched
    # and than ef_search. Without iterative scans the kNN would return only these.
    flood = [make_track(engine, viewer) for _ in range(settings.similar_candidates + 50)]
    for track in flood:
        copy_embedding(engine, query, track, model_version=mv, jitter=0.002)
    with engine.connect() as connection:
        connection.execute(text("ANALYZE track_embeddings_discogs_effnet"))
        connection.commit()

    async def exact_ids(sessions: async_sessionmaker[AsyncSession]) -> list[UUID]:
        found = await candidates_for(
            sessions, query, settings, ef_search=40, exact=True, viewer=viewer
        )
        return [c.track_id for c in found]

    exact = with_sessions(catalogue, exact_ids)
    assert visible in exact[:2] and source in exact[:2], exact[:10]
    for name, track in hidden.items():
        assert track not in exact, name
    assert query not in exact and other_version not in exact
    assert not set(flood) & set(exact)

    headers = bearer(app, viewer)
    got = similar_ids(client, query, headers)
    assert len(got) == 10, "own tracks starved the answer"
    assert source in got
    assert query not in got
    assert other_version not in got
    for name, track in hidden.items():
        assert track not in got, name
    assert not set(flood) & set(got)

    # Signed out, the viewer's published tracks and the blocked users' are visible again
    # (the viewer's at most twice: the per-uploader cap).
    anonymous = set(similar_ids(client, query))
    assert {hidden["blocked by viewer"], hidden["blocks viewer"], visible, source} <= anonymous
    assert 1 <= len(anonymous & {hidden["own"], *flood}) <= PER_UPLOADER
    for name in ("ready", "held", "removed", "private", "banned owner"):
        assert hidden[name] not in anonymous, name


def test_404_for_a_hidden_track_and_empty_without_an_embedding(
    engine: Engine, settings: Settings, api: tuple[FastAPI, TestClient]
) -> None:
    app, client = api
    owner = create_user(engine)
    draft = make_track(engine, owner, status="ready")
    copy_embedding(engine, QUERY_TRACKS[1], draft, model_version=settings.active_analyzer_version)
    assert client.get(f"/tracks/{draft}/similar").status_code == 404
    assert client.get(f"/tracks/{uuid.uuid4()}/similar").status_code == 404
    # The owner may ask for their unpublished track's neighbours.
    assert len(similar_ids(client, draft, bearer(app, owner))) == 10

    # A published track whose analysis is pending or failed (D-051) has no embedding: its
    # own list is empty and it is never anyone's neighbour, whatever the limit.
    bare = make_track(engine, owner)
    assert similar_ids(client, bare) == []
    widest = client.get(f"/tracks/{QUERY_TRACKS[0]}/similar", params={"limit": 20})
    assert bare not in {UUID(item["track"]["id"]) for item in widest.json()["items"]}
    response = client.get(f"/tracks/{QUERY_TRACKS[0]}/similar", params={"limit": 3})
    assert len(response.json()["items"]) == 3
    assert client.get(f"/tracks/{QUERY_TRACKS[0]}/similar", params={"limit": 21}).status_code == 422
