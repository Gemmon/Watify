"""Record the target bitrate of new streams (#120).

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
    op.add_column("track_files", sa.Column("bit_rate", sa.Integer, nullable=True))


def downgrade() -> None:
    op.drop_column("track_files", "bit_rate")
