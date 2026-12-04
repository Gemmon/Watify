"""Listen event rules that need no database (#18, D-042)."""

import uuid
from typing import Any

import pytest
from pydantic import ValidationError

from tests.conftest import make_settings
from watify import queue
from watify.api import create_app
from watify.api.routers.engagement import ListenEvent
from watify.domain.listens import PLAY_THRESHOLD_MS, counts_as_play, is_valid_source


def body(**overrides: Any) -> dict[str, Any]:
    values: dict[str, Any] = {
        "client_event_id": str(uuid.uuid4()),
        "track_id": str(uuid.uuid4()),
        "event": "start",
        "position_ms": 0,
        "source": "track",
        "occurred_at": "2026-12-04T10:00:00Z",
    }
    values.update(overrides)
    return values


def test_a_play_counts_from_thirty_seconds() -> None:
    assert PLAY_THRESHOLD_MS == 30_000
    assert not counts_as_play(None)
    assert not counts_as_play(29_999)
    assert counts_as_play(30_000)


@pytest.mark.parametrize(
    ("source", "valid"),
    [
        ("search", True),
        ("playlist", True),
        ("feed", True),
        ("track", True),
        ("recs:for_you", True),
        ("recs:more_like_this", True),
        ("recs:", False),
        ("recs:other", False),
        ("radio", False),
        ("search\n", False),
    ],
)
def test_sources(source: str, valid: bool) -> None:
    assert is_valid_source(source) is valid


def test_start_and_end_shapes() -> None:
    ListenEvent.model_validate(body())
    ListenEvent.model_validate(body(event="end", listened_ms=1000, reason="stop"))
    for bad in (
        body(event="end"),
        body(event="end", listened_ms=1000),
        body(event="end", reason="stop"),
        body(listened_ms=1000),
        body(reason="stop"),
        body(occurred_at="2026-12-04T10:00:00"),
    ):
        with pytest.raises(ValidationError):
            ListenEvent.model_validate(bad)


def test_the_nightly_job_is_registered_and_periodic() -> None:
    assert queue.find_task("listens.nightly").queue == queue.QUEUE
    assert "listens.nightly" in {job.kind for job in queue.PERIODIC_JOBS}


def test_the_engagement_routes_are_in_the_api() -> None:
    paths = create_app(make_settings()).openapi()["paths"]
    assert set(paths["/tracks/{track_id}/like"]) == {"put", "delete"}
    assert "get" in paths["/me/likes"]
    assert "post" in paths["/listens"]
