"""The Android app's latest release, as the release workflow leaves it in storage (D-096).

The workflow (`.github/workflows/android-release.yml`) uploads the APK under
`app/android/<versionCode>/` and then writes the manifest `app/android/latest.json`; the API
reads that manifest and hands out presigned links to the APK (the plan's § 4 to § 6). The
bucket stays private: nothing under `app/` is public.

For local runs and the web's browser tests, `seed` writes a manifest and a stand-in APK:

    uv run python -m watify.app_release seed <apk> [--version-code 1] [--version-name 1.0.0]

It refuses R2 and production, unless `--force`: local runs without Docker use the real bucket
(docs/operations/local-dev.md), and a seeded manifest there would be offered to every phone.
"""

import argparse
import hashlib
import sys
from datetime import UTC, datetime
from pathlib import Path
from typing import Final
from urllib.parse import urlsplit

from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator

from watify.settings import Settings
from watify.storage import Storage

APP_PREFIX: Final = "app/android/"
MANIFEST_KEY: Final = APP_PREFIX + "latest.json"
APK_CONTENT_TYPE: Final = "application/vnd.android.package-archive"
# A manifest is a few hundred bytes; anything this large is not one.
MANIFEST_MAX_BYTES: Final = 64 * 1024
_PLACEHOLDER_CERT: Final = ":".join(["00"] * 32)


def apk_key(version_code: int, version_name: str) -> str:
    return f"{APP_PREFIX}{version_code}/watify-{version_name}.apk"


class Manifest(BaseModel):
    """`app/android/latest.json`; fields the API does not know are ignored."""

    model_config = ConfigDict(extra="ignore", frozen=True)

    version_code: int = Field(ge=1)
    version_name: str = Field(min_length=1)
    min_sdk: int = Field(ge=1)
    size_bytes: int = Field(ge=0)
    sha256: str = Field(pattern=r"^[0-9a-f]{64}$")
    signing_cert_sha256: str = Field(min_length=1)
    apk_key: str
    released_at: datetime
    commit: str = ""
    notes: str = ""

    @field_validator("apk_key")
    @classmethod
    def _under_the_app_prefix(cls, value: str) -> str:
        # The API presigns this key for anyone: it must never point outside `app/android/`.
        if not value.startswith(APP_PREFIX) or ".." in value or value == APP_PREFIX:
            raise ValueError("apk_key must be an object under app/android/")
        return value


class BrokenManifest(Exception):
    """The manifest exists but is not one; the message names why, never its content."""


def parse_manifest(raw: bytes) -> Manifest:
    if len(raw) > MANIFEST_MAX_BYTES:
        raise BrokenManifest(f"larger than {MANIFEST_MAX_BYTES} bytes")
    try:
        return Manifest.model_validate_json(raw)
    except ValidationError as error:
        fields = sorted({".".join(str(part) for part in issue["loc"]) for issue in error.errors()})
        raise BrokenManifest(f"not a manifest ({', '.join(fields) or 'JSON'})") from None


def read_manifest(storage: Storage) -> Manifest | None:
    """The current manifest, None when no release exists; raises BrokenManifest."""
    raw = storage.read_start(MANIFEST_KEY, MANIFEST_MAX_BYTES + 1)
    if raw is None:
        return None
    return parse_manifest(raw)


def seed(
    storage: Storage,
    apk: bytes,
    *,
    version_code: int = 1,
    version_name: str = "1.0.0",
    min_sdk: int = 26,
    signing_cert_sha256: str = _PLACEHOLDER_CERT,
    notes: str = "",
    released_at: datetime | None = None,
) -> Manifest:
    """Store `apk` as the release and point the manifest at it, the manifest last."""
    key = apk_key(version_code, version_name)
    storage.put_bytes(
        key,
        apk,
        APK_CONTENT_TYPE,
        content_disposition=f'attachment; filename="watify-{version_name}.apk"',
    )
    manifest = Manifest(
        version_code=version_code,
        version_name=version_name,
        min_sdk=min_sdk,
        size_bytes=len(apk),
        sha256=hashlib.sha256(apk).hexdigest(),
        signing_cert_sha256=signing_cert_sha256,
        apk_key=key,
        released_at=released_at or datetime.now(UTC).replace(microsecond=0),
        commit="local",
        notes=notes,
    )
    storage.put_bytes(
        MANIFEST_KEY,
        manifest.model_dump_json(indent=2).encode(),
        "application/json",
        cache_control="no-cache",
    )
    return manifest


def check_local_storage(settings: Settings, force: bool) -> None:
    """Refuse a seed into production or into R2 (the real bucket) unless forced."""
    if force:
        return
    host = (urlsplit(settings.r2_endpoint).hostname or "").lower()
    if settings.environment == "production" or host.endswith("r2.cloudflarestorage.com"):
        raise SystemExit(
            "refusing to seed an Android release: this is production or R2, where every phone "
            "would be offered it; use SeaweedFS (compose) or pass --force"
        )


def _release_cert() -> str:
    """The release certificate's fingerprint from a checkout (A1), else a placeholder."""
    try:
        path = Path(__file__).resolve().parents[3] / "android" / "release-cert.sha256"
        return path.read_text(encoding="utf-8").strip() or _PLACEHOLDER_CERT
    except IndexError, OSError:
        return _PLACEHOLDER_CERT


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="python -m watify.app_release",
        description="Write a stand-in Android release to the local bucket.",
    )
    commands = parser.add_subparsers(dest="command", required=True)
    seed_parser = commands.add_parser("seed", help="store an APK and its manifest")
    seed_parser.add_argument("apk", type=Path, help="any file; it is stored as the APK")
    seed_parser.add_argument("--version-code", type=int, default=1)
    seed_parser.add_argument("--version-name", default="1.0.0")
    seed_parser.add_argument("--notes", default="A local test release.")
    seed_parser.add_argument("--force", action="store_true", help="skip the production check")
    args = parser.parse_args(argv)

    settings = Settings()
    check_local_storage(settings, args.force)
    storage = Storage(settings)
    storage.ensure_bucket()
    manifest = seed(
        storage,
        args.apk.read_bytes(),
        version_code=args.version_code,
        version_name=args.version_name,
        signing_cert_sha256=_release_cert(),
        notes=args.notes,
    )
    print(f"seeded {manifest.apk_key} ({manifest.size_bytes} bytes) and {MANIFEST_KEY}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
