"""Object storage adapter over the S3 API (D-006, D-016).

Only boto3's plain S3 client is used, so the same code talks to SeaweedFS (local, CI) and
Cloudflare R2 (production). Presigned URLs are credentials: never log them.
"""

import io
from collections.abc import Sequence
from dataclasses import dataclass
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
_NO_UPLOAD = "NoSuchUpload"  # the multipart upload was completed or aborted, or never was
# Answers to CompleteMultipartUpload that mean "not with these parts".
_NOT_COMPLETED = frozenset({_NO_UPLOAD, "InvalidPart", "InvalidPartOrder", "EntityTooSmall"})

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


@dataclass(frozen=True)
class StoredPart:
    """A part of an unfinished multipart upload."""

    number: int
    size: int
    etag: str


def _code(error: ClientError) -> str | None:
    return error.response.get("Error", {}).get("Code")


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

    def create_multipart(self, key: str, content_type: str) -> str:
        """Start a multipart upload (D-076); returns its id."""
        response = self._client.create_multipart_upload(
            Bucket=self.bucket, Key=key, ContentType=content_type
        )
        return response["UploadId"]

    def presign_part(self, key: str, upload_id: str, number: int, expires: int = 900) -> str:
        """URL for the PUT of one part; key, upload and part number are signed, no header is."""
        return self._client.generate_presigned_url(
            "upload_part",
            Params={
                "Bucket": self.bucket,
                "Key": key,
                "UploadId": upload_id,
                "PartNumber": number,
            },
            ExpiresIn=expires,
        )

    def list_parts(self, key: str, upload_id: str) -> list[StoredPart] | None:
        """The parts that arrived whole, by number, or None when the upload is not open."""
        parts: list[StoredPart] = []
        try:
            for page in self._client.get_paginator("list_parts").paginate(
                Bucket=self.bucket, Key=key, UploadId=upload_id
            ):
                parts += [
                    StoredPart(part["PartNumber"], part["Size"], part["ETag"])
                    for part in page.get("Parts", [])
                    if "PartNumber" in part and "Size" in part and "ETag" in part
                ]
        except ClientError as error:
            if _code(error) == _NO_UPLOAD:
                return None
            raise
        return parts

    def complete_multipart(self, key: str, upload_id: str, parts: Sequence[StoredPart]) -> bool:
        """Make one object of `parts`, as `list_parts` gave them.

        False when storage has other parts by now, or the upload is not open any more.
        """
        try:
            self._client.complete_multipart_upload(
                Bucket=self.bucket,
                Key=key,
                UploadId=upload_id,
                MultipartUpload={
                    "Parts": [{"PartNumber": part.number, "ETag": part.etag} for part in parts]
                },
            )
        except ClientError as error:
            if _code(error) in _NOT_COMPLETED:
                return False
            raise
        return True

    def abort_multiparts(self, prefix: str) -> int:
        """Abort every unfinished multipart upload under a prefix, with its parts; how many."""
        aborted = 0
        for page in self._client.get_paginator("list_multipart_uploads").paginate(
            Bucket=self.bucket, Prefix=prefix
        ):
            for upload in page.get("Uploads", []):
                if "Key" not in upload or "UploadId" not in upload:
                    continue
                try:
                    self._client.abort_multipart_upload(
                        Bucket=self.bucket, Key=upload["Key"], UploadId=upload["UploadId"]
                    )
                except ClientError as error:
                    if _code(error) != _NO_UPLOAD:
                        raise
                aborted += 1
        return aborted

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
            if _code(error) in _MISSING:
                return None
            raise
        return response["ContentLength"]

    def last_modified(self, key: str) -> datetime | None:
        """When the object was stored (its PUT ended), or None when it does not exist."""
        try:
            response = self._client.head_object(Bucket=self.bucket, Key=key)
        except ClientError as error:
            if _code(error) in _MISSING:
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
            code = _code(error)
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

    def put_bytes(
        self,
        key: str,
        body: bytes,
        content_type: str,
        *,
        content_disposition: str | None = None,
        cache_control: str | None = None,
    ) -> None:
        """Store a small object; the headers are kept and sent with every GET of it."""
        extra = {"ContentType": content_type}
        if content_disposition is not None:
            extra["ContentDisposition"] = content_disposition
        if cache_control is not None:
            extra["CacheControl"] = cache_control
        self._client.upload_fileobj(io.BytesIO(body), self.bucket, key, ExtraArgs=extra)

    def download_file(self, key: str, path: Path) -> bool:
        """Download an object to `path`; False when it does not exist."""
        try:
            self._client.download_file(self.bucket, key, str(path))
        except ClientError as error:
            if _code(error) in _MISSING:
                return False
            raise
        return True

    def delete(self, key: str) -> None:
        self._client.delete_object(Bucket=self.bucket, Key=key)

    def delete_prefix(self, prefix: str) -> int:
        """Delete every object under a prefix; returns how many were deleted.

        Unfinished multipart uploads are no objects, yet their parts take space: they are
        aborted first, so that none can become an object after the listing.
        """
        self.abort_multiparts(prefix)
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
