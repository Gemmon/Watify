"""Add `listen_events.reason`, how a play ended (#18, D-042).

Revision ID: 0005
Revises: 0004
Create Date: 2026-12-04

Expand only: a nullable column with a check, so the previous release (which never wrote
it) keeps working. `end` events carry `complete`, `skip`, `stop` or `close`.
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0005"
down_revision: str | Sequence[str] | None = "0004"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("listen_events", sa.Column("reason", sa.Text, nullable=True))
    op.execute(
        "ALTER TABLE listen_events ADD CONSTRAINT listen_events_reason_check "
        "CHECK (reason IN ('complete', 'skip', 'stop', 'close'))"
    )


def downgrade() -> None:
    op.execute("ALTER TABLE listen_events DROP CONSTRAINT listen_events_reason_check")
    op.drop_column("listen_events", "reason")
