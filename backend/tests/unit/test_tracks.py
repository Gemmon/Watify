"""The track state machine, the upload checks and the upload request rules (#9)."""

import itertools
from datetime import UTC, datetime, timedelta
from typing import Any

import pytest
from pydantic import ValidationError

from watify import queue
from watify.api.routers.uploads import NewTrack, TrackChanges
from watify.domain.tracks import (
    ALLOWED,
    ARRIVAL_CHECK_EVERY,
    COMPLETED,
    COVER_GRACE,
    FIRST_ARRIVAL_CHECK,
    PROCESSED,
    IllegalTransitionError,
    TrackStatus,
    can_transition,
    check_transition,
    is_audio_content_type,
    looks_like_audio,
    looks_like_image,
    quota_resets_at,
)
from watify.visibility import track_visible, visibility_params
from watify.worker import STAY_UP_FOR_JOBS_DUE_WITHIN_SECONDS

S = TrackStatus

HAPPY_PATH = [S.DRAFT, S.UPLOADED, S.PROCESSING, S.READY, S.PUBLISHED]


def test_every_state_has_its_transitions() -> None:
    assert set(ALLOWED) == set(TrackStatus)
    assert {s.value for s in TrackStatus} == {
        "draft",
        "uploaded",
        "processing",
        "ready",
        "published",
        "rejected",
        "failed",
        "held_for_review",
        "removed",
    }


def test_the_happy_path_is_allowed() -> None:
    for current, target in itertools.pairwise(HAPPY_PATH):
        assert check_transition(current, target) is target


@pytest.mark.parametrize(
    ("current", "target"),
    [
        (S.DRAFT, S.READY),
        (S.DRAFT, S.PUBLISHED),
        (S.UPLOADED, S.PUBLISHED),
        (S.PROCESSING, S.PUBLISHED),
        (S.REJECTED, S.UPLOADED),
        (S.FAILED, S.READY),
        (S.PUBLISHED, S.DRAFT),
        (S.READY, S.READY),
    ],
)
def test_illegal_transitions_raise(current: TrackStatus, target: TrackStatus) -> None:
    assert not can_transition(current, target)
    with pytest.raises(IllegalTransitionError) as raised:
        check_transition(current, target)
    assert (raised.value.current, raised.value.target) == (current, target)


def test_branches_off_the_happy_path() -> None:
    assert can_transition(S.DRAFT, S.REJECTED)
    assert can_transition(S.PROCESSING, S.REJECTED)
    assert can_transition(S.PROCESSING, S.FAILED)
    assert can_transition(S.PROCESSING, S.HELD_FOR_REVIEW)
    assert can_transition(S.FAILED, S.PROCESSING)  # an admin retries the job
    assert can_transition(S.PUBLISHED, S.REMOVED)
    assert can_transition(S.REMOVED, S.PUBLISHED)  # a moderator restores it
    assert ALLOWED[S.REJECTED] == frozenset()


def test_repeat_sets() -> None:
    assert S.DRAFT not in COMPLETED and S.REJECTED not in COMPLETED
    assert S.UPLOADED in COMPLETED and S.PUBLISHED in COMPLETED
    assert S.PROCESSING not in PROCESSED and S.UPLOADED not in PROCESSED
    assert S.READY in PROCESSED and S.REJECTED in PROCESSED


@pytest.mark.parametrize(
    "head",
    [
        b"ID3\x04\x00\x00\x00\x00\x00\x00",
        b"\xff\xfb\x90\x64" + b"\x00" * 10,  # MPEG-1 layer III frame
        b"\xff\xf1\x50\x80" + b"\x00" * 10,  # AAC ADTS
        b"\x00\x00\x00\xff\xfb\x90\x64",  # zero padding first
        b"fLaC\x00\x00\x00\x22",
        b"OggS\x00\x02",
        b"RIFF\x24\x08\x00\x00WAVEfmt ",
        b"RF64\xff\xff\xff\xffWAVEds64",
        b"FORM\x00\x00\x00\x00AIFFCOMM",
        b"\x00\x00\x00\x20ftypM4A \x00\x00\x00\x00",
        b"\x1a\x45\xdf\xa3\x01\x00\x00\x00",
        b"\x30\x26\xb2\x75\x8e\x66\xcf\x11",
        b"#!AMR\n",
        b"caff\x00\x01",
    ],
)
def test_audio_signatures_pass(head: bytes) -> None:
    assert looks_like_audio(head)


@pytest.mark.parametrize(
    "head",
    [
        b"",
        b"\x00\x00\x00",
        b"hello, this is a text file\n",
        b"\x89PNG\r\n\x1a\n\x00\x00",
        b"\xff\xd8\xff\xe0\x00\x10JFIF",  # JPEG: 0xFF then 0xD8 is no frame sync
        b"%PDF-1.7\n",
        b"PK\x03\x04\x14\x00",
        b"RIFF\x24\x08\x00\x00AVI LIST",
        b"<!DOCTYPE html>",
        b"\x00\x00\x00\x1cftypheic\x00\x00\x00\x00",
    ],
)
def test_other_files_do_not_pass_as_audio(head: bytes) -> None:
    assert not looks_like_audio(head)


