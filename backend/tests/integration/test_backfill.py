"""Backfill of a new analyzer version beside the active one (#13, D-060).

A fake analyzer v2 runs over seeded tracks that already have v1 rows and embeddings. v1 and v2
rows coexist; `ACTIVE_ANALYZER_VERSION` decides what the shared read helper
(`watify.analysis.reads`), browse, search and the recommendation queries return.
"""

import os
from collections.abc import Iterator
from dataclasses import dataclass, replace
from pathlib import Path
from typing import Any
from uuid import UUID

import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text

from tests.conftest import bearer, create_user, make_admin, make_client, make_settings
from tests.database import alembic_config, needs_database, scratch_database
from tests.fake_analyzer import FakeAnalyzer, fake_result
from tests.integration.test_analysis import run, sessions_for
from tests.integration.test_search import add_track, new_user
from watify.analysis.backlog import remaining
from watify.analysis.base import StyleScore
from watify.analysis.reads import active_version, analysis_for_tracks
from watify.analysis.registry import ANALYZERS
from watify.domain.tracks import ORIGINAL_DELETED
from watify.recs import similar
from watify.tracks.analyze import AnalysisRecord, analysis_record, record_analysis, record_failure
from watify.tracks.backfill import BatchResult, backfill_batch

pytestmark = needs_database

TRACKS = 4


class FakeStreamAnalyser:
    """A `StreamAnalyser` running fake analyzer v2 (jazz, 90 BPM); `broken` tracks raise."""

    def __init__(self, broken: set[UUID] | None = None) -> None:
        result = replace(fake_result(bpm=90.0), styles=(StyleScore("Jazz", "Bebop", 0.9),))
        self.analyzer = FakeAnalyzer(model_version="2", result=result)
        self.broken = broken or set()
        self.seen: list[UUID] = []

    async def analyse(self, track_id: UUID, loudness_lufs: float | None) -> AnalysisRecord:
        self.seen.append(track_id)
        if track_id in self.broken:
            raise FileNotFoundError("the stream is missing")
        return analysis_record(self.analyzer, Path("stream.m4a"), loudness_lufs)


@dataclass(frozen=True)
class World:
    db: Engine
    url: str
    tracks: list[UUID]


@pytest.fixture(scope="module")
def world() -> Iterator[World]:
    if "TEST_DATABASE_URL" not in os.environ:
        pytest.skip("needs TEST_DATABASE_URL (Postgres + pgvector)")
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        engine = create_engine(url)
        owner = new_user(engine, "Backfill Owner")
        tracks = [add_track(engine, owner, f"Backfilled {n}") for n in range(TRACKS)]
        v1 = analysis_record(FakeAnalyzer(), Path("original"), None)

        async def store_v1() -> None:
            async with sessions_for(url) as sessions, sessions() as session:
                for track in tracks:
                    await record_analysis(session, track, v1)
                await session.commit()

        run(store_v1())
        yield World(engine, url, tracks)
        engine.dispose()


def broken_track(world: World) -> UUID:
    """The track the backfill fails on: the last by id, so it is in the last batch."""
    return max(world.tracks)


def rows_per_version(world: World, table: str) -> dict[str, int]:
    with world.db.connect() as connection:
        # Only the constant table names of this file are interpolated.
        # nosemgrep: avoid-sqlalchemy-text
        query = text(f"SELECT model_version, count(*) AS n FROM {table} GROUP BY 1")
        rows = connection.execute(query).all()
    return {row.model_version: row.n for row in rows}


def backfill(world: World, analyser: FakeStreamAnalyser, batch_size: int) -> BatchResult:
    async def go() -> BatchResult:
        async with sessions_for(world.url) as sessions:
            return await backfill_batch(sessions, analyser, "2", batch_size, active_version="1")

    return run(go())


def test_backfill_runs_in_batches_and_leaves_v1_beside_v2(world: World) -> None:
    analyser = FakeStreamAnalyser(broken={broken_track(world)})
    assert rows_per_version(world, "track_analysis") == {"1": TRACKS}

    # A direct analysis tried the missing original. The stream can still supply version 2.
    async def record_missing_original() -> None:
        async with sessions_for(world.url) as sessions, sessions() as session:
            await record_failure(session, min(world.tracks), "2", 0, ORIGINAL_DELETED)
            await session.commit()

    run(record_missing_original())
    first = backfill(world, analyser, batch_size=2)
    assert first == BatchResult(analysed=2, failed=0, remaining=2)
    # Resumed: the next run continues with the tracks that have nothing of version 2.
    second = backfill(world, analyser, batch_size=2)
    assert second == BatchResult(analysed=1, failed=1, remaining=0)
    # Idempotent: nothing is left, so nothing is read or written again.
    seen = len(analyser.seen)
    assert backfill(world, analyser, batch_size=2) == BatchResult(0, 0, 0)
    assert len(analyser.seen) == seen

    assert rows_per_version(world, "track_analysis") == {"1": TRACKS, "2": TRACKS - 1}
    assert rows_per_version(world, "track_embeddings_discogs_effnet") == {
        "1": TRACKS,
        "2": TRACKS - 1,
    }
    assert rows_per_version(world, "track_analysis_failures") == {"2": 1}

    async def left() -> int:
        async with sessions_for(world.url) as sessions, sessions() as session:
            return await remaining(session, "2")

    assert run(left()) == 0


