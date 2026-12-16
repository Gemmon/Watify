"""Shared fixtures for the 10,000-track search and For you benchmarks."""

import time
from collections.abc import Iterator
from dataclasses import dataclass

import pytest
from alembic import command
from sqlalchemy import create_engine, text

from tests.database import alembic_config, scratch_database
from watify import seed

BENCHMARK_TRACKS = 10_000


@dataclass(frozen=True)
class BenchmarkCatalogue:
    url: str
    seed_seconds: float


@pytest.fixture(scope="session")
def benchmark_catalogue() -> Iterator[BenchmarkCatalogue]:
    """Migrate and seed once; drop the scratch database after both modules finish."""
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        engine = create_engine(url)
        try:
            started = time.perf_counter()
            with engine.begin() as connection:
                seed.seed(connection, extra_tracks=BENCHMARK_TRACKS)
            seed_seconds = time.perf_counter() - started
            # The planner needs row statistics, as it gets from autovacuum in production.
            with engine.connect().execution_options(isolation_level="AUTOCOMMIT") as connection:
                connection.execute(text("ANALYZE"))
        finally:
            engine.dispose()
        yield BenchmarkCatalogue(url, seed_seconds)
