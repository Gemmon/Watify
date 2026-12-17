"""Index a user's uploads in newest-first order (#108).

Revision ID: 0014
Revises: 0013
Create Date: 2026-12-16
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0014"
down_revision: str | Sequence[str] | None = "0013"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_index("tracks_owner_created_id_idx", "tracks", ["owner_id", "created_at", "id"])


def downgrade() -> None:
    op.drop_index("tracks_owner_created_id_idx", table_name="tracks")
