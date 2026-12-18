"""Seed development data: `uv run python -m watify.seed [--tracks N] [--password P] [--force]`.

Writes only rows of the migration-0001 schema, with plain SQL, and is idempotent: every row has
a fixed id (UUIDv5) and is inserted with ON CONFLICT DO NOTHING, so a second run changes nothing.
Seeded accounts have no password and cannot log in, unless `--password` (or SEED_PASSWORD) is
given: then the five named users (`<key>@example.com`) get that password, a verified email and
the current terms, so a developer can sign in as them. Bulk users never get a password.
Every seeded track gets an analysis row of the active analyzer version (ACTIVE_ANALYZER_VERSION)
and a search document, so search and browse find it (#22), and a synthetic clustered embedding
of the same version, so more like this finds it (#24).

Refuses to run against production: ENVIRONMENT=production, or NEON_BRANCH naming the production
branch (`main`, `production`), unless `--force` is given.
"""

import argparse
import asyncio
import os
import random
import sys
import uuid
from datetime import UTC, datetime, timedelta
from typing import Any, Final

from sqlalchemy import Connection, bindparam, create_engine, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID

from watify.accounts.passwords import hash_password, password_problems
from watify.settings import Settings

NAMESPACE = uuid.UUID("5a7e1f00-0000-4000-8000-000000000007")
PRODUCTION_BRANCHES = {"main", "production"}
# The named users' email domain: reserved for examples (RFC 2606), so no real person owns these
# addresses, and unlike `.test` the login's email validator accepts it.
EMAIL_DOMAIN = "example.com"
# The newest published terms version: a copy of watify.accounts.service.CURRENT_TERMS_SQL,
# because importing that module here would load the whole API; a unit test keeps them equal.
CURRENT_TERMS_SQL: Final = (
    "SELECT version FROM terms_versions WHERE published_at <= now() "
    "ORDER BY published_at DESC, version DESC LIMIT 1"
)
# The analyzer version the analysis rows carry, so the active version finds them.
MODEL_VERSION = str(Settings.model_fields["active_analyzer_version"].default)
BULK_USERS = 200
BULK_BATCH = 2_000
# Bulk track n belongs to bulk user ((n - 1) // 20) % BULK_USERS: blocks of 20 tracks (#24).
BULK_TRACKS_PER_BLOCK = 20

# Synthetic embeddings (#24, D-050): Discogs-EffNet's 1280 dimensions, written with the same
# model_version as the analysis rows. The 20 tracks of a block share one cluster and one
# offset (an uploader's "album"); 23 clusters, prime to BULK_USERS, put one uploader's blocks
# in different clusters, so a cluster holds blocks of about 20 different uploaders.
EMBEDDING_DIMENSIONS = 1280
EMBEDDING_CLUSTERS = 23
GROUP_SCALE = 0.5
NOISE_SCALE = 0.5
GENRE_CLUSTERS = {"Electronic": 0, "Hip Hop": 1, "Rock": 2}
# Offset groups of the named uploaders; bulk blocks use 0 and up.
NAMED_UPLOADER_GROUPS = {"uploader1": -1, "uploader2": -2}

# Discogs-style genres and their styles, for bulk tracks (#22 benchmark).
BULK_GENRES = {
    "Electronic": ["Techno", "House", "Trance", "Ambient", "Drum n Bass", "Electro"],
    "Rock": ["Indie Rock", "Punk", "Hard Rock", "Alternative Rock"],
    "Hip Hop": ["Boom Bap", "Trap", "Instrumental"],
    "Jazz": ["Bebop", "Fusion", "Smooth Jazz"],
    "Pop": ["Synth-pop", "Indie Pop", "Europop"],
    "Funk / Soul": ["Disco", "Soul", "Funk"],
    "Classical": ["Baroque", "Modern", "Romantic"],
    "Reggae": ["Dub", "Roots Reggae", "Ska"],
}
# fmt: off
BULK_ADJECTIVES = [
    "Midnight", "Golden", "Electric", "Silent", "Broken", "Velvet", "Neon", "Hollow", "Crimson",
    "Distant", "Burning", "Frozen", "Lazy", "Wild", "Cosmic", "Rusty", "Gentle", "Heavy",
]
BULK_NOUNS = [
    "Dreams", "Highway", "Garden", "Machine", "Ocean", "Shadows", "Signal", "Rain", "Fire",
    "Echoes", "Horizon", "Memory", "Engine", "Silence", "Skyline", "Mirror", "Thunder", "Letter",
]
BULK_TAGS = [
    "chill", "dark", "energetic", "live", "instrumental", "remix", "lofi", "vocal", "acoustic",
    "party", "focus", "night", "summer", "demo", "club", "warm",
]
BULK_FIRST = [
    "Nova", "Echo", "Luna", "Atlas", "Mono", "Delta", "Orion", "Pixel", "Sable", "Tundra",
    "Vesper", "Zephyr", "Cobalt", "Ember", "Willow", "Marlow", "Quartz", "Saffron",
]
BULK_LAST = [
    "Collective", "Project", "Sound", "Quartet", "Club", "Orchestra", "Society", "Duo", "Lab",
    "Tapes", "Union", "Radio",
]
# fmt: on
BULK_KEYS = ["C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"]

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


