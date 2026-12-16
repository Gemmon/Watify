"""Uploads whose details are still being typed, and discarded drafts (U6, D-075).

Revision ID: 0012
Revises: 0011
Create Date: 2026-12-16

Expand only. `tracks.details_pending` has a server default, so the previous release keeps
inserting tracks without it. `discarded_uploads` remembers a deleted draft for a day: for the
daily quota, and to delete what a PUT still running at that moment stores afterwards.
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0012"
down_revision: str | Sequence[str] | None = "0011"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute("ALTER TABLE tracks ADD COLUMN details_pending boolean NOT NULL DEFAULT false")
    op.execute(
        "CREATE TABLE discarded_uploads ("
        "track_id uuid PRIMARY KEY, "
        "owner_id uuid REFERENCES users (id) ON DELETE SET NULL, "
        "created_at timestamptz NOT NULL, "
        "delete_after timestamptz NOT NULL)"
    )
    op.execute("CREATE INDEX discarded_uploads_owner_id_idx ON discarded_uploads (owner_id)")


def downgrade() -> None:
    op.execute("DROP TABLE discarded_uploads")
    op.execute("ALTER TABLE tracks DROP COLUMN details_pending")
