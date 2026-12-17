"""For you on the 10,000-track seed: the offline evaluation and cold start (#25, D-058).

The module uses the same seeded scratch database as the search benchmark, then:

- runs `python -m watify.recs.evaluate` on it: hit-rate@10 of For you on held-out synthetic
  sessions must beat the popularity baseline (the command's exit code), and the report goes
  to the job summary;
- signs up a new user who picks three onboarding genres and checks For you gives 20 tracks
  in those genres, logged as 20 impressions, and measures the endpoint's latency.
"""

import os
import subprocess
import sys
import time
from collections import Counter
from collections.abc import Iterator
from typing import Any
from uuid import UUID

import numpy as np
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text

from tests.conftest import bearer, create_user, make_client, make_settings
from tests.database import needs_database
from tests.integration.conftest import BENCHMARK_TRACKS, BenchmarkCatalogue
from watify import seed
from watify.api import create_app
from watify.recs import evaluate

pytestmark = [needs_database, pytest.mark.benchmark]

GENRES = ["Electronic", "Jazz", "Reggae"]


def report(capsys: pytest.CaptureFixture[str], lines: list[str]) -> None:
    with capsys.disabled():
        print("\n" + "\n".join(lines))
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n\n")


@pytest.fixture(scope="module")
def engine(benchmark_catalogue: BenchmarkCatalogue) -> Iterator[Engine]:
    db = create_engine(benchmark_catalogue.url)
    try:
        yield db
    finally:
        db.dispose()


@pytest.fixture
def new_user(engine: Engine) -> Iterator[UUID]:
    user = create_user(engine)
    try:
        yield user
    finally:
        with engine.begin() as connection:
            connection.execute(text("DELETE FROM users WHERE id = :id"), {"id": user})


def test_the_offline_evaluation_beats_the_popularity_baseline(
    benchmark_catalogue: BenchmarkCatalogue,
    engine: Engine,
    capsys: pytest.CaptureFixture[str],
) -> None:
    def counts() -> tuple[int, int, int]:
        with engine.connect() as connection:
            row = connection.execute(
                text(
                    "SELECT (SELECT count(*) FROM users) AS users,"
                    " (SELECT count(*) FROM listen_events) AS events,"
                    " (SELECT count(*) FROM user_taste) AS tastes"
                )
            ).one()
        return row.users, row.events, row.tastes

    before = counts()
    env = {
        **os.environ,
        "DATABASE_URL": benchmark_catalogue.url,
        "ACTIVE_ANALYZER_VERSION": seed.MODEL_VERSION,
        "ENVIRONMENT": "test",
    }
    started = time.perf_counter()
    done = subprocess.run(
        [
            sys.executable,
            "-m",
            "watify.recs.evaluate",
            "--users",
            str(evaluate.USERS),
            "--no-ablation",
        ],
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )
    elapsed = time.perf_counter() - started
    output = done.stdout
    report(capsys, [output.strip(), "", f"The evaluation took {elapsed:.1f} s."])
    assert done.returncode == 0, output + done.stderr
    assert "| For you |" in output and "| Popularity baseline |" in output
    assert "For you without MMR" not in output
    # Everything ran in one rolled-back transaction.
    assert counts() == before


def test_a_new_user_with_onboarding_genres_gets_twenty_tracks(
    benchmark_catalogue: BenchmarkCatalogue,
    engine: Engine,
    new_user: UUID,
    capsys: pytest.CaptureFixture[str],
) -> None:
    app = create_app(
        make_settings(
            database_url=benchmark_catalogue.url, active_analyzer_version=seed.MODEL_VERSION
        )
    )
    with make_client(app, raise_server_exceptions=False) as client:
        headers = bearer(app, new_user)
        response = client.put("/me/onboarding-genres", json={"genres": GENRES}, headers=headers)
        assert response.status_code == 200, response.text

        got = recommendations(client, headers)
        assert len(got) == 20
        assert all(item["sources"] == ["popular"] for item in got)
        assert {item["track"]["effective"]["genre"] for item in got} <= set(GENRES)
        owners = Counter(item["track"]["owner_id"] for item in got)
        assert max(owners.values()) <= 2
        with engine.connect() as connection:
            shown = connection.execute(
                text(
                    "SELECT track_id FROM rec_impressions WHERE user_id = :u "
                    "AND shelf = 'for_you' ORDER BY position"
                ),
                {"u": new_user},
            ).scalars()
            assert list(shown) == [UUID(item["track"]["id"]) for item in got]

        # Latency of the shelf, signed in, through the test client (20 tracks with JSON).
        times: list[float] = []
        for _ in range(30):
            started = time.perf_counter()
            recommendations(client, headers)
            times.append((time.perf_counter() - started) * 1000)
        report(
            capsys,
            [
                "`GET /me/recommendations?shelf=for_you` for a new user with three onboarding "
                f"genres on {BENCHMARK_TRACKS} tracks (20 items): "
                f"p50 {np.percentile(times, 50):.1f} ms, p95 {np.percentile(times, 95):.1f} ms."
            ],
        )


def recommendations(client: TestClient, headers: dict[str, str]) -> list[dict[str, Any]]:
    response = client.get("/me/recommendations", params={"shelf": "for_you"}, headers=headers)
    assert response.status_code == 200, response.text
    items: list[dict[str, Any]] = response.json()["items"]
    return items
