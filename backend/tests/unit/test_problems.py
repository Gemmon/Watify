from typing import Annotated

from fastapi import FastAPI, HTTPException, Query
from fastapi.testclient import TestClient

from tests.conftest import make_client
from watify.api.problems import PROBLEM_MEDIA_TYPE, PROBLEM_TYPE_BASE, ProblemError


def add_test_routes(app: FastAPI) -> None:
    @app.get("/_test/items")
    async def items(limit: Annotated[int, Query(ge=1, le=10)]) -> dict[str, int]:  # pyright: ignore[reportUnusedFunction]
        return {"limit": limit}

    @app.get("/_test/forbidden")
    async def forbidden() -> None:  # pyright: ignore[reportUnusedFunction]
        raise HTTPException(status_code=403, detail="Only the owner can do this.")

    @app.get("/_test/custom")
    async def custom() -> None:  # pyright: ignore[reportUnusedFunction]
        raise ProblemError(
            409,
            "The track is still processing.",
            type_=PROBLEM_TYPE_BASE + "track-not-ready",
            title="Track not ready",
            headers={"Retry-After": "30"},
            extensions={"track_status": "processing"},
        )

    @app.get("/_test/crash")
    async def crash() -> None:  # pyright: ignore[reportUnusedFunction]
        raise RuntimeError("secret internal detail")


def get_problem(client: TestClient, path: str, status: int) -> dict[str, object]:
    response = client.get(path)
    assert response.status_code == status
    assert response.headers["content-type"] == PROBLEM_MEDIA_TYPE
    body: dict[str, object] = response.json()
    assert body["status"] == status
    assert body["instance"] == path.split("?")[0]
    assert body["request_id"] == response.headers["X-Request-ID"]
    assert response.headers["X-Release"] == "abc1234"
    return body


def test_unknown_route_is_404_problem(client: TestClient) -> None:
    body = get_problem(client, "/no-such-route", 404)

    assert body["type"] == "about:blank"
    assert body["title"] == "Not Found"
    assert "detail" not in body


def test_wrong_method_is_405_problem(client: TestClient) -> None:
    response = client.post("/healthz")

    assert response.status_code == 405
    assert response.headers["content-type"] == PROBLEM_MEDIA_TYPE
    assert response.json()["title"] == "Method Not Allowed"
    assert response.headers["allow"] == "GET"


def test_http_exception_keeps_its_detail(app: FastAPI) -> None:
    add_test_routes(app)
    with make_client(app) as client:
        body = get_problem(client, "/_test/forbidden", 403)

    assert body["title"] == "Forbidden"
    assert body["detail"] == "Only the owner can do this."


def test_validation_error_is_422_problem_with_errors(app: FastAPI) -> None:
    add_test_routes(app)
    with make_client(app) as client:
        body = get_problem(client, "/_test/items?limit=99", 422)

    assert body["title"] == "Unprocessable Content"
    assert body["errors"] == [
        {
            "loc": ["query", "limit"],
            "msg": "Input should be less than or equal to 10",
            "type": "less_than_equal",
        }
    ]


def test_problem_error_carries_type_title_headers_and_extensions(app: FastAPI) -> None:
    add_test_routes(app)
    with make_client(app) as client:
        response = client.get("/_test/custom")

    assert response.status_code == 409
    assert response.headers["Retry-After"] == "30"
    body = response.json()
    assert body["type"] == "https://watify.app/problems/track-not-ready"
    assert body["title"] == "Track not ready"
    assert body["detail"] == "The track is still processing."
    assert body["track_status"] == "processing"


def test_unexpected_error_is_generic_500_problem(app: FastAPI) -> None:
    add_test_routes(app)
    with make_client(app, raise_server_exceptions=False) as client:
        body = get_problem(client, "/_test/crash", 500)

    assert body == {
        "type": "about:blank",
        "title": "Internal Server Error",
        "status": 500,
        "instance": "/_test/crash",
        "request_id": body["request_id"],
    }


def test_openapi_documents_the_problem_schema(client: TestClient) -> None:
    schema = client.get("/openapi.json").json()

    problem = schema["components"]["schemas"]["Problem"]
    assert set(problem["required"]) == {"title", "status"}
    readyz_503 = schema["paths"]["/readyz"]["get"]["responses"]["503"]
    assert readyz_503["content"] == {
        PROBLEM_MEDIA_TYPE: {"schema": {"$ref": "#/components/schemas/Problem"}}
    }
