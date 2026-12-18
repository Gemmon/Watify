"""The latest Android release (D-096): the manifest, its cache, the answers and the limit."""

import json
from collections.abc import Iterator
from typing import Any

import pytest
from botocore.exceptions import EndpointConnectionError
from fastapi import FastAPI
from fastapi.testclient import TestClient

from tests.conftest import make_client, make_settings
from watify import app_release
from watify.accounts import ratelimit
from watify.api.routers.app_release import NO_ANDROID_RELEASE
from watify.api.routers.tracks import get_storage

SHA = "ab" * 32
CERT = ":".join(["6C"] * 32)
MANIFEST: dict[str, Any] = {
    "version_code": 10203,
    "version_name": "1.2.3",
    "min_sdk": 26,
    "size_bytes": 6_600_000,
    "sha256": SHA,
    "signing_cert_sha256": CERT,
    "apk_key": "app/android/10203/watify-1.2.3.apk",
    "released_at": "2026-12-18T10:00:00Z",
    "commit": "be23a7d0000000000000000000000000000000000",
    "notes": "First release.",
}


class FakeStorage:
    """Holds the manifest bytes; counts reads; presigns into an obviously fake URL."""

    def __init__(self, manifest: bytes | None = None) -> None:
        self.manifest = manifest
        self.reads = 0
        self.fail: Exception | None = None

    def read_start(self, key: str, length: int) -> bytes | None:
        assert key == app_release.MANIFEST_KEY
        self.reads += 1
        if self.fail is not None:
            raise self.fail
        return None if self.manifest is None else self.manifest[:length]

    def presign_get(self, key: str, expires: int = 3600) -> str:
        return f"https://storage.test/{key}?X-Amz-Expires={expires}&X-Amz-Signature=sig"


def _encoded(**changes: Any) -> bytes:
    return json.dumps(MANIFEST | changes).encode()


@pytest.fixture
def storage() -> FakeStorage:
    return FakeStorage(_encoded())


@pytest.fixture
def api(app: FastAPI, storage: FakeStorage) -> Iterator[TestClient]:
    app.dependency_overrides[get_storage] = lambda: storage
    with make_client(app, raise_server_exceptions=False) as client:
        yield client


def test_a_manifest_parses_and_unknown_fields_are_ignored() -> None:
    manifest = app_release.parse_manifest(_encoded(new_field=1))

    assert manifest.version_code == 10203
    assert manifest.apk_key == "app/android/10203/watify-1.2.3.apk"


@pytest.mark.parametrize(
    "raw",
    [
        b"not json",
        b"[]",
        _encoded(version_code="ten"),
        _encoded(sha256="AB" * 32),
        _encoded(apk_key="tracks/1/original"),
        _encoded(apk_key="app/android/../../tracks/1/original"),
        _encoded(apk_key="app/android/"),
        json.dumps({k: v for k, v in MANIFEST.items() if k != "released_at"}).encode(),
        b" " * (app_release.MANIFEST_MAX_BYTES + 1),
    ],
)
def test_anything_else_is_a_broken_manifest(raw: bytes) -> None:
    with pytest.raises(app_release.BrokenManifest):
        app_release.parse_manifest(raw)


def test_the_broken_reason_never_holds_the_content() -> None:
    secret = "do-not-echo-this"
    with pytest.raises(app_release.BrokenManifest) as caught:
        app_release.parse_manifest(_encoded(version_code=secret))

    assert secret not in str(caught.value)
    assert "version_code" in str(caught.value)


@pytest.mark.parametrize(
    "overrides",
    [
        {"r2_endpoint": "https://0123abcd.r2.cloudflarestorage.com"},
        {"environment": "production"},
    ],
)
def test_the_seed_refuses_r2_and_production(overrides: dict[str, Any]) -> None:
    with pytest.raises(SystemExit):
        app_release.check_local_storage(make_settings(**overrides), force=False)

    app_release.check_local_storage(make_settings(**overrides), force=True)


def test_the_seed_runs_against_a_local_s3() -> None:
    app_release.check_local_storage(make_settings(r2_endpoint="http://localhost:8333"), False)


