"""The track state machine and the upload rules (plan.md § 4, D-017, D-037).

Every change of `tracks.status` is checked here first: `check_transition` raises
`IllegalTransitionError` for a move the table below does not list. The database write
lives in `watify.tracks.service.change_status`, the only code that updates the column.

The happy path is draft → uploaded → processing → ready → published; `rejected`,
`failed`, `held_for_review` and `removed` branch off it as `ALLOWED` lists.
"""

from collections.abc import Mapping
from datetime import datetime, timedelta
from enum import StrEnum
from typing import Final


class TrackStatus(StrEnum):
    DRAFT = "draft"
    UPLOADED = "uploaded"
    PROCESSING = "processing"
    READY = "ready"
    PUBLISHED = "published"
    REJECTED = "rejected"
    FAILED = "failed"
    HELD_FOR_REVIEW = "held_for_review"
    REMOVED = "removed"


class Visibility(StrEnum):
    PUBLIC = "public"
    PRIVATE = "private"


S = TrackStatus

ALLOWED: Final[Mapping[TrackStatus, frozenset[TrackStatus]]] = {
    # The client finished its PUT and the checks at complete passed, or they did not.
    S.DRAFT: frozenset({S.UPLOADED, S.REJECTED}),
    # The worker picked the job up.
    S.UPLOADED: frozenset({S.PROCESSING}),
    # Processing ends: playable, not audio or over the limits, out of retries, or a
    # duplicate held for a moderator (#12).
    S.PROCESSING: frozenset({S.READY, S.REJECTED, S.FAILED, S.HELD_FOR_REVIEW}),
    # The owner publishes, or the worker for them (`publish_when_ready`, D-082); a later check (#12)
    # or a moderator (#26) can still step in.
    S.READY: frozenset({S.PUBLISHED, S.HELD_FOR_REVIEW, S.REMOVED}),
    S.PUBLISHED: frozenset({S.HELD_FOR_REVIEW, S.REMOVED}),
    # A moderator clears the hold (back to ready, the owner publishes) or removes it.
    S.HELD_FOR_REVIEW: frozenset({S.READY, S.REMOVED}),
    # An admin retries the failed job: the worker starts over.
    S.FAILED: frozenset({S.PROCESSING}),
    # A moderator restores a removed track (#26).
    S.REMOVED: frozenset({S.READY, S.PUBLISHED}),
    # Terminal: the objects are gone; the uploader starts a new track.
    S.REJECTED: frozenset(),
}

# States after which a repeated `complete` just answers the track as it is.
COMPLETED: Final = frozenset(set(TrackStatus) - {S.DRAFT, S.REJECTED})
# States in which processing has nothing left to do; a repeated job returns at once.
PROCESSED: Final = frozenset({S.READY, S.PUBLISHED, S.REJECTED, S.HELD_FOR_REVIEW, S.REMOVED})
# States in which the owner may change title, description, tags and visibility (D-075). A
# rejected track has nothing left to describe; a removed one stays as the moderator saw it.
EDITABLE: Final = frozenset(set(TrackStatus) - {S.REJECTED, S.REMOVED})
# States whose track has a stream, so the analysis job runs on it (D-051).
ANALYSABLE: Final = frozenset({S.READY, S.PUBLISHED, S.HELD_FOR_REVIEW, S.REMOVED})
ORIGINAL_DELETED: Final = "original_deleted"


class AnalysisStatus(StrEnum):
    """Where the active analyzer is with a track (D-051); it never changes `TrackStatus`.

    `pending` until `tracks.analyze_track` stores a row of the active version (`done`) or
    runs out of retries (`failed`); a track rejected or failed in processing stays `pending`.
    """

    PENDING = "pending"
    DONE = "done"
    FAILED = "failed"


class IllegalTransitionError(ValueError):
    def __init__(self, current: TrackStatus, target: TrackStatus) -> None:
        super().__init__(f"A track cannot go from {current} to {target}.")
        self.current = current
        self.target = target


def can_transition(current: TrackStatus, target: TrackStatus) -> bool:
    return target in ALLOWED[current]


def check_transition(current: TrackStatus, target: TrackStatus) -> TrackStatus:
    """Return `target` if the move is allowed, else raise IllegalTransitionError."""
    if not can_transition(current, target):
        raise IllegalTransitionError(current, target)
    return target


# --- Upload rules (D-017) ---

