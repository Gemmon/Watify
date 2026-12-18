"""The latest Android release against a real S3 API (SeaweedFS in CI; D-096, the plan's § 6)."""

import hashlib
from collections.abc import Iterator

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from tests.conftest import make_client, make_settings, s3_settings
from watify import app_release
from watify.api import create_app
from watify.storage import Storage

APK = b"PK\x03\x04 a stand-in APK " + bytes(range(256)) * 16


@pytest.fixture
def storage() -> Iterator[Storage]:
    store = Storage(make_settings(**s3_settings()))
    store.ensure_bucket()
    store.delete_prefix(app_release.APP_PREFIX)
    yield store
    store.delete_prefix(app_release.APP_PREFIX)


@pytest.fixture
def api(storage: Storage) -> Iterator[TestClient]:
    app: FastAPI = create_app(make_settings(**s3_settings()))
    with make_client(app, raise_server_exceptions=False) as client:
        yield client


def test_the_release_links_to_the_stored_apk(api: TestClient, storage: Storage) -> None:
    app_release.seed(storage, APK, version_code=10203, version_name="1.2.3", notes="Hello")

    response = api.get("/app/android")

    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "no-store"
    body = response.json()
    assert body["version_code"] == 10203
    assert body["version_name"] == "1.2.3"
    assert body["min_sdk"] == 26
    assert body["size_bytes"] == len(APK)
    assert body["sha256"] == hashlib.sha256(APK).hexdigest()
    assert body["signing_cert_sha256"]
    assert body["notes"] == "Hello"
    assert body["released_at"]
    assert body["download_expires_at"]
    assert "apk_key" not in body
    assert "commit" not in body
    assert storage.bucket not in response.text.replace(body["download_url"], "")

    download = httpx.get(body["download_url"])
    assert download.status_code == 200
    assert download.content == APK
    assert download.headers["content-type"] == app_release.APK_CONTENT_TYPE
    assert download.headers["content-disposition"] == 'attachment; filename="watify-1.2.3.apk"'


def test_the_apk_link_redirects_to_a_url_that_downloads_it(
    api: TestClient, storage: Storage
) -> None:
    app_release.seed(storage, APK, version_code=7, version_name="0.0.7")

    response = api.get("/app/android/apk", follow_redirects=False)

    assert response.status_code == 302
    assert response.headers["Cache-Control"] == "no-store"
    download = httpx.get(response.headers["Location"])
    assert download.status_code == 200
    assert download.content == APK


def test_without_a_manifest_both_answer_404(api: TestClient) -> None:
    for path in ("/app/android", "/app/android/apk"):
        response = api.get(path, follow_redirects=False)

        assert response.status_code == 404
        assert response.json()["type"] == "https://watify.app/problems/no-android-release"


def test_a_broken_manifest_answers_503(api: TestClient, storage: Storage) -> None:
    storage.put_bytes(app_release.MANIFEST_KEY, b'{"version_code": 1', "application/json")

    response = api.get("/app/android")

    assert response.status_code == 503
    assert response.headers["content-type"] == "application/problem+json"
    assert "version_code" not in response.text
