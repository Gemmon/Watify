"""Publish the drafted legal texts as a terms version (#27, D-038).

Revision ID: 0004
Revises: 0003
Create Date: 2026-12-04

Data only, no schema change: one `terms_versions` row for the texts shipped in
`watify/legal/texts/2026-12-04-draft/`, newer than the placeholder 0002 seeded. Everyone
who accepted the placeholder has to accept this version before posting again (D-029).
The downgrade removes the row and the acceptances of it.
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0004"
down_revision: str | Sequence[str] | None = "0003"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

VERSION = "2026-12-04-draft"


def upgrade() -> None:
    op.execute(f"INSERT INTO terms_versions (version) VALUES ('{VERSION}') ON CONFLICT DO NOTHING")


def downgrade() -> None:
    op.execute(f"DELETE FROM terms_acceptances WHERE terms_version = '{VERSION}'")
    op.execute(f"DELETE FROM terms_versions WHERE version = '{VERSION}'")
