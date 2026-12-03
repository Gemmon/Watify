from datetime import UTC, datetime
from uuid import UUID

import pytest
from sqlalchemy import Column, DateTime, MetaData, Table, Uuid, select
from sqlalchemy.dialects import postgresql

from watify.api.pagination import Page, build_page, decode_cursor, encode_cursor, keyset_after
from watify.api.problems import ProblemError

STAMP = datetime(2026, 12, 3, 10, 30, tzinfo=UTC)
ID = UUID("01938f2e-7c1a-7000-8000-000000000001")


def test_cursor_round_trips_typed_values() -> None:
    cursor = encode_cursor([STAMP, ID, 7, "x"])

    assert "=" not in cursor
    assert decode_cursor(cursor, [datetime, UUID, int, str]) == [STAMP, ID, 7, "x"]


@pytest.mark.parametrize(
    ("cursor", "types"),
    [
        ("not base64 !!", [int]),
        (encode_cursor([1, 2]), [int]),  # wrong length
        (encode_cursor(["a"]), [int]),  # wrong type
        (encode_cursor([True]), [int]),  # bool is not an int here
        (encode_cursor(["yesterday"]), [datetime]),
        (encode_cursor(["nope"]), [UUID]),
        ("e30", [int]),  # base64 of {}: not a list
    ],
)
def test_bad_cursor_is_400_problem(cursor: str, types: list[type]) -> None:
    with pytest.raises(ProblemError) as caught:
        decode_cursor(cursor, types)

    assert caught.value.status == 400


def test_build_page_sets_next_cursor_only_when_more_rows_exist() -> None:
    rows = [(1, "a"), (2, "b"), (3, "c")]

    first = build_page(rows, 2, key=lambda row: [row[0]])
    last = build_page(rows[:2], 2, key=lambda row: [row[0]])

    assert first.items == [(1, "a"), (2, "b")]
    assert first.next_cursor is not None
    assert decode_cursor(first.next_cursor, [int]) == [2]
    assert last.next_cursor is None
    empty: list[tuple[int, str]] = []
    assert build_page(empty, 2, key=lambda row: [row[0]]).model_dump() == {
        "items": [],
        "next_cursor": None,
    }


def test_page_schema_has_items_and_next_cursor() -> None:
    schema = Page[int].model_json_schema()

    assert set(schema["properties"]) == {"items", "next_cursor"}
    assert schema["required"] == ["items"]


def test_keyset_after_compiles_to_row_value_comparison() -> None:
    tracks = Table(
        "tracks", MetaData(), Column("created_at", DateTime(timezone=True)), Column("id", Uuid)
    )
    columns = [tracks.c.created_at, tracks.c.id]
    stmt = select(tracks).where(keyset_after(columns, [STAMP, ID], descending=True))

    sql = str(stmt.compile(dialect=postgresql.dialect()))  # pyright: ignore[reportUnknownMemberType]

    row_values = "(%(param_1)s::TIMESTAMP WITH TIME ZONE, %(param_2)s::UUID)"
    assert f"WHERE (tracks.created_at, tracks.id) < {row_values}" in sql
    ascending = select(tracks).where(keyset_after(columns, [STAMP, ID]))
    assert ") > (" in str(ascending.compile(dialect=postgresql.dialect()))  # pyright: ignore[reportUnknownMemberType]
