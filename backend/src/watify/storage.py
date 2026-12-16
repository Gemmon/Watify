"""Object storage adapter over the S3 API (D-006, D-016).

Only boto3's plain S3 client is used, so the same code talks to SeaweedFS (local, CI) and
Cloudflare R2 (production). Presigned URLs are credentials: never log them.
"""

from datetime import datetime
from pathlib import Path
from typing import TYPE_CHECKING

import boto3
from botocore.config import Config
from botocore.exceptions import ClientError

from watify.settings import Settings

if TYPE_CHECKING:
    from mypy_boto3_s3.client import S3Client
    from mypy_boto3_s3.type_defs import ObjectIdentifierTypeDef

_DELETE_BATCH = 1000
_MISSING = frozenset({"404", "NoSuchKey", "NotFound"})

BACKUPS_PREFIX = "backups/"


def original_key(track_id: str) -> str:
    return f"tracks/{track_id}/original"


def stream_key(track_id: str) -> str:
    return f"tracks/{track_id}/stream.m4a"


def peaks_key(track_id: str) -> str:
    return f"tracks/{track_id}/peaks.json"


def cover_key(track_id: str, size: int) -> str:
    return f"tracks/{track_id}/cover-{size}.webp"


def cover_upload_key(track_id: str) -> str:
    """The cover as the uploader sent it; the worker resizes it to `cover_key` sizes (#10)."""
    return f"tracks/{track_id}/cover-original"


def track_prefix(track_id: str) -> str:
    return f"tracks/{track_id}/"


def avatar_prefix(user_id: str) -> str:
    return f"avatars/{user_id}/"


def avatar_key(user_id: str, avatar_id: str) -> str:
    """One object per avatar upload; the profile points at the one in use (#16)."""
    return f"avatars/{user_id}/{avatar_id}"


class Storage:
    def __init__(self, settings: Settings) -> None:
        self.bucket = settings.r2_bucket
        self._client: S3Client = boto3.client(  # pyright: ignore[reportUnknownMemberType]
            "s3",
            endpoint_url=settings.r2_endpoint,
            region_name=settings.r2_region,
            aws_access_key_id=settings.r2_access_key_id.get_secret_value(),
            aws_secret_access_key=settings.r2_secret_access_key.get_secret_value(),
            config=Config(
                signature_version="s3v4",
                s3={"addressing_style": settings.r2_addressing_style},
                # Plain requests: SeaweedFS and R2 need no streamed (aws-chunked) checksums.
                request_checksum_calculation="when_required",
                response_checksum_validation="when_required",
            ),
        )

    def presign_put(self, key: str, content_type: str, expires: int = 900) -> str:
        """URL for a single PUT; the client must send exactly this Content-Type."""
        return self._client.generate_presigned_url(
            "put_object",
            Params={"Bucket": self.bucket, "Key": key, "ContentType": content_type},
            ExpiresIn=expires,
        )

    def presign_get(self, key: str, expires: int = 3600) -> str:
        """URL for GET; Range requests work because Range is not part of the signature."""
        return self._client.generate_presigned_url(
            "get_object",
            Params={"Bucket": self.bucket, "Key": key},
            ExpiresIn=expires,
        )

    def head(self, key: str) -> int | None:
        """Size in bytes, or None when the object does not exist."""
        try:
            response = self._client.head_object(Bucket=self.bucket, Key=key)
        except ClientError as error:
            if error.response.get("Error", {}).get("Code") in _MISSING:
                return None
            raise
        return response["ContentLength"]

    def last_modified(self, key: str) -> datetime | None:
        """When the object was stored (its PUT ended), or None when it does not exist."""
        try:
            response = self._client.head_object(Bucket=self.bucket, Key=key)
        except ClientError as error:
            if error.response.get("Error", {}).get("Code") in _MISSING:
                return None
            raise
        return response["LastModified"]

    def read_start(self, key: str, length: int) -> bytes | None:
        """The first `length` bytes (fewer if the object is shorter), or None if missing."""
        try:
            response = self._client.get_object(
                Bucket=self.bucket, Key=key, Range=f"bytes=0-{length - 1}"
            )
        except ClientError as error:
            code = error.response.get("Error", {}).get("Code")
            if code in _MISSING:
                return None
            if code == "InvalidRange":  # an empty object
                return b""
            raise
        body = response["Body"]
        try:
            return body.read(length)
        finally:
            body.close()

    def upload_file(self, path: Path, key: str, content_type: str) -> None:
        """Upload a local file (multipart above boto3's threshold)."""
        self._client.upload_file(
            str(path), self.bucket, key, ExtraArgs={"ContentType": content_type}
        )

    def download_file(self, key: str, path: Path) -> bool:
        """Download an object to `path`; False when it does not exist."""
        try:
            self._client.download_file(self.bucket, key, str(path))
        except ClientError as error:
            if error.response.get("Error", {}).get("Code") in _MISSING:
                return False
            raise
        return True

    def delete(self, key: str) -> None:
        self._client.delete_object(Bucket=self.bucket, Key=key)

    def delete_prefix(self, prefix: str) -> int:
        """Delete every object under a prefix; returns how many were deleted."""
        deleted = 0
        paginator = self._client.get_paginator("list_objects_v2")
        for page in paginator.paginate(Bucket=self.bucket, Prefix=prefix):
            keys: list[ObjectIdentifierTypeDef] = [
                {"Key": item["Key"]} for item in page.get("Contents", []) if "Key" in item
            ]
            for start in range(0, len(keys), _DELETE_BATCH):
                batch = keys[start : start + _DELETE_BATCH]
                self._client.delete_objects(Bucket=self.bucket, Delete={"Objects": batch})
                deleted += len(batch)
        return deleted

    def ensure_bucket(self) -> None:
        """Create the bucket if missing (local and CI only; production creates it by hand)."""
        try:
            self._client.head_bucket(Bucket=self.bucket)
        except ClientError:
            self._client.create_bucket(Bucket=self.bucket)
