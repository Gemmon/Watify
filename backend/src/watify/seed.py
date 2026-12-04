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

# Synthetic embeddings (#24): Discogs-EffNet's 1280 dimensions, written with the seed's
# MODEL_VERSION, so set ACTIVE_ANALYZER_VERSION=seed-1 to read them.
EMBEDDING_DIMENSIONS = 1280
EMBEDDING_CLUSTERS = 40
GROUP_SCALE = 0.5
NOISE_SCALE = 0.5
BULK_TRACKS_PER_UPLOADER = 20
GENRE_CLUSTERS = {"Electronic": 0, "Hip Hop": 1, "Rock": 2}
# The named uploaders' offset groups; bulk uploaders use 0 to 499 as well, so seeded
# tracks also have bulk neighbours.
NAMED_UPLOADER_GROUPS = {"uploader1": 0, "uploader2": 1}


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
    seed_embeddings(
        connection,
        [
            (_id("track", key), GENRE_CLUSTERS[genre], NAMED_UPLOADER_GROUPS[uploader])
            for key, _, uploader, genre, _ in TRACKS
        ],
    )
    if extra_tracks:
        seed_bulk_tracks(connection, extra_tracks, now)


def bulk_uploader(n: int) -> int:
    """The bulk uploader of bulk track n (1-based): 20 consecutive tracks each."""
    return (n - 1) // BULK_TRACKS_PER_UPLOADER


def bulk_cluster(uploader: int) -> int:
    """Each bulk uploader's tracks sit in one cluster; a cluster has about 12 uploaders."""
    return uploader % EMBEDDING_CLUSTERS


def seed_bulk_tracks(connection: Connection, count: int, now: datetime) -> None:
    """Bulk rows for benchmarks (#22, #24): deterministic ids, so reruns add nothing.

    Every 20 tracks have their own uploader, and every track an embedding near its
    uploader's and its cluster's (`seed_embeddings`), so nearest neighbours, MMR and the
    per-uploader cap have something to work on.
    """
    uploaders = range(bulk_uploader(count) + 1)
    connection.execute(
        text(
            "INSERT INTO users (id, email, email_verified_at, display_name) "
            "VALUES (:id, :email, :now, :name) ON CONFLICT DO NOTHING"
        ),
        [
            {
                "id": _id("bulk-user", str(u)),
                "email": f"bulk-uploader-{u}@seed.watify.test",
                "now": now,
                "name": f"Bulk Uploader {u}",
            }
            for u in uploaders
        ],
    )
    numbers = range(1, count + 1)
    connection.execute(
        text(
            "INSERT INTO tracks (id, owner_id, title, status, duration_ms, published_at) "
            "VALUES (:id, :owner, :title, 'published', 180000, :now) ON CONFLICT DO NOTHING"
        ),
        [
            {
                "id": _id("bulk", str(n)),
                "owner": _id("bulk-user", str(bulk_uploader(n))),
                "title": f"Bulk track {n}",
                "now": now,
            }
            for n in numbers
        ],
    )
    seed_embeddings(
        connection,
        [(_id("bulk", str(n)), bulk_cluster(bulk_uploader(n)), bulk_uploader(n)) for n in numbers],
    )


def _uniform(row: str, salt: float) -> str:
    """SQL: a value in [-1, 1) that depends only on (`row`, d, salt), not on query order."""
    x = f"(sin({row} * 12.9898 + d * 78.233 + {salt}) * 43758.5453)"
    return f"(2 * ({x} - floor({x})) - 1)"


def seed_embeddings(connection: Connection, tracks: list[tuple[uuid.UUID, int, int]]) -> None:
    """Synthetic 1280-d embeddings for (track id, cluster, group), generated in Postgres.

    embedding = cluster centre + GROUP_SCALE * group offset + NOISE_SCALE * track noise,
    each component uniform in [-1, 1]. Cosine similarity is then about 0.83 within a group
    (an uploader), 0.67 within a cluster and 0 across clusters. Centres and offsets are a
    hash of their numbers, so they are the same on every run; rows that exist are kept.
    """
    if not tracks:
        return
    connection.execute(text("SELECT setseed(0.24)"))
    connection.execute(
        # Only constant SQL fragments are interpolated; every value is bound.
        # nosemgrep: avoid-sqlalchemy-text
        text(
            "WITH wanted AS ("
            " SELECT * FROM unnest(CAST(:ids AS uuid[]), CAST(:clusters_of AS int[]),"
            " CAST(:groups_of AS int[])) AS w(track_id, cluster, grp)"
            "), centres AS MATERIALIZED ("
            f" SELECT c, array_agg({_uniform('c', 0.5)} ORDER BY d) AS v"
            " FROM (SELECT DISTINCT cluster AS c FROM wanted) cs, generate_series(1, :dims) d"
            " GROUP BY c"
            "), offsets AS MATERIALIZED ("
            f" SELECT g, array_agg({_uniform('g', 0.25)} * :group_scale ORDER BY d) AS v"
            " FROM (SELECT DISTINCT grp AS g FROM wanted) gs, generate_series(1, :dims) d"
            " GROUP BY g"
            ")"
            " INSERT INTO track_embeddings_discogs_effnet (track_id, model_version, embedding)"
            " SELECT w.track_id, :mv, CAST(CAST(ARRAY("
            "  SELECT c.v[d] + o.v[d] + (random() * 2 - 1) * :noise_scale"
            "  FROM generate_series(1, :dims) d ORDER BY d"
            " ) AS vector) AS halfvec)"
            " FROM wanted w JOIN centres c ON c.c = w.cluster JOIN offsets o ON o.g = w.grp"
            " ORDER BY w.track_id"
            " ON CONFLICT (track_id) DO NOTHING"
        ),
        {
            "dims": EMBEDDING_DIMENSIONS,
            "group_scale": GROUP_SCALE,
            "noise_scale": NOISE_SCALE,
            "ids": [track_id for track_id, _, _ in tracks],
            "clusters_of": [cluster for _, cluster, _ in tracks],
            "groups_of": [group for _, _, group in tracks],
            "mv": MODEL_VERSION,
        },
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
