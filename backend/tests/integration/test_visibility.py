"""The visibility helpers against Postgres: blocks both ways and removals (#26, D-043).

Each helper is run as the WHERE condition of a plain query, the way a read path (#19 to #25)
uses it, for the owner, a plain viewer, a signed-out viewer and viewers on either side of a
block.
"""

from collections.abc import Callable
from uuid import UUID

from sqlalchemy import Engine, text

from tests.conftest import (
    block,
    create_user,
    make_comment,
    make_playlist,
    make_track,
    set_row,
    unblock,
)
from tests.database import needs_database
from watify.visibility import (
    comment_visible,
    not_blocked_with,
    playlist_visible,
    profile_visible,
    track_visible,
    visibility_params,
)

pytestmark = needs_database


def seen(
    db: Engine, condition: Callable[[str], str], table: str, row_id: UUID, viewer: UUID | None
) -> bool:
    sql = f"SELECT EXISTS (SELECT 1 FROM {table} x WHERE x.id = :id AND {condition('x')})"
    with db.connect() as connection:
        found = connection.execute(text(sql), {"id": row_id, **visibility_params(viewer)})
        return bool(found.scalar_one())


def test_track_visible_hides_blocked_removed_and_unpublished_tracks(db: Engine) -> None:
    owner, plain, blocker, blocked = (create_user(db) for _ in range(4))
    track = make_track(db, owner)

    def who_sees() -> dict[str, bool]:
        viewers = {
            "owner": owner,
            "plain": plain,
            "signed_out": None,
            "blocker": blocker,
            "blocked": blocked,
        }
        return {name: seen(db, track_visible, "tracks", track, v) for name, v in viewers.items()}

    assert who_sees() == dict.fromkeys(["owner", "plain", "signed_out", "blocker", "blocked"], True)

    # A block hides the track both ways: the viewer who blocked the owner, and the viewer
    # the owner blocked. The owner still sees it.
    block(db, blocker, owner)
    block(db, owner, blocked)
    assert who_sees() == {
        "owner": True,
        "plain": True,
        "signed_out": True,
        "blocker": False,
        "blocked": False,
    }
    unblock(db, blocker, owner)
    unblock(db, owner, blocked)
    assert all(who_sees().values())

    # Removed, held and unpublished tracks: only the owner.
    for status in ("removed", "held_for_review", "ready", "draft"):
        set_row(db, "UPDATE tracks SET status = :s WHERE id = :id", s=status, id=track)
        assert who_sees() == {
            "owner": True,
            "plain": False,
            "signed_out": False,
            "blocker": False,
            "blocked": False,
        }, status
    set_row(db, "UPDATE tracks SET status = 'published' WHERE id = :id", id=track)
    set_row(db, "UPDATE tracks SET visibility = 'private' WHERE id = :id", id=track)
    assert not seen(db, track_visible, "tracks", track, plain)
    set_row(db, "UPDATE tracks SET visibility = 'public' WHERE id = :id", id=track)

    # An owner who was banned disappears from everyone but themself.
    set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=owner)
    assert seen(db, track_visible, "tracks", track, owner)
    assert not seen(db, track_visible, "tracks", track, plain)
    assert not seen(db, track_visible, "tracks", track, None)


