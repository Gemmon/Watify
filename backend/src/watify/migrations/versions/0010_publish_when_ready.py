"""Add `tracks.publish_when_ready`, publish without a further request (U4, D-082).

Revision ID: 0010
Revises: 0009
Create Date: 2026-12-16

Expand only: a boolean that is false by default on the server, so existing tracks and the
rows the previous release inserts keep waiting for their owner to publish.
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0010"
down_revision: str | Sequence[str] | None = "0009"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "tracks",
        sa.Column("publish_when_ready", sa.Boolean, nullable=False, server_default=sa.false()),
    )


def downgrade() -> None:
    op.drop_column("tracks", "publish_when_ready")
