"""Search query building and parameter handling, without a database (#22, D-049)."""

import re
from datetime import datetime
from uuid import UUID

import pytest
from fastapi.testclient import TestClient

from tests.conftest import make_client, make_settings
from watify.api import create_app
from watify.search.service import (
    KEY_PATTERN,
    Filters,
    KeyFilter,
    Sort,
    build_search_sql,
    cursor_types,
    effective_sort,
    parse_key,
)


@pytest.mark.parametrize(
    ("value", "notes", "scale"),
    [
        ("A", ("a",), None),
        ("c#", ("c#", "db"), None),
        ("Bb", ("bb", "a#"), None),
        ("bb", ("bb", "a#"), None),
        ("B", ("b",), None),
        ("F# minor", ("f#", "gb"), "minor"),
        ("  eb   MAJOR ", ("eb", "d#"), "major"),
    ],
)
def test_parse_key(value: str, notes: tuple[str, ...], scale: str | None) -> None:
    assert parse_key(value) == KeyFilter(notes=notes, scale=scale)
    assert re.fullmatch(KEY_PATTERN, value)


@pytest.mark.parametrize("value", ["", "H", "BB", "C##", "A minorr", "A dorian", "major"])
def test_parse_key_rejects(value: str) -> None:
    with pytest.raises(ValueError, match="not a musical key"):
        parse_key(value)
    assert not re.fullmatch(KEY_PATTERN, value)


def test_relevance_without_a_query_is_newest_first() -> None:
    assert effective_sort(Sort.RELEVANCE, None) is Sort.NEW
    assert effective_sort(Sort.RELEVANCE, "techno") is Sort.RELEVANCE
    assert effective_sort(Sort.POPULAR, None) is Sort.POPULAR


def test_cursor_types_follow_the_sort() -> None:
    assert cursor_types(Sort.RELEVANCE) == [float, UUID]
    assert cursor_types(Sort.NEW) == [datetime, UUID]
    assert cursor_types(Sort.POPULAR) == [int, UUID]


def test_user_values_are_never_in_the_sql() -> None:
    filters = Filters(
        genre="x'; DROP TABLE tracks; --",
        style="y",
        bpm_min=100,
        bpm_max=130,
        key=parse_key("A minor"),
    )
    sql, params = build_search_sql(
        Sort.RELEVANCE, with_query=True, filters=filters, with_cursor=True
    )
    assert "DROP TABLE" not in sql
    assert params["genre"] == "x'; DROP TABLE tracks; --"
    for name in ("genre", "style", "bpm_min", "bpm_max", "key_note_0", "key_scale"):
        assert f":{name}" in sql
    assert ":cursor_key" in sql
    assert "WITH candidates AS" in sql


def test_filter_only_search_has_no_candidate_set() -> None:
    sql, params = build_search_sql(
        Sort.NEW, with_query=False, filters=Filters(genre="Jazz"), with_cursor=False
    )
    assert "candidates" not in sql
    assert ":q" not in sql
    assert params == {"genre": "Jazz"}
    assert "t.status = 'published'" in sql


def test_search_is_public_and_validates_its_input() -> None:
    app = create_app(make_settings())
    with make_client(app, raise_server_exceptions=False) as client:
        assert_bad(client, {"bpm_min": "0"})
        assert_bad(client, {"bpm_max": "500"})
        assert_bad(client, {"key": "H flat"})
        assert_bad(client, {"sort": "loudest"})
        assert_bad(client, {"q": "x" * 201})
        too_wide = client.get("/search", params={"bpm_min": "130", "bpm_max": "100"})
        assert too_wide.status_code == 422
        assert too_wide.headers["content-type"].startswith("application/problem+json")


def assert_bad(client: TestClient, params: dict[str, str]) -> None:
    response = client.get("/search", params=params)
    assert response.status_code == 422, params
