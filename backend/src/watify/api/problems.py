"""RFC 9457 problem details: every error the API returns is application/problem+json.

Members: the standard `type`, `title`, `status`, `detail` and `instance`, plus the
extension `request_id` on every problem and `errors` on validation problems (422).
`type` stays `about:blank` unless a problem needs its own documented URI; such URIs
live under PROBLEM_TYPE_BASE.
"""

import logging
from collections.abc import Mapping, Sequence
from http import HTTPStatus
from typing import Any

from fastapi import FastAPI, Request
from fastapi.encoders import jsonable_encoder
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy.exc import DataError
from starlette.exceptions import HTTPException as StarletteHTTPException

PROBLEM_MEDIA_TYPE = "application/problem+json"
PROBLEM_TYPE_BASE = "https://watify.app/problems/"

logger = logging.getLogger("watify.api")


class ValidationIssue(BaseModel):
    loc: list[str | int]
    msg: str
    type: str


class Problem(BaseModel):
    """An RFC 9457 problem details object."""

    model_config = ConfigDict(extra="allow")

    type: str = Field(default="about:blank", description="URI identifying the problem type")
    title: str = Field(description="Short summary of the problem type")
    status: int = Field(description="HTTP status code")
    detail: str | None = Field(default=None, description="Explanation of this occurrence")
    instance: str | None = Field(default=None, description="Request path of this occurrence")
    request_id: str | None = Field(default=None, description="Request id, also in X-Request-ID")
    errors: list[ValidationIssue] | None = Field(
        default=None, description="Validation problems (422 only)"
    )


class ProblemError(Exception):
    """Raise anywhere in a request to answer with a problem+json response."""

    def __init__(
        self,
        status: int,
        detail: str | None = None,
        *,
        type_: str = "about:blank",
        title: str | None = None,
        headers: Mapping[str, str] | None = None,
        extensions: Mapping[str, Any] | None = None,
    ) -> None:
        super().__init__(detail or str(status))
        self.status = status
        self.detail = detail
        self.type = type_
        self.title = title or _phrase(status)
        self.headers = dict(headers or {})
        self.extensions = dict(extensions or {})


def problem_responses(*statuses: int) -> dict[int | str, dict[str, Any]]:
    """OpenAPI `responses` entries documenting problem+json bodies for the given statuses."""
    return {
        status: {
            "description": _phrase(status),
            "content": {PROBLEM_MEDIA_TYPE: {"schema": {"$ref": "#/components/schemas/Problem"}}},
        }
        for status in statuses
    }


def problem_response(
    request: Request,
    status: int,
    *,
    detail: str | None = None,
    type_: str = "about:blank",
    title: str | None = None,
    headers: Mapping[str, str] | None = None,
    extensions: Mapping[str, Any] | None = None,
) -> JSONResponse:
    body: dict[str, Any] = {
        "type": type_,
        "title": title or _phrase(status),
        "status": status,
        "instance": request.url.path,
    }
    if detail is not None:
        body["detail"] = detail
    request_id = request_id_of(request)
    if request_id is not None:
        body["request_id"] = request_id
    if extensions:
        body.update({k: v for k, v in extensions.items() if k not in body})
    return JSONResponse(
        jsonable_encoder(body),
        status_code=status,
        media_type=PROBLEM_MEDIA_TYPE,
        headers=dict(headers or {}),
    )


def request_id_of(request: Request) -> str | None:
    state: Mapping[str, Any] = request.scope.get("state", {})
    value = state.get("request_id")
    return value if isinstance(value, str) else None


def install_problem_handlers(app: FastAPI) -> None:
    app.add_exception_handler(ProblemError, _handle_problem)  # pyright: ignore[reportArgumentType]
    app.add_exception_handler(StarletteHTTPException, _handle_http)  # pyright: ignore[reportArgumentType]
    app.add_exception_handler(RequestValidationError, _handle_validation)  # pyright: ignore[reportArgumentType]
    app.add_exception_handler(DataError, _handle_data_error)  # pyright: ignore[reportArgumentType]
    app.add_exception_handler(Exception, _handle_unexpected)


async def _handle_problem(request: Request, exc: ProblemError) -> JSONResponse:
    return problem_response(
        request,
        exc.status,
        detail=exc.detail,
        type_=exc.type,
        title=exc.title,
        headers=exc.headers,
        extensions=exc.extensions,
    )


async def _handle_http(request: Request, exc: StarletteHTTPException) -> JSONResponse:
    phrase = _phrase(exc.status_code)
    detail = exc.detail if exc.detail != phrase else None
    return problem_response(request, exc.status_code, detail=detail, headers=exc.headers)


async def _handle_validation(request: Request, exc: RequestValidationError) -> JSONResponse:
    issues = [_issue(e) for e in exc.errors()]
    return problem_response(
        request,
        422,
        detail="The request is not valid.",
        extensions={"errors": issues},
    )


async def _handle_data_error(request: Request, exc: DataError) -> JSONResponse:
    # The database refused a value it cannot store, for example a NUL character in text
    # (found by the contract run, #41): the client sent it, so 422 and not 500.
    logger.warning("the database rejected a value: %s", type(exc.orig).__name__)
    return problem_response(
        request,
        422,
        detail="The request contains a value that cannot be stored.",
    )


async def _handle_unexpected(request: Request, exc: Exception) -> JSONResponse:
    # Starlette's ServerErrorMiddleware re-raises after sending this response, so Sentry
    # and the server still see the exception; the client never gets a stack trace.
    logger.error("unhandled exception", exc_info=exc)
    response = problem_response(request, 500)
    # A 500 is sent outside the request middleware, so it adds the tracking headers itself.
    request_id = request_id_of(request)
    if request_id is not None:
        response.headers["X-Request-ID"] = request_id
    release = getattr(request.app.state, "release_sha", None)
    if isinstance(release, str):
        response.headers["X-Release"] = release
    return response


def _issue(error: Mapping[str, Any]) -> dict[str, Any]:
    loc: Sequence[Any] = error.get("loc", ())
    return {
        "loc": [part if isinstance(part, int) else str(part) for part in loc],
        "msg": str(error.get("msg", "")),
        "type": str(error.get("type", "")),
    }


def _phrase(status: int) -> str:
    try:
        return HTTPStatus(status).phrase
    except ValueError:
        return "Error"
