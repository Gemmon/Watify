"""What the server needs to finish an upload by itself (U5, D-074).

Revision ID: 0011
Revises: 0010
Create Date: 2026-12-16

Expand only. `upload_expires_at` is when the upload links of a draft stop working (it was
`created_at` plus a setting); `cover_expected` says that a cover upload link was handed out.
Both have server defaults, so the previous release keeps inserting tracks without them.
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0011"
down_revision: str | Sequence[str] | None = "0010"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute(
        "ALTER TABLE tracks "
        "ADD COLUMN upload_expires_at timestamptz NOT NULL "
        "DEFAULT (now() + interval '15 minutes'), "
        "ADD COLUMN cover_expected boolean NOT NULL DEFAULT false"
    )
    # Only a draft's link matters; the default gave existing rows the migration's time.
    op.execute(
        "UPDATE tracks SET upload_expires_at = created_at + interval '15 minutes' "
        "WHERE status = 'draft'"
    )


def downgrade() -> None:
    op.execute("ALTER TABLE tracks DROP COLUMN cover_expected, DROP COLUMN upload_expires_at")
