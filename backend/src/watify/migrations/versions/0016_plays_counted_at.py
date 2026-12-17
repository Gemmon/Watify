"""Record when track plays were last recounted (#121).

Revision ID: 0016
Revises: 0015
Create Date: 2026-12-16
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0016"
down_revision: str | Sequence[str] | None = "0015"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("track_stats", sa.Column("plays_counted_at", sa.DateTime(timezone=True)))


def downgrade() -> None:
    op.drop_column("track_stats", "plays_counted_at")