# 200 MiB: the limit D-017 sets, read generously (209,715,200 bytes).
MAX_UPLOAD_BYTES: Final = 200 * 1024 * 1024
# The size of every part but the last when a file is sent in parts (D-076): S3 and R2 want at
# least 5 MiB, and R2 the same for all. 200 MiB are 25 parts; a cut-off loses 8 MiB at most
# per part being sent. Drafts keep the size they were made with.
PART_BYTES: Final = 8 * 1024 * 1024
MAX_COVER_BYTES: Final = 10 * 1024 * 1024
# A draft never completed is deleted with its objects after this long (#9).
DRAFT_TTL: Final = timedelta(hours=24)
# Who finishes an upload whose page was closed (D-074): the worker looks for the file this
# long after the draft was made, then this often. The two together with the cover's grace
# keep "ready within 5 minutes of the last byte"; all stay far below the time for which an
# idle worker waits for a scheduled job.
FIRST_ARRIVAL_CHECK: Final = timedelta(seconds=60)
ARRIVAL_CHECK_EVERY: Final = timedelta(seconds=120)
# How long the server waits for a promised cover after the audio arrived.
COVER_GRACE: Final = timedelta(seconds=120)
# A PUT may go on after its link expired, since the link is checked only when it starts. The
# worker keeps looking for this long; 45 minutes in all suffice for 200 MiB at 0.62 Mbit/s.
UPLOAD_IN_FLIGHT: Final = timedelta(minutes=30)
# Quota window: tracks created within the last 24 hours count, whatever their state.
QUOTA_WINDOW: Final = timedelta(hours=24)
# So many discarded drafts per window do not count: picking the wrong file is free (D-075).
FREE_DISCARDS: Final = 5
# Longest track the worker accepts (plan.md § 4); 20 minutes exactly still passes.
MAX_DURATION_MS: Final = 20 * 60 * 1000
# ISO base media brands of still images (HEIF, AVIF), not audio.
_IMAGE_BRANDS: Final = frozenset({b"heic", b"heix", b"mif1", b"msf1", b"avif", b"avis"})
# How many leading bytes `looks_like_audio` and `looks_like_image` need.
SNIFF_BYTES: Final = 4096

COVER_CONTENT_TYPES: Final = frozenset({"image/jpeg", "image/png", "image/webp"})
# Types a browser or Android reports for audio files besides audio/*.
EXTRA_AUDIO_CONTENT_TYPES: Final = frozenset({"application/ogg", "video/mp4", "video/webm"})


class RejectReason(StrEnum):
    """Why a track ended `rejected`; stored in `tracks.status_reason`."""

    TOO_LARGE = "too_large"
    NOT_AUDIO = "not_audio"
    TOO_LONG = "too_long"  # over 20 minutes, decided by the worker (#10)


def probe_rejection(has_audio: bool, duration_ms: int | None) -> RejectReason | None:
    """Why the worker turns a probed file away (#10), or None if it may be transcoded.

    An unknown duration passes here; the worker checks the transcoded file again.
    """
    if not has_audio or duration_ms == 0:
        return RejectReason.NOT_AUDIO
    if duration_ms is not None and duration_ms > MAX_DURATION_MS:
        return RejectReason.TOO_LONG
    return None


def is_audio_content_type(content_type: str) -> bool:
    return content_type.startswith("audio/") or content_type in EXTRA_AUDIO_CONTENT_TYPES


def quota_resets_at(oldest_in_window: datetime) -> datetime:
    """When the oldest upload in the window stops counting."""
    return oldest_in_window + QUOTA_WINDOW


def looks_like_audio(head: bytes) -> bool:
    """True when the first bytes carry the signature of an audio file.

    A cheap check at `complete` that turns away files that are obviously something
    else (text, images, documents) before the worker is woken; the worker's ffprobe
    (#10) stays the real check. Leading zero bytes are skipped, as some MP3 encoders
    pad the start.
    """
    if head[4:8] == b"ftyp":  # MP4 / M4A / 3GP, but not the image formats built on it
        return head[8:12] not in _IMAGE_BRANDS
    data = head.lstrip(b"\x00")
    if len(data) < 4:
        return False
    if data.startswith((b"ID3", b"fLaC", b"OggS", b"#!AMR", b"MAC ", b"wvpk", b"caff")):
        return True
    if data[:4] == b"\x1a\x45\xdf\xa3":  # Matroska / WebM (EBML)
        return True
    if data[:4] == b"\x30\x26\xb2\x75":  # ASF (WMA)
        return True
    if data[:4] in (b"RIFF", b"RF64") and data[8:12] == b"WAVE":
        return True
    if data[:4] == b"FORM" and data[8:12] in (b"AIFF", b"AIFC"):
        return True
    # MPEG audio frame (MP3, MP2) or AAC ADTS: 11 set sync bits.
    return data[0] == 0xFF and data[1] & 0xE0 == 0xE0


def looks_like_image(head: bytes) -> bool:
    """True for a JPEG, PNG or WebP signature (the cover types)."""
    return (
        head.startswith(b"\xff\xd8\xff")
        or head.startswith(b"\x89PNG\r\n\x1a\n")
        or (head[:4] == b"RIFF" and head[8:12] == b"WEBP")
    )
