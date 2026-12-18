import asyncio

from sqlalchemy import create_engine, text

from tests.database import needs_database
from watify.accounts.passwords import hash_password, verify_password
from watify.seed import CURRENT_TERMS_SQL, TRACKS, USERS, seed, seed_email, seed_user_id


@needs_database
def test_seed_creates_the_rows_and_is_idempotent(migrated_database_url: str) -> None:
    engine = create_engine(migrated_database_url)

    def counts() -> list[int]:
        with engine.connect() as connection:
            return [
                connection.execute(
                    text(
                        f"SELECT count(*) FROM {table}"
                        + (" WHERE email = ANY(:emails)" if table == "users" else "")
                    ),
                    {"emails": [seed_email(key) for key, _, _ in USERS]},
                ).scalar_one()
                for table in (
                    "users",
                    "tracks",
                    "track_analysis",
                    "likes",
                    "follows",
                    "playlist_tracks",
                    "listen_events",
                    "track_embeddings_discogs_effnet",
                )
            ]

    with engine.begin() as connection:
        seed(connection, extra_tracks=20)
    first = counts()
    assert first[0] == len(USERS)
    assert first[1] >= len(TRACKS) + 20
    assert first[2] >= len(TRACKS)
    assert first[7] >= len(TRACKS) + 20  # an embedding per seeded track (#24)
    assert all(n > 0 for n in first)
    with engine.begin() as connection:
        seed(connection, extra_tracks=20)
    assert counts() == first
    with engine.connect() as connection:
        bpms = (
            connection.execute(text("SELECT bpm FROM track_analysis ORDER BY bpm")).scalars().all()
        )
    assert {90.0, 120.0, 128.0, 174.0} <= set(bpms)
    engine.dispose()


@needs_database
def test_a_password_lets_the_named_users_sign_in(migrated_database_url: str) -> None:
    engine = create_engine(migrated_database_url)
    # The test database is shared by the session: look only at the seeded users.
    ids = [str(seed_user_id(key)) for key, _, _ in USERS]
    with engine.begin() as connection:
        seed(connection, extra_tracks=1)
        # A database seeded before the logins existed: the old addresses, no password, no
        # terms accepted.
        connection.execute(
            text(
                "UPDATE users SET email = split_part(email, '@', 1) || '@seed.watify.test', "
                "password_hash = NULL WHERE id = ANY(CAST(:ids AS uuid[]))"
            ),
            {"ids": ids},
        )
        connection.execute(
            text("DELETE FROM terms_acceptances WHERE user_id = ANY(CAST(:ids AS uuid[]))"),
            {"ids": ids},
        )

    password_hash = asyncio.run(hash_password("Seed-pass1"))
    with engine.begin() as connection:
        seed(connection, extra_tracks=1, password_hash=password_hash)
    with engine.begin() as connection:
        seed(connection, extra_tracks=1, password_hash=password_hash)  # still idempotent
    with engine.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT u.email, u.password_hash, u.email_verified_at, "
                "(SELECT count(*) FROM terms_acceptances a WHERE a.user_id = u.id) AS accepted, "
                "EXISTS (SELECT 1 FROM terms_acceptances a WHERE a.user_id = u.id "
                f"AND a.terms_version = ({CURRENT_TERMS_SQL})) AS current "
                "FROM users u WHERE u.id = ANY(CAST(:ids AS uuid[]))"
            ),
            {"ids": ids},
        ).all()
        bulk_with_password = connection.execute(
            text(
                "SELECT count(*) FROM users "
                "WHERE email LIKE '%@bulk.watify.test' AND password_hash IS NOT NULL"
            )
        ).scalar_one()
    engine.dispose()
    assert sorted(row.email for row in rows) == sorted(seed_email(key) for key, _, _ in USERS)
    assert bulk_with_password == 0
    for row in rows:
        assert row.email_verified_at is not None
        assert row.current
        assert row.accepted == 1  # a second run adds no acceptance
        valid, _ = asyncio.run(verify_password("Seed-pass1", row.password_hash))
        assert valid


@needs_database
def test_the_seed_without_a_password_leaves_logins_alone(migrated_database_url: str) -> None:
    engine = create_engine(migrated_database_url)
    admin = str(seed_user_id("admin"))
    with engine.begin() as connection:
        seed(connection)
        connection.execute(
            text("UPDATE users SET password_hash = 'kept' WHERE id = :id"), {"id": admin}
        )
    with engine.begin() as connection:
        seed(connection)
    with engine.connect() as connection:
        kept = connection.execute(
            text("SELECT password_hash FROM users WHERE id = :id"), {"id": admin}
        ).scalar_one()
    with engine.begin() as connection:  # leave the shared database as the seed wrote it
        connection.execute(
            text("UPDATE users SET password_hash = NULL WHERE id = :id"), {"id": admin}
        )
    engine.dispose()
    assert kept == "kept"