def seed(
    connection: Connection,
    extra_tracks: int = 0,
    model_version: str = MODEL_VERSION,
    password_hash: str | None = None,
) -> None:
    """Insert the seed rows; `model_version` is the active analyzer version of the database.

    With `password_hash`, the named users can sign in: see `set_logins`.
    """
    now = datetime.now(UTC)
    for key, name, role in USERS:
        connection.execute(
            text(
                "INSERT INTO users (id, email, email_verified_at, display_name, role) "
                "VALUES (:id, :email, :now, :name, :role) ON CONFLICT DO NOTHING"
            ),
            {
                "id": _id("user", key),
                "email": seed_email(key),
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
                "mv": model_version,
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
    seeded = [_id("track", key) for key, *_ in TRACKS]
    embeddings = [
        (_id("track", key), GENRE_CLUSTERS[genre], NAMED_UPLOADER_GROUPS[uploader])
        for key, _, uploader, genre, _ in TRACKS
    ]
    if extra_tracks:
        seeded += _seed_bulk(connection, extra_tracks, now, model_version)
        embeddings += [
            (_id("bulk", str(n)), bulk_block(n) % EMBEDDING_CLUSTERS, bulk_block(n))
            for n in range(1, extra_tracks + 1)
        ]
    seed_embeddings(connection, embeddings, model_version)
    _refresh_search_documents(connection, seeded, model_version)
    if password_hash is not None:
        set_logins(connection, password_hash)


def seed_email(key: str) -> str:
    return f"{key}@{EMAIL_DOMAIN}"


def seed_user_id(key: str) -> uuid.UUID:
    """The fixed id of the named user `key` (one of USERS)."""
    return _id("user", key)


def set_logins(connection: Connection, password_hash: str) -> None:
    """Let the named users sign in: password, verified email, current terms accepted.

    An UPDATE, not part of the INSERT, so a database seeded before (no password, or the old
    `@seed.watify.test` addresses) gets the logins on the next run too.
    """
    for key, _, _ in USERS:
        connection.execute(
            text(
                "UPDATE users SET email = :email, password_hash = :hash, "
                "email_verified_at = coalesce(email_verified_at, now()) WHERE id = :id"
            ),
            {"id": seed_user_id(key), "email": seed_email(key), "hash": password_hash},
        )
        connection.execute(
            # Only the constant CURRENT_TERMS_SQL is interpolated; every value is bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "INSERT INTO terms_acceptances (user_id, terms_version) "
                f"SELECT :id, version FROM ({CURRENT_TERMS_SQL}) AS current "
                "ON CONFLICT DO NOTHING"
            ),
            {"id": seed_user_id(key)},
        )


def bulk_block(n: int) -> int:
    """The block of 20 consecutive bulk tracks that bulk track n (1-based) is in."""
    return (n - 1) // BULK_TRACKS_PER_BLOCK


def bulk_user(n: int) -> int:
    """The bulk user (0 to BULK_USERS - 1) who uploaded bulk track n: one per block."""
    return bulk_block(n) % BULK_USERS


def _uniform(row: str, salt: float) -> str:
    """SQL: a value in [-1, 1) that depends only on (`row`, d, salt), not on query order."""
    x = f"(sin({row} * 12.9898 + d * 78.233 + {salt}) * 43758.5453)"
    return f"(2 * ({x} - floor({x})) - 1)"


def seed_embeddings(
    connection: Connection, tracks: list[tuple[uuid.UUID, int, int]], model_version: str
) -> None:
    """Synthetic 1280-d embeddings for (track id, cluster, group), generated in Postgres.

    embedding = cluster centre + GROUP_SCALE * group offset + NOISE_SCALE * track noise,
    each component uniform in [-1, 1]. Cosine similarity is then about 0.83 within a group
    (a block of one uploader's tracks), 0.67 within a cluster and 0 across clusters, so a
    track's nearest neighbours start with its uploader's and the per-uploader cap matters
    (#24). Centres and
    offsets are a hash of their numbers, so they are the same on every run; rows that exist
    are kept.
    """
    if not tracks:
        return
    connection.execute(text("SELECT setseed(0.24)"))
    for start in range(0, len(tracks), BULK_BATCH):
        batch = tracks[start : start + BULK_BATCH]
        connection.execute(
            # Only constant SQL fragments are interpolated; every value is bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(
                "WITH wanted AS ("
                " SELECT * FROM unnest(CAST(:ids AS uuid[]), CAST(:clusters_of AS int[]),"
                " CAST(:groups_of AS int[])) AS w(track_id, cluster, grp)"
                "), centres AS MATERIALIZED ("
                f" SELECT c, array_agg({_uniform('c', 0.5)} ORDER BY d) AS v"
                " FROM (SELECT DISTINCT cluster AS c FROM wanted) cs,"
                " generate_series(1, :dims) d GROUP BY c"
                "), offsets AS MATERIALIZED ("
                f" SELECT g, array_agg({_uniform('g', 0.25)} * :group_scale ORDER BY d) AS v"
                " FROM (SELECT DISTINCT grp AS g FROM wanted) gs,"
                " generate_series(1, :dims) d GROUP BY g"
                ")"
                " INSERT INTO track_embeddings_discogs_effnet"
                " (track_id, model_version, embedding)"
                " SELECT w.track_id, :mv, CAST(CAST(ARRAY("
                "  SELECT c.v[d] + o.v[d] + (random() * 2 - 1) * :noise_scale"
                "  FROM generate_series(1, :dims) d ORDER BY d"
                " ) AS vector) AS halfvec)"
                " FROM wanted w JOIN centres c ON c.c = w.cluster JOIN offsets o ON o.g = w.grp"
                " ORDER BY w.track_id"
                " ON CONFLICT (track_id, model_version) DO NOTHING"
            ),
            {
                "dims": EMBEDDING_DIMENSIONS,
                "group_scale": GROUP_SCALE,
                "noise_scale": NOISE_SCALE,
                "ids": [track_id for track_id, _, _ in batch],
                "clusters_of": [cluster for _, cluster, _ in batch],
                "groups_of": [group for _, _, group in batch],
                "mv": model_version,
            },
        )


