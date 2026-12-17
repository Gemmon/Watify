"""Who may see what: one SQL condition per kind of content (plan.md § 4 and § 10, #9, #26).

Every query that returns content to a caller adds the condition for its kind to its WHERE
clause and passes `visibility_params(viewer_id)` (the viewer is None when signed out):

    sql = f"SELECT ... FROM tracks t WHERE t.id = :id AND {track_visible('t')}"
    await session.execute(text(sql), {"id": track_id, **visibility_params(viewer_id)})

| Helper | Alias is a row of | Visible to others when |
|---|---|---|
| `track_visible` | `tracks` | `published`, `public`, owner active, no block with the owner |
| `comment_visible` | `comments` | not deleted or removed, author active, no block, track visible |
| `playlist_visible` | `playlists` | `public`, not removed, owner active, no block with the owner |
| `profile_visible` | `users` | active and no block with the user |

The owner (track, playlist), the author (comment) or the user themself (profile) always sees
their own row, removed or not, so they can read the status. A track its owner deleted
(`deleted_at`, #122) is the exception: it is `removed` and kept only for moderators. So is a
comment whose track is hidden from the author too, and one its author or the track's owner deleted
(`deleted_at`, D-054), which hides it, and the replies under it, from everyone.
"No block" means neither the viewer blocked the owner nor the owner blocked the viewer:
blocks hide content both ways (D-029). Moderator removals are the `removed` track status and
the `removed_at` columns, so a removed item is hidden by the same conditions. An
owner whose account is `banned` or `deleted` is hidden.

Lists and joins that need only the block rule (a follower list, a like count, a feed of
users) use `not_blocked_with(user_id_column)`. A list of tracks inside another thing (a
playlist's entries, a comment's track) still applies `track_visible` to each track.

Moderators read content through `/admin/moderation`, not through these conditions.
"""

import re
from typing import Final
from uuid import UUID

VIEWER_PARAM: Final = "visibility_viewer_id"

_ALIAS = re.compile(r"[a-z_][a-z0-9_]*")
_COLUMN = re.compile(r"[a-z_][a-z0-9_]*\.[a-z_][a-z0-9_]*")
# Aliases the conditions use inside their own subqueries; a caller's alias may not collide.
_RESERVED_PREFIX: Final = "vis_"


def _check_alias(alias: str) -> str:
    if not _ALIAS.fullmatch(alias) or alias.startswith(_RESERVED_PREFIX):
        raise ValueError(f"not a plain SQL alias: {alias!r}")
    return alias


def not_blocked_with(user_id_sql: str) -> str:
    """SQL condition: no block either way between the viewer and the user `user_id_sql`.

    `user_id_sql` is a column reference such as `t.owner_id`; it must not hold user input.
    """
    if not _COLUMN.fullmatch(user_id_sql):
        raise ValueError(f"not a plain column reference: {user_id_sql!r}")
    return (
        "NOT EXISTS (SELECT 1 FROM blocks vis_b WHERE "
        f"(vis_b.blocker_id = :{VIEWER_PARAM} AND vis_b.blocked_id = {user_id_sql}) "
        f"OR (vis_b.blocker_id = {user_id_sql} AND vis_b.blocked_id = :{VIEWER_PARAM}))"
    )


def _active(user_id_sql: str) -> str:
    return (
        f"EXISTS (SELECT 1 FROM users vis_u "
        f"WHERE vis_u.id = {user_id_sql} AND vis_u.status = 'active')"
    )


def track_visible(alias: str = "tracks") -> str:
    """SQL condition: the track row `alias` is visible to the viewer `:visibility_viewer_id`.

    A null viewer (signed out) never matches `owner_id`, so only public published tracks of
    active owners remain.
    """
    return _track_visible(_check_alias(alias))


def comment_visible(alias: str = "comments") -> str:
    """SQL condition: the comment row `alias` is visible to the viewer.

    The track the comment sits on must be visible to the viewer as well.
    """
    _check_alias(alias)
    author = f"{alias}.author_id"
    return (
        f"({alias}.deleted_at IS NULL"
        f" AND NOT EXISTS (SELECT 1 FROM comments vis_p WHERE vis_p.id = {alias}.parent_id"
        " AND vis_p.deleted_at IS NOT NULL)"
        f" AND EXISTS (SELECT 1 FROM tracks vis_t WHERE vis_t.id = {alias}.track_id"
        f" AND {_track_visible('vis_t')})"
        f" AND ({author} = :{VIEWER_PARAM}"
        f" OR ({alias}.removed_at IS NULL AND {_active(author)} AND {not_blocked_with(author)})))"
    )


def playlist_visible(alias: str = "playlists", *, by_link: bool = False) -> str:
    """SQL condition: the playlist row `alias` is visible to the viewer.

    `by_link` is for opening one playlist by its id, as its link does: an `unlisted` playlist
    opens then (D-087), but no listing shows it.
    """
    _check_alias(alias)
    owner = f"{alias}.owner_id"
    shown = "('public', 'unlisted')" if by_link else "('public')"
    return (
        f"({owner} = :{VIEWER_PARAM}"
        f" OR ({alias}.visibility IN {shown} AND {alias}.removed_at IS NULL"
        f" AND {_active(owner)} AND {not_blocked_with(owner)}))"
    )


def profile_visible(alias: str = "users") -> str:
    """SQL condition: the profile of the `users` row `alias` is visible to the viewer."""
    _check_alias(alias)
    return (
        f"({alias}.id = :{VIEWER_PARAM}"
        f" OR ({alias}.status = 'active' AND {not_blocked_with(f'{alias}.id')}))"
    )


def _track_visible(alias: str) -> str:
    owner = f"{alias}.owner_id"
    return (
        f"(({owner} = :{VIEWER_PARAM} AND {alias}.deleted_at IS NULL)"
        f" OR ({alias}.status = 'published' AND {alias}.visibility = 'public'"
        f" AND {_active(owner)} AND {not_blocked_with(owner)}))"
    )


def visibility_params(viewer_id: UUID | None) -> dict[str, UUID | None]:
    return {VIEWER_PARAM: viewer_id}
