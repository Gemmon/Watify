"""Store the optional account language (#117, D-086).

Revision ID: 0017
Revises: 0016
Create Date: 2026-12-17
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0017"
down_revision: str | Sequence[str] | None = "0016"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("users", sa.Column("locale", sa.Text(), nullable=True))
    op.create_check_constraint(
        op.f("users_locale_check"), "users", "locale IN ('en', 'pl', 'fr', 'de', 'es')"
    )


def downgrade() -> None:
    op.drop_constraint(op.f("users_locale_check"), "users", type_="check")
    op.drop_column("users", "locale")
