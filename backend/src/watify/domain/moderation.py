"""Moderation rules: what can be reported, which action fits which target (#26, D-029, D-043).

Pure Python: the database writes live in `watify.moderation`.
"""

from enum import StrEnum
from typing import Final


class TargetType(StrEnum):
    """What a report or moderator action points at; `user` is the profile (D-029)."""

    TRACK = "track"
    COMMENT = "comment"
    USER = "user"
    PLAYLIST = "playlist"


class ReportReason(StrEnum):
    COPYRIGHT = "copyright"
    ABUSE = "abuse"
    SPAM = "spam"
    OTHER = "other"


class ModAction(StrEnum):
    REMOVE = "remove"
    RESTORE = "restore"
    CLEAR_PROFILE = "clear_profile"
    WARN = "warn"
    BAN = "ban"
    SUSPEND = "suspend"
    UPHOLD_COPYRIGHT_STRIKE = "uphold_copyright_strike"


T = TargetType
A = ModAction

# The repeat-infringer rule (D-029, docs/legal/copyright.md): the third upheld strike
# bans uploads.
STRIKES_FOR_UPLOAD_BAN: Final = 3

CONTENT: Final = frozenset({T.TRACK, T.COMMENT, T.PLAYLIST})

# Which targets each action applies to. `restore` on a user lifts a ban.
ACTION_TARGETS: Final = {
    A.REMOVE: CONTENT,
    A.RESTORE: frozenset(set(T)),
    A.CLEAR_PROFILE: frozenset({T.USER}),
    A.WARN: frozenset(set(T)),
    A.BAN: frozenset({T.USER}),
    A.SUSPEND: frozenset({T.USER}),
    A.UPHOLD_COPYRIGHT_STRIKE: frozenset({T.TRACK}),
}


def action_fits(action: ModAction, target_type: TargetType) -> bool:
    return target_type in ACTION_TARGETS[action]


def uploads_banned_after(upheld_strikes: int) -> bool:
    """True when this many upheld copyright strikes ban the user from uploading."""
    return upheld_strikes >= STRIKES_FOR_UPLOAD_BAN