def test_active_version_picks_what_the_helper_browse_and_search_return(
    world: World, monkeypatch: pytest.MonkeyPatch
) -> None:
    ids = [t for t in world.tracks if t != broken_track(world)]  # it has no version 2 row
    found: dict[str, Any] = {}
    for version in ("1", "2"):
        monkeypatch.setenv("ACTIVE_ANALYZER_VERSION", version)
        settings = make_settings(database_url=world.url)
        assert active_version(settings) == version

        async def read(settings: Any = settings) -> Any:
            async with sessions_for(world.url) as sessions, sessions() as session:
                return await analysis_for_tracks(session, ids, active_version(settings))

        analyses = run(read())
        assert set(analyses) == set(ids)
        assert {a.top_genre for a in analyses.values()} == {
            "Electronic" if version == "1" else "Jazz"
        }
        assert {a.bpm for a in analyses.values()} == {124.0 if version == "1" else 90.0}

        app: FastAPI = create_app_for(settings)
        with make_client(app) as client:
            genres = {g["genre"]: g["track_count"] for g in client.get("/genres").json()["genres"]}
            listed = client.get("/tracks", params={"genre": "Jazz", "limit": 100}).json()["items"]
            searched = client.get("/search", params={"genre": "jazz", "limit": 100}).json()[
                "tracks"
            ]["items"]
        found[version] = (
            genres,
            {UUID(i["id"]) for i in listed},
            {UUID(i["id"]) for i in searched},
        )

    genres_v1, jazz_v1, search_v1 = found["1"]
    genres_v2, jazz_v2, search_v2 = found["2"]
    assert genres_v1["Electronic"] == TRACKS and genres_v1["Jazz"] == 0
    assert genres_v2["Jazz"] == TRACKS - 1 and genres_v2["Electronic"] == 0
    assert jazz_v1 == set() and search_v1 == set()
    assert jazz_v2 == set(ids) == search_v2


def test_recommendation_queries_read_the_requested_version(world: World) -> None:
    async def neighbours(version: str) -> list[similar.Candidate]:
        async with sessions_for(world.url) as sessions, sessions() as session:
            return await similar.nearest_candidates(
                session,
                next(t for t in world.tracks if t != broken_track(world)),
                None,
                model_version=version,
                candidates=10,
                ef_search=40,
            )

    assert len(run(neighbours("1"))) == TRACKS - 1
    assert len(run(neighbours("2"))) == TRACKS - 2  # the failed track has no version 2 vector
    assert run(neighbours("3")) == []


def create_app_for(settings: Any) -> FastAPI:
    from watify.api import create_app

    return create_app(settings)


def post_backfill(client: TestClient, headers: dict[str, str], **body: Any) -> Any:
    return client.post("/admin/analysis/backfill", json=body, headers=headers)


def test_admin_starts_the_backfill_and_nobody_else_can(
    world: World, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setitem(ANALYZERS, "9", lambda _: FakeAnalyzer(model_version="9"))
    app = create_app_for(make_settings(database_url=world.url))
    admin, user = make_admin(world.db), create_user(world.db)
    with make_client(app) as client:
        assert client.post("/admin/analysis/backfill", json={"version": "9"}).status_code == 401
        assert post_backfill(client, bearer(app, user), version="9").status_code == 403
        headers = bearer(app, admin)
        assert post_backfill(client, headers, version="nope").status_code == 422
        assert post_backfill(client, headers, version="9", batch_size=0).status_code == 422

        started = post_backfill(client, headers, version="9", batch_size=25)
        assert started.status_code == 202, started.text
        body = started.json()
        assert body["remaining"] == TRACKS and body["batch_size"] == 25
        assert isinstance(body["job_id"], int)
        # A second call while the job waits adds nothing (one waiting job per version).
        again = post_backfill(client, headers, version="9")
        assert again.status_code == 202 and again.json()["job_id"] is None
    with world.db.connect() as connection:
        jobs = connection.execute(
            text(
                "SELECT args FROM procrastinate_jobs WHERE task_name = 'analysis.backfill' "
                "AND status = 'todo'"
            )
        ).all()
    assert [job.args for job in jobs] == [{"version": "9", "batch_size": 25}]
