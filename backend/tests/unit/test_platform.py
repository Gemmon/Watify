"""Settings, logging, Sentry and the OpenAPI export."""

import json
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from tests.conftest import make_client, make_settings
from watify import export_openapi, sentry
from watify.api import create_app
from watify.settings import Settings

BACKEND = Path(__file__).resolve().parents[2]


def test_settings_come_from_the_environment(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("RELEASE_SHA", "deadbee")
    monkeypatch.setenv("DATABASE_URL", "postgresql+psycopg://u:p@db:5432/w")

    settings = Settings()

    assert settings.release_sha == "deadbee"
    assert settings.database_url.get_secret_value() == "postgresql+psycopg://u:p@db:5432/w"
    assert "u:p@db" not in repr(settings)  # secrets are masked


@pytest.mark.parametrize(
    ("given", "expected"),
    [
        (
            "postgresql://u:p@ep-x.eu-central-1.aws.neon.tech/watify?sslmode=require",
            "postgresql+psycopg://u:p@ep-x.eu-central-1.aws.neon.tech/watify?sslmode=require",
        ),
        ("postgres://u:p@db/w", "postgresql+psycopg://u:p@db/w"),
        ("postgresql+psycopg://u:p@db/w", "postgresql+psycopg://u:p@db/w"),
    ],
)
def test_database_url_gets_the_psycopg_driver(given: str, expected: str) -> None:
    assert make_settings(database_url=given).database_url.get_secret_value() == expected


def test_settings_ignore_a_dotenv_file(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    (tmp_path / ".env").write_text("RELEASE_SHA=from-dotenv\n")
    monkeypatch.chdir(tmp_path)
    monkeypatch.delenv("RELEASE_SHA", raising=False)

    assert Settings().release_sha == "dev"


def test_logs_are_json_lines_sharing_the_request_id(capsys: pytest.CaptureFixture[str]) -> None:
    app = create_app(make_settings())  # configures logging onto the captured stdout
    with make_client(app) as client:
        response = client.get("/readyz")  # 503: logs a warning, then the access line

    lines = [json.loads(line) for line in capsys.readouterr().out.splitlines() if line.strip()]
    request_id = response.headers["X-Request-ID"]
    mine = [line for line in lines if line.get("request_id") == request_id]
    events = [line["event"] for line in mine]
    assert events == ["database not ready", "request"]
    access = mine[-1]
    assert access["status"] == 503
    assert access["path"] == "/readyz"
    assert access["level"] == "info"
    assert {"timestamp", "duration_ms", "method"} <= access.keys()


def test_sentry_starts_only_with_a_dsn(monkeypatch: pytest.MonkeyPatch) -> None:
    calls: list[dict[str, Any]] = []
    monkeypatch.setattr(sentry.sentry_sdk, "init", lambda **kwargs: calls.append(kwargs))  # pyright: ignore[reportUnknownLambdaType, reportUnknownArgumentType]

    assert sentry.init_sentry(make_settings()) is False
    assert sentry.init_sentry(make_settings(sentry_dsn="https://key@sentry.example/1")) is True

    assert calls == [
        {
            "dsn": "https://key@sentry.example/1",
            "release": "abc1234",
            "environment": "test",
            "data_collection": sentry.DATA_COLLECTION,
            "traces_sample_rate": 0.0,
        }
    ]


def test_export_writes_stable_sorted_openapi(tmp_path: Path) -> None:
    out = tmp_path / "openapi.json"

    assert export_openapi.main(["-o", str(out)]) == 0
    first = out.read_bytes()
    assert export_openapi.main(["-o", str(out)]) == 0

    assert out.read_bytes() == first
    assert first.endswith(b"}\n") and b"\r\n" not in first
    schema = json.loads(first)
    assert schema["info"]["title"] == "Watify API"
    assert list(schema) == sorted(schema)
    assert {"/healthz", "/readyz"} <= schema["paths"].keys()


def test_export_check_fails_on_a_stale_file(tmp_path: Path) -> None:
    out = tmp_path / "openapi.json"
    out.write_text("{}\n")

    assert export_openapi.main(["-o", str(out), "--check"]) == 1
    assert export_openapi.main(["-o", str(out)]) == 0
    assert export_openapi.main(["-o", str(out), "--check"]) == 0


def test_committed_openapi_json_is_up_to_date() -> None:
    committed = (BACKEND / "openapi.json").read_text(encoding="utf-8")

    assert committed == export_openapi.render_openapi(), (
        "backend/openapi.json is stale: run `uv run python -m watify.export_openapi`"
    )


def test_the_app_serves_its_contract(client: TestClient) -> None:
    served = client.get("/openapi.json").json()

    assert served["paths"].keys() == json.loads(export_openapi.render_openapi())["paths"].keys()
