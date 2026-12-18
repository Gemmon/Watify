"""The Watify HTTP API (D-002). Run it with `uvicorn --factory watify.api:create_app`."""

from collections.abc import AsyncGenerator
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from watify import __version__
from watify.accounts.google import make_google
from watify.accounts.ratelimit import RateLimiter
from watify.accounts.tokens import make_signer
from watify.api.middleware import RequestContextMiddleware
from watify.api.problems import Problem, install_problem_handlers
from watify.api.routers import (
    admin,
    admin_users,
    app_release,
    auth,
    browse,
    comments,
    engagement,
    follows,
    google_auth,
    health,
    internal,
    legal,
    moderation,
    playlists,
    recs,
    search,
    social,
    tracks,
    uploads,
    users,
)
from watify.db import create_engine
from watify.logs import configure_logging
from watify.mail import make_mail_sender
from watify.queue import WAKE_URL_INFO_KEY
from watify.sentry import init_sentry
from watify.settings import Settings, get_settings
from watify.storage import Storage

DOMAIN_ROUTERS = (
    auth,
    google_auth,
    users,
    tracks,
    uploads,
    search,
    browse,
    recs,
    social,
    comments,
    playlists,
    engagement,
    follows,
    legal,
    moderation,
    admin,
    admin_users,
    internal,
    app_release,
)


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()
    configure_logging(settings.log_level, settings.log_format)
    init_sentry(settings)

    engine = create_engine(settings)

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncGenerator[None]:
        yield
        await engine.dispose()

    app = FastAPI(
        title="Watify API",
        version=__version__,
        description="Share and listen to music. Every error is RFC 9457 application/problem+json.",
        lifespan=lifespan,
    )
    app.state.settings = settings
    app.state.release_sha = settings.release_sha
    app.state.readiness_timeout_seconds = settings.readiness_timeout_seconds
    app.state.engine = engine
    # Every session knows where to wake the worker: queue.enqueue_and_wake reads it.
    app.state.sessionmaker = async_sessionmaker[AsyncSession](
        engine,
        expire_on_commit=False,
        info={WAKE_URL_INFO_KEY: settings.worker_wake_url},
    )
    app.state.access_tokens = make_signer(settings)
    app.state.rate_limiter = RateLimiter()
    # None when Google sign-in is not configured; tests swap in a client with a mock transport.
    app.state.google = make_google(settings)
    app.state.genres_cache = None  # (expires at, model version, genres); see routers/browse.py
    app.state.android_release_cache = None  # (expires at, outcome); see routers/app_release.py
    app.state.mail_sender = make_mail_sender(settings)
    # boto3 connects on the first request, so creating the client here needs no network.
    app.state.storage = Storage(settings)

    install_problem_handlers(app)
    app.add_middleware(RequestContextMiddleware, release_sha=settings.release_sha)

    app.include_router(health.router)
    for module in DOMAIN_ROUTERS:
        app.include_router(module.router)

    _register_problem_schema(app)
    return app


def _register_problem_schema(app: FastAPI) -> None:
    """Put the Problem schema in components so every client generator gets one error type."""
    original = app.openapi

    def openapi() -> dict[str, object]:
        if app.openapi_schema is None:
            schema = original()
            schemas = schema.setdefault("components", {}).setdefault("schemas", {})
            problem = Problem.model_json_schema(ref_template="#/components/schemas/{model}")
            schemas.update(problem.pop("$defs", {}))
            schemas["Problem"] = problem
            _add_links(schema)
            app.openapi_schema = schema
        return app.openapi_schema

    app.openapi = openapi


# OpenAPI links (#41, D-063): where a created resource's id is used next. Schemathesis follows
# them in its stateful phase, so the contract run reaches the operations behind an id instead
# of getting 404 for a random one. Generated clients ignore links.
_LINK_SOURCES = (
    # (operation that creates it, id in its response body, path parameter it feeds)
    ("createTrack", "/track/id", "track_id"),
    ("createMultipartTrack", "/track/id", "track_id"),
    ("createPlaylist", "/id", "playlist_id"),
    ("createComment", "/id", "comment_id"),
)


def _add_links(schema: dict[str, Any]) -> None:
    operations: dict[str, dict[str, Any]] = {}
    for item in schema.get("paths", {}).values():
        for operation in item.values():
            if isinstance(operation, dict) and "operationId" in operation:
                operations[operation["operationId"]] = operation
    for source_id, pointer, parameter in _LINK_SOURCES:
        source = operations[source_id]
        status = next(code for code in source["responses"] if code.startswith("2"))
        links: dict[str, Any] = {}
        for target_id, target in sorted(operations.items()):
            names = {p["name"] for p in target.get("parameters", []) if p["in"] == "path"}
            if parameter in names and target_id != source_id:
                links[target_id] = {
                    "operationId": target_id,
                    "parameters": {parameter: f"$response.body#{pointer}"},
                }
        if links:
            source["responses"][status]["links"] = links
