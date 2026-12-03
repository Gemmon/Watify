"""Keyset (cursor) pagination shared by every list that can grow (plan.md § 2).

A list endpoint:

1. takes `PageParams` as a dependency (`cursor`, `limit`);
2. orders its query by a unique key, for example `(created_at, id)`, all in one direction;
3. adds `keyset_after(columns, decode_cursor(...), descending=...)` when a cursor came in;
4. fetches `limit + 1` rows and returns `build_page(rows, limit, key=...)`.

The cursor is opaque to clients: base64url of a JSON array with the key of the last item.
"""

import base64
import binascii
import json
from collections.abc import Callable, Sequence
from datetime import datetime
from typing import Annotated, Any, Final
from uuid import UUID

from fastapi import Query
from pydantic import BaseModel, Field
from sqlalchemy import ColumnElement, tuple_

from watify.api.problems import ProblemError

DEFAULT_LIMIT: Final = 20
MAX_LIMIT: Final = 100
MAX_CURSOR_LENGTH: Final = 512

type CursorValue = str | int | float | bool | datetime | UUID | None


class Page[T](BaseModel):
    """One page of a list. `next_cursor` is null on the last page."""

    items: list[T]
    next_cursor: str | None = Field(
        default=None, description="Pass as `cursor` to get the next page; null at the end"
    )


class PageParams(BaseModel):
    cursor: str | None = None
    limit: int = DEFAULT_LIMIT


def page_params(
    cursor: Annotated[
        str | None,
        Query(max_length=MAX_CURSOR_LENGTH, description="`next_cursor` from the previous page"),
    ] = None,
    limit: Annotated[int, Query(ge=1, le=MAX_LIMIT, description="Items per page")] = DEFAULT_LIMIT,
) -> PageParams:
    return PageParams(cursor=cursor, limit=limit)


def encode_cursor(values: Sequence[CursorValue]) -> str:
    raw = json.dumps([_to_json(v) for v in values], separators=(",", ":"))
    return base64.urlsafe_b64encode(raw.encode()).decode().rstrip("=")


def decode_cursor(cursor: str, types: Sequence[type]) -> list[Any]:
    """Decode a cursor into values of the given types, or answer 400 if it is not valid."""
    try:
        padded = cursor + "=" * (-len(cursor) % 4)
        values: object = json.loads(base64.urlsafe_b64decode(padded.encode()))
        if not isinstance(values, list) or len(values) != len(types):  # pyright: ignore[reportUnknownArgumentType]
            raise ValueError("cursor has the wrong shape")
        return [_from_json(v, t) for v, t in zip(values, types, strict=True)]  # pyright: ignore[reportUnknownVariableType, reportUnknownArgumentType]
    except (ValueError, TypeError, binascii.Error, UnicodeDecodeError) as exc:
        raise ProblemError(400, "The cursor is not valid.") from exc


def keyset_after(
    columns: Sequence[ColumnElement[Any]], values: Sequence[Any], *, descending: bool = False
) -> ColumnElement[bool]:
    """Rows strictly after `values` in the order of `columns` (row-value comparison)."""
    left = tuple_(*columns)
    right = tuple_(*values)
    return left < right if descending else left > right


def build_page[T](
    rows: Sequence[T], limit: int, key: Callable[[T], Sequence[CursorValue]]
) -> Page[T]:
    """Turn `limit + 1` fetched rows into a page; the extra row only signals that more exist."""
    items = list(rows[:limit])
    next_cursor = encode_cursor(key(items[-1])) if len(rows) > limit and items else None
    return Page[T](items=items, next_cursor=next_cursor)


def _to_json(value: CursorValue) -> str | int | float | bool | None:
    if isinstance(value, datetime):
        return value.isoformat()
    if isinstance(value, UUID):
        return str(value)
    return value


def _from_json(value: object, type_: type) -> Any:
    if type_ is datetime:
        if not isinstance(value, str):
            raise TypeError("expected an ISO timestamp")
        return datetime.fromisoformat(value)
    if type_ is UUID:
        if not isinstance(value, str):
            raise TypeError("expected a UUID string")
        return UUID(value)
    if type_ is int and isinstance(value, bool):
        raise TypeError("expected an integer")
    if not isinstance(value, type_):
        raise TypeError(f"expected {type_.__name__}")
    return value
