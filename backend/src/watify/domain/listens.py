"""Listen events and likes: the rules that need no database (plan.md § 7, #18, D-042)."""

import re
from datetime import timedelta
from enum import StrEnum
from typing import Final

# A listen counts as a play at this many milliseconds listened or more.
PLAY_THRESHOLD_MS: Final = 30_000
# A `start` with no `end` after this long (since the server received it) is closed.
OPEN_START_TTL: Final = timedelta(hours=24)
# Raw events older than this roll up into `listen_daily` and are deleted.
RETENTION: Final = timedelta(days=180)
# Events per `POST /listens`.
MAX_BATCH: Final = 100
# More than a day in one listen is a broken client; the row would skew every sum.
MAX_LISTENED_MS: Final = 24 * 60 * 60 * 1000

RECS_SHELVES: Final = ("for_you", "because_you_listened", "popular_in_genres", "more_like_this")
SOURCE_PATTERN: Final = r"^(search|playlist|feed|track|recs:(" + "|".join(RECS_SHELVES) + r"))$"
_SOURCE = re.compile(SOURCE_PATTERN)


class ListenEventType(StrEnum):
    START = "start"
    END = "end"


class EndReason(StrEnum):
    COMPLETE = "complete"  # the track played to its end
    SKIP = "skip"  # the listener moved on
    STOP = "stop"  # the listener paused and left, or stopped
    CLOSE = "close"  # the app closed, or the nightly job closed an orphaned start


def is_valid_source(source: str) -> bool:
    return _SOURCE.fullmatch(source) is not None


def counts_as_play(listened_ms: int | None) -> bool:
    return listened_ms is not None and listened_ms >= PLAY_THRESHOLD_MS
