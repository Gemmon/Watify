"""Playlists anyone with the link may open (#115, D-087).

Expand only: the check constraint admits `unlisted` next to `public` and `private`.

Revision ID: 0018
Revises: 0017
Create Date: 2026-12-17
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0018"
down_revision: str | Sequence[str] | None = "0017"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.drop_constraint(op.f("playlists_visibility_check"), "playlists", type_="check")
    op.create_check_constraint(
        op.f("playlists_visibility_check"),
        "playlists",
        "visibility IN ('public', 'unlisted', 'private')",
    )


def downgrade() -> None:
    op.execute("UPDATE playlists SET visibility = 'private' WHERE visibility = 'unlisted'")
    op.drop_constraint(op.f("playlists_visibility_check"), "playlists", type_="check")
    op.create_check_constraint(
        op.f("playlists_visibility_check"), "playlists", "visibility IN ('public', 'private')"
    )
