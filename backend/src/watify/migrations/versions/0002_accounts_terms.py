"""Accounts and terms: terms_versions and the foreign key from terms_acceptances (#14).

Revision ID: 0002
Revises: 0001
Create Date: 2026-12-03

Expand only: a new table seeded with a placeholder version, and a foreign key on
`terms_acceptances.terms_version`, which no release has written yet. #27 publishes the
drafted texts as a newer version.
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0002"
down_revision: str | Sequence[str] | None = "0001"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

PLACEHOLDER_VERSION = "2026-12-03-placeholder"


def upgrade() -> None:
    op.create_table(
        "terms_versions",
        sa.Column("version", sa.Text, primary_key=True),
        sa.Column(
            "published_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
    )
    op.create_index("terms_versions_published_at_idx", "terms_versions", ["published_at"])
    op.execute(f"INSERT INTO terms_versions (version) VALUES ('{PLACEHOLDER_VERSION}')")
    op.create_foreign_key(
        "terms_acceptances_terms_version_fkey",
        "terms_acceptances",
        "terms_versions",
        ["terms_version"],
        ["version"],
        ondelete="RESTRICT",
    )
    op.create_index("terms_acceptances_terms_version_idx", "terms_acceptances", ["terms_version"])


def downgrade() -> None:
    op.drop_index("terms_acceptances_terms_version_idx", table_name="terms_acceptances")
    op.drop_constraint(
        "terms_acceptances_terms_version_fkey", "terms_acceptances", type_="foreignkey"
    )
    op.drop_index("terms_versions_published_at_idx", table_name="terms_versions")
    op.drop_table("terms_versions")
