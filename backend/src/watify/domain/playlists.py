"""Playlist rules that need no database (#19, #115)."""

from enum import StrEnum


class PlaylistVisibility(StrEnum):
    """Who may open a playlist (D-052, D-087).

    `unlisted` opens for anyone with its link, but is listed nowhere: not on the owner's
    profile, not in search. Tracks keep `public` and `private` only.
    """

    PUBLIC = "public"
    UNLISTED = "unlisted"
    PRIVATE = "private"
