"""Search latency over 10,000 seeded tracks: p95 under 200 ms (#22, D-049).

Seeds a scratch database with the seed's bulk tracks (`python -m watify.seed --tracks 10000`
does the same), runs `ANALYZE` as autovacuum would, then times `GET /search` end to end
(query, page of 20 tracks with their analysis and media lookups, users section) for typical
inputs: words in a title, artist or tag, typos in each, filters alone, words with filters, a
second page and no query. The report (timings and `EXPLAIN (ANALYZE, BUFFERS)` of the tracks
query for each scenario) is printed to the test log and appended to the job summary in CI; the
numbers in docs/architecture/search.md come from it.
"""

import math
import os
import statistics
import time
from collections.abc import Iterator
from dataclasses import dataclass, field
from typing import Any

import pytest
from alembic import command
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text

from tests.conftest import make_client, make_settings
from tests.database import alembic_config, needs_database, scratch_database
from watify.api import create_app
from watify.search import service
from watify.seed import MODEL_VERSION, seed

pytestmark = [needs_database, pytest.mark.benchmark]

TRACKS = 10_000
BUDGET_MS = 200.0
RUNS = 40  # requests per scenario after one warm-up pass
LIMIT = 20


@dataclass(frozen=True)
class Scenario:
    name: str
    variants: list[dict[str, Any]]
    explain: bool = True


SCENARIOS = [
    Scenario(
        "words in a title",
        [{"q": q} for q in ("midnight", "velvet dreams", "neon highway", "silent echoes")],
    ),
    Scenario("a common word", [{"q": "dreams"}, {"q": "fire"}]),
    Scenario("artist name", [{"q": q} for q in ("nova collective", "atlas project", "ember")]),
    Scenario("tag", [{"q": q} for q in ("lofi", "acoustic", "club night")]),
    Scenario("genre and style words", [{"q": "techno"}, {"q": "jazz fusion"}], explain=False),
    Scenario("typo in a title", [{"q": q} for q in ("midngiht", "velvte dreams", "noen highway")]),
    Scenario("typo in an artist", [{"q": q} for q in ("nova colective", "atlsa project")]),
    Scenario("typo, swapped letters", [{"q": "tehcno"}]),
    Scenario(
        "filters only",
        [
            {"genre": "Electronic", "style": "Techno", "bpm_min": 120, "bpm_max": 130},
            {"genre": "Jazz", "sort": "popular"},
            {"key": "A minor", "sort": "new"},
        ],
    ),
    Scenario(
        "words with filters",
        [
            {"q": "dreams", "genre": "Rock", "bpm_min": 90, "bpm_max": 140},
            {"q": "night", "style": "House", "sort": "popular"},
            {"q": "echoes", "key": "C", "sort": "new"},
        ],
    ),
    Scenario("typo with filters", [{"q": "midngiht", "genre": "Pop", "bpm_min": 80}]),
    Scenario("no query, newest", [{}]),
]


@dataclass
class Result:
    scenario: Scenario
    samples_ms: list[float] = field(default_factory=lambda: [])
    items: int = 0

    @property
    def p95(self) -> float:
        ordered = sorted(self.samples_ms)
        return ordered[math.ceil(0.95 * len(ordered)) - 1]


@dataclass(frozen=True)
class Bench:
    db: Engine
    client: TestClient
    seed_seconds: float


@pytest.fixture(scope="module")
def bench() -> Iterator[Bench]:
    if "TEST_DATABASE_URL" not in os.environ:
        pytest.skip("needs TEST_DATABASE_URL (Postgres + pgvector)")
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        engine = create_engine(url)
        started = time.perf_counter()
        with engine.begin() as connection:
            seed(connection, extra_tracks=TRACKS)
        seed_seconds = time.perf_counter() - started
        # What autovacuum's analyze does in production: the planner needs row statistics.
        with engine.connect().execution_options(isolation_level="AUTOCOMMIT") as connection:
            connection.execute(text("ANALYZE"))
        app = create_app(make_settings(database_url=url))
        with make_client(app) as client:
            yield Bench(engine, client, seed_seconds)
        engine.dispose()


def timed_search(client: TestClient, params: dict[str, Any]) -> tuple[float, int]:
    started = time.perf_counter()
    response = client.get("/search", params={**params, "limit": LIMIT})
    elapsed_ms = (time.perf_counter() - started) * 1000
    assert response.status_code == 200, response.text
    return elapsed_ms, len(response.json()["tracks"]["items"])


