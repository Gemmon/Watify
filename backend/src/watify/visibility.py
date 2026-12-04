"""Who may see a track: one SQL condition for every track read (plan.md § 4, #9).

Every query that returns tracks to a caller (track page, stream, search, browse, feeds,
recommendations, playlists) adds `track_visible(alias)` to its WHERE clause and passes
`visibility_params(viewer_id)`:

    sql = f"SELECT ... FROM tracks t WHERE t.id = :id AND {track_visible('t')}"
    await session.execute(text(sql), {"id": track_id, **visibility_params(viewer_id)})

Rules: the owner always sees their own tracks, in any state; anyone else, signed in or
not, sees a track only when it is `published` and its visibility is `public`. #26 adds
blocks (either way) and moderator removals here, so every read path picks them up.
"""

import re
from typing import Final
from uuid import UUID

VIEWER_PARAM: Final = "visibility_viewer_id"

_ALIAS = re.compile(r"[a-z_][a-z0-9_]*")


def track_visible(alias: str = "tracks") -> str:
    """SQL condition: the track row `alias` is visible to the viewer `:visibility_viewer_id`.

    A null viewer (signed out) never matches `owner_id`, so only public published tracks
    remain.
    """
    if not _ALIAS.fullmatch(alias):
        raise ValueError(f"not a plain SQL alias: {alias!r}")
    return (
        f"({alias}.owner_id = :{VIEWER_PARAM}"
        f" OR ({alias}.status = 'published' AND {alias}.visibility = 'public'))"
    )


def visibility_params(viewer_id: UUID | None) -> dict[str, UUID | None]:
    return {VIEWER_PARAM: viewer_id}
