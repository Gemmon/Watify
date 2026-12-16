"""Uploads sent in parts (U8, D-076).

Revision ID: 0013
Revises: 0012
Create Date: 2026-12-16

Expand only: a new table, which the previous release does not know and does not need. A row
exists only while a draft is sent in parts; a draft sent with one PUT has none.
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0013"
down_revision: str | Sequence[str] | None = "0012"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute(
        "CREATE TABLE multipart_uploads ("
        "track_id uuid PRIMARY KEY REFERENCES tracks (id) ON DELETE CASCADE, "
        "size_bytes bigint NOT NULL CHECK (size_bytes > 0), "
        "part_size integer NOT NULL CHECK (part_size > 0), "
        "content_type text NOT NULL, "
        "upload_id text, "
        "completed_at timestamptz)"
    )


def downgrade() -> None:
    op.execute("DROP TABLE multipart_uploads")
