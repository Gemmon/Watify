"""One embedding row per track and analyzer version (#13, D-059).

Revision ID: 0009
Revises: 0008
Create Date: 2026-12-07

The baseline keyed `track_embeddings_discogs_effnet` by `track_id` alone, so a backfill of a
new analyzer version would have overwritten the active version's vector. The primary key
becomes (`track_id`, `model_version`): v1 and v2 rows coexist, and every reader already
filters on `model_version`. The HNSW index and the `track_id` foreign key stay.

Release overlap: the previous release upserts with `ON CONFLICT (track_id)`, which needs a
unique index on `track_id` alone. Keeping one would forbid coexistence, so for the minutes
between this migration and the new code the old upsert fails and its job is retried by the
queue (`tracks.analyze_track` retries, then `tracks.requeue_unanalysed`); nothing is lost
and no read changes. Deploys on this project run migrations first, then replace the API and
the worker together (D-031).
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0009"
down_revision: str | Sequence[str] | None = "0008"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

TABLE = "track_embeddings_discogs_effnet"


def upgrade() -> None:
    op.execute(f"ALTER TABLE {TABLE} DROP CONSTRAINT {TABLE}_pkey")
    op.execute(
        f"ALTER TABLE {TABLE} ADD CONSTRAINT {TABLE}_pkey PRIMARY KEY (track_id, model_version)"
    )


def downgrade() -> None:
    # Keeps the newest row per track, so the old key can be restored.
    op.execute(
        f"DELETE FROM {TABLE} a USING {TABLE} b WHERE a.track_id = b.track_id "
        "AND (a.created_at, a.model_version) < (b.created_at, b.model_version)"
    )
    op.execute(f"ALTER TABLE {TABLE} DROP CONSTRAINT {TABLE}_pkey")
    op.execute(f"ALTER TABLE {TABLE} ADD CONSTRAINT {TABLE}_pkey PRIMARY KEY (track_id)")