def _bulk_user_name(k: int) -> str:
    return f"{BULK_FIRST[k % len(BULK_FIRST)]} {BULK_LAST[(k // len(BULK_FIRST)) % len(BULK_LAST)]}"


def _seed_bulk(
    connection: Connection, count: int, now: datetime, model_version: str
) -> list[uuid.UUID]:
    """Varied rows for benchmarks and search tests (#22, #24): deterministic ids and content
    per number, so reruns add nothing and a larger run extends a smaller one.

    Each track has its own title, one to three tags, a genre, style, BPM and key in its analysis
    of the active analyzer version, a play count, and one of `BULK_USERS` uploaders whose
    names repeat in word form ("Nova Collective", "Echo Project"). Uploaders come in blocks
    of 20 consecutive tracks (`bulk_user`), so each has tracks near each other in the
    embeddings `seed_embeddings` writes (#24).
    """
    connection.execute(
        text(
            "INSERT INTO users (id, email, email_verified_at, display_name) "
            "VALUES (:id, :email, :now, :name) ON CONFLICT DO NOTHING"
        ),
        [
            {
                "id": _id("user", f"bulk{k}"),
                "email": f"bulk{k}@bulk.watify.test",
                "now": now,
                "name": _bulk_user_name(k),
            }
            for k in range(BULK_USERS)
        ],
    )
    genres = list(BULK_GENRES)
    seeded: list[uuid.UUID] = []
    for first in range(1, count + 1, BULK_BATCH):
        tracks: list[dict[str, Any]] = []
        analyses: list[dict[str, Any]] = []
        stats: list[dict[str, Any]] = []
        for n in range(first, min(first + BULK_BATCH, count + 1)):
            rng = random.Random(f"bulk-{n}")
            genre = rng.choice(genres)
            style = rng.choice(BULK_GENRES[genre])
            track_id = _id("bulk", str(n))
            seeded.append(track_id)
            # Drawn and unused since uploaders come in blocks of 20 (#24): titles, tags and
            # analyses stay what they were for each n.
            rng.randrange(BULK_USERS)
            tracks.append(
                {
                    "id": track_id,
                    "owner": _id("user", f"bulk{bulk_user(n)}"),
                    "title": f"{rng.choice(BULK_ADJECTIVES)} {rng.choice(BULK_NOUNS)} {n}",
                    "tags": rng.sample(BULK_TAGS, rng.randint(1, 3)),
                    "published_at": now - timedelta(minutes=n * 7),
                }
            )
            analyses.append(
                {
                    "id": _id("bulk-analysis", str(n)),
                    "track": track_id,
                    "mv": model_version,
                    "bpm": float(rng.randint(60, 180)),
                    "key": rng.choice(BULK_KEYS),
                    "scale": rng.choice(["major", "minor"]),
                    "genre": genre,
                    "style": style,
                }
            )
            stats.append({"track": track_id, "plays": int(rng.paretovariate(1.2)) - 1})
        connection.execute(
            text(
                "INSERT INTO tracks (id, owner_id, title, tags, status, duration_ms, published_at) "
                "VALUES (:id, :owner, :title, :tags, 'published', 180000, :published_at) "
                "ON CONFLICT DO NOTHING"
            ),
            tracks,
        )
        connection.execute(
            text(
                "INSERT INTO track_analysis (id, track_id, analyzer, model_id, model_version, "
                "bpm, key, scale, top_genre, top_style) "
                "VALUES (:id, :track, 'seed', 'seed', :mv, :bpm, :key, :scale, :genre, :style) "
                "ON CONFLICT DO NOTHING"
            ),
            analyses,
        )
        connection.execute(
            text(
                "INSERT INTO track_stats (track_id, play_count, like_count) "
                "VALUES (:track, :plays, 0) ON CONFLICT DO NOTHING"
            ),
            stats,
        )
    return seeded


