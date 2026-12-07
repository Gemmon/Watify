"""Accent-insensitive trigram indexes for typo-tolerant search (#22, D-049).

Revision ID: 0006
Revises: 0005
Create Date: 2026-12-04

Expand only: two indexes. The search query compares `immutable_unaccent(title)` and
`immutable_unaccent(display_name)` with the unaccented query, so "bjork" finds "Björk" and
the typo match uses the same normalisation as the tsvector. The plain trigram indexes from
0001 stay: other readers may still use them, and dropping them is a later contract step.
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0006"
down_revision: str | Sequence[str] | None = "0005"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute(
        "CREATE INDEX tracks_title_unaccent_trgm_idx "
        "ON tracks USING gin (public.immutable_unaccent(title) gin_trgm_ops)"
    )
    op.execute(
        "CREATE INDEX users_display_name_unaccent_trgm_idx "
        "ON users USING gin (public.immutable_unaccent(display_name) gin_trgm_ops)"
    )


def downgrade() -> None:
    op.execute("DROP INDEX users_display_name_unaccent_trgm_idx")
    op.execute("DROP INDEX tracks_title_unaccent_trgm_idx")
