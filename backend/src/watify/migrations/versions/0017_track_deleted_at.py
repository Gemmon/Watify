"""Owners delete tracks and change covers after upload (#122).

A track its owner deletes is erased at once unless a report on it is open; then it is
`removed` with `deleted_at` set, kept for moderators (D-029) and purged by
`tracks.purge_deleted` once its reports are closed or 90 days have passed.
`cover_pending_since` is set while the worker resizes a new cover (`tracks.process_cover`).

Revision ID: 0017
Revises: 0016
Create Date: 2026-12-17
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0017"
down_revision: str | Sequence[str] | None = "0016"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("tracks", sa.Column("deleted_at", sa.DateTime(timezone=True)))
    op.add_column("tracks", sa.Column("cover_pending_since", sa.DateTime(timezone=True)))
    op.create_index(
        "tracks_deleted_at_idx",
        "tracks",
        ["deleted_at"],
        postgresql_where=sa.text("deleted_at IS NOT NULL"),
    )


def downgrade() -> None:
    op.drop_index("tracks_deleted_at_idx", table_name="tracks")
    op.drop_column("tracks", "cover_pending_since")
    op.drop_column("tracks", "deleted_at")
