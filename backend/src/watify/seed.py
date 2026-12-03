"""Seed development data: `uv run python -m watify.seed [--tracks N] [--force]`.

Writes only rows of the migration-0001 schema, with plain SQL, and is idempotent: every row has
a fixed id (UUIDv5) and is inserted with ON CONFLICT DO NOTHING, so a second run changes nothing.
Seeded accounts have no password and cannot log in; they exist for data and queries.

Refuses to run against production: ENVIRONMENT=production, or NEON_BRANCH naming the production
branch (`main`, `production`), unless `--force` is given.
"""

import argparse
import os
import sys
import uuid
from datetime import UTC, datetime

from sqlalchemy import Connection, create_engine, text

from watify.settings import Settings

NAMESPACE = uuid.UUID("5a7e1f00-0000-4000-8000-000000000007")
PRODUCTION_BRANCHES = {"main", "production"}
MODEL_VERSION = "seed-1"

# (key, display name, role)
USERS = [
    ("admin", "Seed Admin", "admin"),
    ("uploader1", "Seed Uploader One", "user"),
    ("uploader2", "Seed Uploader Two", "user"),
    ("listener1", "Seed Listener One", "user"),
    ("listener2", "Seed Listener Two", "user"),
]
# (key, title, uploader, top genre, bpm)
TRACKS = [
    ("t1", "Seed Techno 128", "uploader1", "Electronic", 128.0),
    ("t2", "Seed House 120", "uploader1", "Electronic", 120.0),
    ("t3", "Seed Hip Hop 90", "uploader2", "Hip Hop", 90.0),
    ("t4", "Seed Drum and Bass 174", "uploader2", "Electronic", 174.0),
    ("t5", "Seed Rock 120", "uploader2", "Rock", 120.0),
]
FOLLOWS = [("listener1", "uploader1"), ("listener1", "uploader2"), ("listener2", "uploader1")]
LIKES = [("listener1", "t1"), ("listener1", "t3"), ("listener2", "t1"), ("listener2", "t4")]
PLAYLISTS = [("p1", "listener1", "Seed Favourites", ["t1", "t3", "t4"])]


def _id(*parts: str) -> uuid.UUID:
    return uuid.uuid5(NAMESPACE, "/".join(parts))


def check_not_production(environment: str, neon_branch: str | None, force: bool) -> None:
    if force:
        return
    if environment == "production" or (neon_branch or "").lower() in PRODUCTION_BRANCHES:
        raise SystemExit(
            "refusing to seed: this looks like production "
            f"(ENVIRONMENT={environment}, NEON_BRANCH={neon_branch}); pass --force to override"
        )


def seed(connection: Connection, extra_tracks: int = 0) -> None:
    now = datetime.now(UTC)
    for key, name, role in USERS:
        connection.execute(
            text(
                "INSERT INTO users (id, email, email_verified_at, display_name, role) "
                "VALUES (:id, :email, :now, :name, :role) ON CONFLICT DO NOTHING"
            ),
            {
                "id": _id("user", key),
                "email": f"{key}@seed.watify.test",
                "now": now,
                "name": name,
                "role": role,
            },
        )
    for key, title, uploader, genre, bpm in TRACKS:
        track_id = _id("track", key)
        connection.execute(
            text(
                "INSERT INTO tracks (id, owner_id, title, status, duration_ms, published_at) "
                "VALUES (:id, :owner, :title, 'published', 30000, :now) ON CONFLICT DO NOTHING"
            ),
            {"id": track_id, "owner": _id("user", uploader), "title": title, "now": now},
        )
        connection.execute(
            text(
                "INSERT INTO track_analysis (id, track_id, analyzer, model_id, model_version,"
                " bpm, top_genre) VALUES (:id, :track, 'seed', 'seed', :mv, :bpm, :genre) "
                "ON CONFLICT DO NOTHING"
            ),
            {
                "id": _id("analysis", key),
                "track": track_id,
                "mv": MODEL_VERSION,
                "bpm": bpm,
                "genre": genre,
            },
        )
        connection.execute(
            text(
                "INSERT INTO track_stats (track_id, play_count, like_count) "
                "VALUES (:track, 0, 0) ON CONFLICT DO NOTHING"
            ),
            {"track": track_id},
        )
    for follower, followee in FOLLOWS:
        connection.execute(
            text(
                "INSERT INTO follows (follower_id, followee_id) VALUES (:a, :b) "
                "ON CONFLICT DO NOTHING"
            ),
            {"a": _id("user", follower), "b": _id("user", followee)},
        )
    for user, track in LIKES:
        connection.execute(
            text("INSERT INTO likes (user_id, track_id) VALUES (:u, :t) ON CONFLICT DO NOTHING"),
            {"u": _id("user", user), "t": _id("track", track)},
        )
    for key, owner, title, members in PLAYLISTS:
        playlist_id = _id("playlist", key)
        connection.execute(
            text(
                "INSERT INTO playlists (id, owner_id, title) VALUES (:id, :owner, :title) "
                "ON CONFLICT DO NOTHING"
            ),
            {"id": playlist_id, "owner": _id("user", owner), "title": title},
        )
        for position, track in enumerate(members):
            connection.execute(
                text(
                    # ON CONFLICT cannot use the deferrable primary key as its arbiter.
                    "INSERT INTO playlist_tracks (playlist_id, position, track_id) "
                    "SELECT :p, :pos, :t WHERE NOT EXISTS ("
                    "SELECT 1 FROM playlist_tracks WHERE playlist_id = :p AND position = :pos)"
                ),
                {"p": playlist_id, "pos": position, "t": _id("track", track)},
            )
    for user, track in LIKES:
        for event, listened in (("start", None), ("end", 45000)):
            connection.execute(
                text(
                    "INSERT INTO listen_events (user_id, track_id, event, position_ms,"
                    " listened_ms, source, client_event_id, occurred_at) "
                    "VALUES (:u, :t, :e, 0, :l, 'track', :cid, :now) ON CONFLICT DO NOTHING"
                ),
                {
                    "u": _id("user", user),
                    "t": _id("track", track),
                    "e": event,
                    "l": listened,
                    "cid": _id("listen", user, track, event),
                    "now": now,
                },
            )
    if extra_tracks:
        # Bulk rows for benchmarks (#22, #24): deterministic ids, so reruns add nothing.
        owner = _id("user", "uploader1")
        connection.execute(
            text(
                "INSERT INTO tracks (id, owner_id, title, status, duration_ms, published_at) "
                "VALUES (:id, :owner, :title, 'published', 180000, :now) ON CONFLICT DO NOTHING"
            ),
            [
                {"id": _id("bulk", str(n)), "owner": owner, "title": f"Bulk track {n}", "now": now}
                for n in range(1, extra_tracks + 1)
            ],
        )


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(prog="python -m watify.seed")
    parser.add_argument("--tracks", type=int, default=0, help="also insert N bulk tracks")
    parser.add_argument("--force", action="store_true", help="skip the production check")
    args = parser.parse_args(argv)
    settings = Settings()
    check_not_production(settings.environment, os.environ.get("NEON_BRANCH"), args.force)
    engine = create_engine(settings.database_url.get_secret_value())
    with engine.begin() as connection:
        seed(connection, args.tracks)
    print("seeded", file=sys.stderr)


if __name__ == "__main__":
    main()
