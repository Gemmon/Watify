"""Soft delete for comments (#21, D-054).

Revision ID: 0008
Revises: 0007
Create Date: 2026-12-05

Expand only: two nullable columns. A comment its author or the track's owner deletes keeps
its row, with `deleted_at` and `deleted_by` set, so reports on it keep their evidence.
`removed_at` stays the moderators' column.
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0008"
down_revision: str | Sequence[str] | None = "0007"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute("ALTER TABLE comments ADD COLUMN deleted_at timestamptz")
    op.execute(
        "ALTER TABLE comments ADD COLUMN deleted_by uuid REFERENCES users (id) ON DELETE SET NULL"
    )


def downgrade() -> None:
    op.execute("ALTER TABLE comments DROP COLUMN deleted_by")
    op.execute("ALTER TABLE comments DROP COLUMN deleted_at")