def test_comment_visible_hides_removed_blocked_and_comments_on_hidden_tracks(db: Engine) -> None:
    owner, author, plain, blocker = (create_user(db) for _ in range(4))
    track = make_track(db, owner)
    comment = make_comment(db, track, author)

    def sees(viewer: UUID | None) -> bool:
        return seen(db, comment_visible, "comments", comment, viewer)

    assert sees(author) and sees(plain) and sees(owner) and sees(None)

    # The viewer blocked the author, or the author blocked the viewer: hidden.
    block(db, blocker, author)
    assert not sees(blocker)
    unblock(db, blocker, author)
    block(db, author, plain)
    assert not sees(plain)
    unblock(db, author, plain)
    assert sees(plain)

    # The track owner blocked the author: the owner no longer sees the comment, and the
    # author no longer sees the owner's track, so not the comment either.
    block(db, owner, author)
    assert not sees(owner)
    assert not sees(author)
    assert sees(plain)
    unblock(db, owner, author)

    # Moderator removal: only the author still sees it.
    set_row(db, "UPDATE comments SET removed_at = now() WHERE id = :id", id=comment)
    assert sees(author)
    assert not sees(plain) and not sees(owner) and not sees(None)
    set_row(db, "UPDATE comments SET removed_at = NULL WHERE id = :id", id=comment)

    # Deleted by its author or the track owner: hidden from everyone, the author included,
    # and so are the replies under it.
    reply = make_comment(db, track, plain)
    set_row(db, "UPDATE comments SET parent_id = :p WHERE id = :id", p=comment, id=reply)
    assert seen(db, comment_visible, "comments", reply, owner)
    set_row(db, "UPDATE comments SET deleted_at = now() WHERE id = :id", id=comment)
    assert not (sees(author) or sees(plain) or sees(owner) or sees(None))
    assert not seen(db, comment_visible, "comments", reply, owner)
    assert not seen(db, comment_visible, "comments", reply, plain)
    set_row(db, "UPDATE comments SET deleted_at = NULL WHERE id = :id", id=comment)

    # A comment on a track the viewer cannot see is hidden with it.
    set_row(db, "UPDATE tracks SET status = 'removed' WHERE id = :id", id=track)
    assert sees(owner)  # the owner still sees their own removed track and its comments
    assert not sees(plain) and not sees(author) and not sees(None)
    set_row(db, "UPDATE tracks SET status = 'published' WHERE id = :id", id=track)

    set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=author)
    assert not sees(plain)
    assert sees(author)


def test_playlist_visible_hides_private_removed_and_blocked_playlists(db: Engine) -> None:
    owner, plain, blocker, blocked = (create_user(db) for _ in range(4))
    playlist = make_playlist(db, owner)
    private = make_playlist(db, owner, visibility="private")

    def sees(row: UUID, viewer: UUID | None) -> bool:
        return seen(db, playlist_visible, "playlists", row, viewer)

    assert sees(playlist, owner) and sees(playlist, plain) and sees(playlist, None)
    assert sees(private, owner)
    assert not sees(private, plain) and not sees(private, None)

    block(db, blocker, owner)
    block(db, owner, blocked)
    assert not sees(playlist, blocker) and not sees(playlist, blocked)
    assert sees(playlist, owner) and sees(playlist, plain)
    unblock(db, blocker, owner)
    unblock(db, owner, blocked)

    moderator = create_user(db)
    set_row(
        db,
        "UPDATE playlists SET removed_at = now(), removed_by = :m WHERE id = :id",
        m=moderator,
        id=playlist,
    )
    assert sees(playlist, owner)
    assert not sees(playlist, plain) and not sees(playlist, None)
    set_row(
        db, "UPDATE playlists SET removed_at = NULL, removed_by = NULL WHERE id = :id", id=playlist
    )
    assert sees(playlist, plain)

    set_row(db, "UPDATE users SET status = 'banned' WHERE id = :id", id=owner)
    assert not sees(playlist, plain)


def test_profile_visible_hides_blocked_banned_and_deleted_users(db: Engine) -> None:
    user, plain, blocker, blocked = (create_user(db) for _ in range(4))

    def sees(viewer: UUID | None) -> bool:
        return seen(db, profile_visible, "users", user, viewer)

    assert sees(user) and sees(plain) and sees(None)
    block(db, blocker, user)
    block(db, user, blocked)
    assert not sees(blocker) and not sees(blocked)
    assert sees(user) and sees(plain)
    for status in ("banned", "deleted"):
        set_row(db, "UPDATE users SET status = :s WHERE id = :id", s=status, id=user)
        assert sees(user)
        assert not sees(plain) and not sees(None), status


def test_not_blocked_with_filters_any_user_column(db: Engine) -> None:
    viewer, friend, blocked, blocker = (create_user(db) for _ in range(4))
    block(db, viewer, blocked)
    block(db, blocker, viewer)
    ids = [friend, blocked, blocker]
    with db.connect() as connection:
        rows = connection.execute(
            text(f"SELECT u.id FROM users u WHERE u.id = ANY(:ids) AND {not_blocked_with('u.id')}"),
            {"ids": ids, **visibility_params(viewer)},
        )
        assert [row.id for row in rows] == [friend]