def test_the_release_answers_every_field_but_the_key_and_the_commit(api: TestClient) -> None:
    response = api.get("/app/android")

    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "no-store"
    body = response.json()
    assert "apk_key" not in body
    assert "commit" not in body
    assert {k: body[k] for k in ("version_code", "version_name", "min_sdk", "size_bytes")} == {
        "version_code": 10203,
        "version_name": "1.2.3",
        "min_sdk": 26,
        "size_bytes": 6_600_000,
    }
    assert body["sha256"] == SHA
    assert body["signing_cert_sha256"] == CERT
    assert body["notes"] == "First release."
    assert body["released_at"].startswith("2026-12-18T10:00:00")
    assert body["download_url"] == (
        "https://storage.test/app/android/10203/watify-1.2.3.apk"
        "?X-Amz-Expires=3600&X-Amz-Signature=sig"
    )
    assert body["download_expires_at"]


def test_the_apk_link_redirects_to_a_presigned_url(api: TestClient) -> None:
    response = api.get("/app/android/apk", follow_redirects=False)

    assert response.status_code == 302
    assert response.headers["Location"].startswith(
        "https://storage.test/app/android/10203/watify-1.2.3.apk?"
    )
    assert response.headers["Cache-Control"] == "no-store"


@pytest.mark.parametrize("path", ["/app/android", "/app/android/apk"])
def test_before_the_first_release_both_answer_404_no_android_release(
    api: TestClient, storage: FakeStorage, path: str
) -> None:
    storage.manifest = None

    response = api.get(path, follow_redirects=False)

    assert response.status_code == 404
    assert response.headers["content-type"] == "application/problem+json"
    assert response.headers["Cache-Control"] == "no-store"
    assert response.json()["type"] == NO_ANDROID_RELEASE


@pytest.mark.parametrize("path", ["/app/android", "/app/android/apk"])
def test_a_broken_manifest_answers_503_without_its_content(
    api: TestClient, storage: FakeStorage, path: str
) -> None:
    storage.manifest = b'{"version_code": "leaked-secret"}'

    response = api.get(path, follow_redirects=False)

    assert response.status_code == 503
    assert response.headers["content-type"] == "application/problem+json"
    assert "leaked-secret" not in response.text
    assert "Location" not in response.headers


def test_the_manifest_is_read_once_a_minute(
    api: TestClient, storage: FakeStorage, monkeypatch: pytest.MonkeyPatch
) -> None:
    now = [1000.0]
    monkeypatch.setattr("watify.api.routers.app_release.cache_clock", lambda: now[0])

    for path in ("/app/android", "/app/android/apk", "/app/android"):
        assert api.get(path, follow_redirects=False).status_code in (200, 302)
    assert storage.reads == 1

    storage.manifest = _encoded(version_code=10204, version_name="1.2.4")
    now[0] += 61
    assert api.get("/app/android").json()["version_code"] == 10204
    assert storage.reads == 2


def test_no_release_is_cached_too(
    api: TestClient, storage: FakeStorage, monkeypatch: pytest.MonkeyPatch
) -> None:
    now = [1000.0]
    monkeypatch.setattr("watify.api.routers.app_release.cache_clock", lambda: now[0])
    storage.manifest = None

    assert api.get("/app/android").status_code == 404
    storage.manifest = _encoded()
    assert api.get("/app/android").status_code == 404
    now[0] += 61
    assert api.get("/app/android").status_code == 200
    assert storage.reads == 2


def test_storage_that_does_not_answer_is_503_and_not_cached(
    api: TestClient, storage: FakeStorage
) -> None:
    storage.fail = EndpointConnectionError(endpoint_url="https://storage.test")

    response = api.get("/app/android")

    assert response.status_code == 503
    assert "storage.test" not in response.text
    storage.fail = None
    assert api.get("/app/android").status_code == 200
    assert storage.reads == 2


def test_both_paths_share_one_limit_per_client_address(api: TestClient) -> None:
    limit = ratelimit.ANDROID_RELEASE_PER_IP.count
    for number in range(limit):
        path = "/app/android" if number % 2 else "/app/android/apk"
        assert api.get(path, follow_redirects=False).status_code in (200, 302)

    response = api.get("/app/android")

    assert response.status_code == 429
    assert int(response.headers["Retry-After"]) > 0
    assert response.headers["Cache-Control"] == "no-store"


def test_no_account_is_needed_and_the_contract_names_both_paths(app: FastAPI) -> None:
    paths = app.openapi()["paths"]

    assert "security" not in paths["/app/android"]["get"]
    assert "security" not in paths["/app/android/apk"]["get"]
    assert paths["/app/android"]["get"]["operationId"] == "getAndroidRelease"
    assert paths["/app/android/apk"]["get"]["operationId"] == "downloadAndroidApk"
    assert set(paths["/app/android/apk"]["get"]["responses"]) == {"302", "404", "429", "503"}