def _refresh_search_documents(
    connection: Connection, ids: list[uuid.UUID], model_version: str
) -> None:
    """Fill `tracks.search_document` of the seeded tracks, in batches of SQL function calls."""
    refresh = text("SELECT refresh_search_document(:ids, :mv)").bindparams(
        bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True)))
    )
    for start in range(0, len(ids), BULK_BATCH):
        connection.execute(refresh, {"ids": ids[start : start + BULK_BATCH], "mv": model_version})


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(prog="python -m watify.seed")
    parser.add_argument("--tracks", type=int, default=0, help="also insert N bulk tracks")
    parser.add_argument("--force", action="store_true", help="skip the production check")
    parser.add_argument(
        "--password",
        default=os.environ.get("SEED_PASSWORD") or None,
        help="let the named users sign in with this password (default: SEED_PASSWORD)",
    )
    args = parser.parse_args(argv)
    # Checked before anything else, so a weak password writes nothing. The message names the
    # rules it misses, never the password.
    problems: list[str] = password_problems(args.password) if args.password is not None else []
    if problems:
        parser.error("the seed password needs " + ", ".join(problems))
    settings = Settings()
    check_not_production(settings.environment, os.environ.get("NEON_BRANCH"), args.force)
    password_hash = asyncio.run(hash_password(args.password)) if args.password is not None else None
    engine = create_engine(settings.database_url.get_secret_value())
    with engine.begin() as connection:
        seed(connection, args.tracks, settings.active_analyzer_version, password_hash)
    print("seeded", file=sys.stderr)
    if password_hash is not None:
        print(
            "sign in as " + ", ".join(seed_email(key) for key, _, _ in USERS),
            file=sys.stderr,
        )


if __name__ == "__main__":
    main()