def explain(db: Engine, params: dict[str, Any]) -> str:
    """EXPLAIN (ANALYZE, BUFFERS) of the tracks query for a request without a viewer."""
    sql, bound = service.prepare_search(
        viewer_id=None,
        query=params.get("q"),
        filters=service.Filters(
            genre=params.get("genre"),
            style=params.get("style"),
            bpm_min=params.get("bpm_min"),
            bpm_max=params.get("bpm_max"),
            key=service.parse_key(params["key"]) if "key" in params else None,
        ),
        sort=service.Sort(params.get("sort", "relevance")),
        after=None,
        limit=LIMIT + 1,
        model_version=MODEL_VERSION,
    )
    with db.begin() as connection:
        connection.execute(
            text("SELECT set_config('pg_trgm.word_similarity_threshold', :value, true)"),
            {"value": str(service.TYPO_THRESHOLD)},
        )
        # Only constants and fixed fragments are interpolated; user values are bound.
        # nosemgrep: avoid-sqlalchemy-text
        plan = connection.execute(text("EXPLAIN (ANALYZE, BUFFERS) " + sql), bound)
        return "\n".join(row[0] for row in plan)


def describe(params: dict[str, Any]) -> str:
    return " ".join(f"{key}={value!r}" for key, value in params.items()) or "(no parameters)"


def test_p95_is_under_200_ms_over_10000_tracks(
    bench: Bench, capsys: pytest.CaptureFixture[str]
) -> None:
    with bench.db.connect() as connection:
        total = connection.execute(text("SELECT count(*) FROM tracks")).scalar_one()
    assert total >= TRACKS

    results: list[Result] = []
    for scenario in SCENARIOS:
        result = Result(scenario)
        for variant in scenario.variants:  # warm-up: caches, plan cache, connection pool
            timed_search(bench.client, variant)
        for run in range(RUNS):
            variant = scenario.variants[run % len(scenario.variants)]
            elapsed_ms, items = timed_search(bench.client, variant)
            result.samples_ms.append(elapsed_ms)
            result.items = max(result.items, items)
        results.append(result)

    # A second page: the cursor of the first, for a word with many matches.
    first = bench.client.get("/search", params={"q": "dreams", "limit": LIMIT}).json()
    cursor = first["tracks"]["next_cursor"]
    assert cursor
    page_two = Result(Scenario("second page", [{"q": "dreams", "cursor": cursor}], explain=False))
    for _ in range(RUNS + 1):
        elapsed_ms, items = timed_search(bench.client, {"q": "dreams", "cursor": cursor})
        page_two.samples_ms.append(elapsed_ms)
        page_two.items = max(page_two.items, items)
    page_two.samples_ms.pop(0)
    results.append(page_two)

    everything = [ms for result in results for ms in result.samples_ms]
    overall_p95 = sorted(everything)[math.ceil(0.95 * len(everything)) - 1]

    lines = [
        "",
        f"Search benchmark: {total} tracks (seeded in {bench.seed_seconds:.1f} s), "
        f"{RUNS} requests per scenario, page size {LIMIT}, budget p95 < {BUDGET_MS:.0f} ms",
        "",
        "| Scenario | Items | p50 ms | p95 ms | max ms |",
        "|---|---|---|---|---|",
    ]
    for result in results:
        median = statistics.median(result.samples_ms)
        lines.append(
            f"| {result.scenario.name} | {result.items} | {median:.1f} "
            f"| {result.p95:.1f} | {max(result.samples_ms):.1f} |"
        )
    lines.append(
        f"| all {len(everything)} requests | | {statistics.median(everything):.1f} "
        f"| {overall_p95:.1f} | {max(everything):.1f} |"
    )
    for result in results:
        if result.scenario.explain:
            params = result.scenario.variants[0]
            lines += ["", f"EXPLAIN (ANALYZE, BUFFERS) for {describe(params)}", "", "```"]
            lines += explain(bench.db, params).splitlines()
            lines.append("```")
    report = "\n".join(lines)

    with capsys.disabled():  # show the report in the CI log even when every test passes
        print(report)
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a", encoding="utf-8") as handle:
            handle.write(report + "\n")

    for result in results:
        assert result.items > 0, f"{result.scenario.name} found nothing, so it measured nothing"
        assert result.p95 < BUDGET_MS, f"{result.scenario.name}: p95 {result.p95:.1f} ms"
    assert overall_p95 < BUDGET_MS
