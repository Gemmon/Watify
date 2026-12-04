from sqlalchemy import create_engine, text

from tests.database import needs_database
from watify.seed import TRACKS, USERS, seed


@needs_database
def test_seed_creates_the_rows_and_is_idempotent(migrated_database_url: str) -> None:
    engine = create_engine(migrated_database_url)

    def counts() -> list[int]:
        with engine.connect() as connection:
            return [
                connection.execute(
                    text(
                        f"SELECT count(*) FROM {table}"
                        + (" WHERE email LIKE '%@seed.watify.test'" if table == "users" else "")
                    )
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
    # The named users and one bulk uploader (20 bulk tracks each).
    assert first[0] == len(USERS) + 1
    assert first[7] >= len(TRACKS) + 20
    assert first[1] >= len(TRACKS) + 20
    assert first[2] >= len(TRACKS)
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