def test_image_signatures() -> None:
    assert looks_like_image(b"\xff\xd8\xff\xe0\x00\x10JFIF")
    assert looks_like_image(b"\x89PNG\r\n\x1a\n\x00")
    assert looks_like_image(b"RIFF\x00\x00\x00\x00WEBPVP8 ")
    assert not looks_like_image(b"GIF89a")
    assert not looks_like_image(b"ID3\x04")


def test_audio_content_types() -> None:
    for value in ("audio/mpeg", "audio/x-m4a", "audio/flac", "application/ogg", "video/mp4"):
        assert is_audio_content_type(value)
    for value in ("image/png", "text/plain", "application/octet-stream", "video/x-msvideo"):
        assert not is_audio_content_type(value)


def test_quota_resets_a_day_after_the_oldest_upload() -> None:
    oldest = datetime(2026, 12, 4, 10, 0, tzinfo=UTC)
    assert quota_resets_at(oldest) == oldest + timedelta(hours=24)


def body(**changes: Any) -> dict[str, Any]:
    values: dict[str, Any] = {"title": "  Night drive  ", "content_type": "Audio/MPEG"}
    values.update(changes)
    return values


def test_new_track_normalises_its_fields() -> None:
    new = NewTrack.model_validate(body(tags=[" House ", "house", "Deep"]))
    assert new.title == "Night drive"
    assert new.content_type == "audio/mpeg"
    assert new.tags == ["house", "deep"]
    assert new.visibility == "public"
    assert new.cover_content_type is None


@pytest.mark.parametrize(
    "changes",
    [
        {"content_type": "image/png"},
        {"content_type": "text/plain"},
        {"content_type": "audio/mpeg\r\nX-Evil: 1"},
        {"content_type": "audio"},
        {"title": "   "},
        {"tags": [f"t{n}" for n in range(11)]},
        {"cover_content_type": "image/gif"},
        {"visibility": "friends"},
    ],
)
def test_new_track_refuses(changes: dict[str, Any]) -> None:
    with pytest.raises(ValidationError):
        NewTrack.model_validate(body(**changes))


def test_track_changes_hold_only_what_was_sent() -> None:
    assert TrackChanges.model_validate({}).columns() == {}
    sent = {"title": "  New name ", "tags": ["House", "house"], "visibility": "private"}
    assert TrackChanges.model_validate(sent).columns() == {
        "title": "New name",
        "tags": ["house"],
        "visibility": "private",
    }
    # As in POST /tracks, an empty description is none.
    for empty in (None, "", "  "):
        assert TrackChanges.model_validate({"description": empty}).columns() == {
            "description": None
        }


@pytest.mark.parametrize(
    "sent",
    [
        {"title": ""},
        {"title": "x" * 201},
        {"title": None},
        {"description": "x" * 5001},
        {"tags": None},
        {"tags": [f"tag{n}" for n in range(11)]},
        {"visibility": "friends"},
        {"visibility": None},
        {"publish_when_ready": None},
        {"details_pending": True},
        {"details_pending": None},
    ],
)
def test_track_changes_refuse(sent: dict[str, Any]) -> None:
    with pytest.raises(ValidationError):
        TrackChanges.model_validate(sent)


def test_visibility_condition() -> None:
    condition = track_visible("t")
    assert "t.owner_id = :visibility_viewer_id" in condition
    assert "t.status = 'published'" in condition
    assert "t.visibility = 'public'" in condition
    assert visibility_params(None) == {"visibility_viewer_id": None}
    with pytest.raises(ValueError, match="alias"):
        track_visible("t; DROP TABLE tracks")


def test_the_server_looks_often_enough_to_keep_five_minutes() -> None:
    # The file can arrive just after a look; the next one finds it, or first waits for a
    # promised cover. What is left is for processing (about 15 s a track, D-072).
    slowest = max(FIRST_ARRIVAL_CHECK, ARRIVAL_CHECK_EVERY, COVER_GRACE)
    assert timedelta(minutes=5) - slowest >= timedelta(minutes=2)
    # An idle worker stays up for a job that is due this soon, with room to spare.
    assert slowest.total_seconds() * 2 < STAY_UP_FOR_JOBS_DUE_WITHIN_SECONDS


def test_the_track_tasks_are_registered() -> None:
    assert queue.find_task("tracks.process_track").queue == queue.QUEUE
    analyze = queue.find_task("tracks.analyze_track")
    assert analyze.queue == queue.QUEUE
    # Its own retries, spaced wider than processing's: 30, 60, 120 s (D-051).
    assert analyze.retry_strategy == queue.Backoff(retries=3, base_seconds=30.0)
    # The look for an arrived file does not wait behind a batch of uploads (D-074).
    assert queue.find_task("tracks.finish_upload").priority > 0
    assert "tracks.delete_stale_drafts" in {job.kind for job in queue.PERIODIC_JOBS}
