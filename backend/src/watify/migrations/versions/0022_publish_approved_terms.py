"""Publish the owner-approved legal texts as a terms version (#28, D-038).

Revision ID: 0022
Revises: 0021
Create Date: 2026-12-19

Data only, no schema change: one `terms_versions` row for the texts shipped in
`watify/legal/texts/2026-12-19/`, newer than the draft 0004 published. Everyone who
accepted the draft has to accept this version before posting again (D-029). The draft's
text folder stays, so the API still serves it after a downgrade of this migration. When
both rows get the same `published_at` (one transaction on a fresh database), the newer
version still wins: `current_terms` breaks ties by `version DESC`, and `2026-12-19` sorts
after `2026-12-04-draft`.
The downgrade removes the row and the acceptances of it.
"""

from collections.abc import Sequence

from alembic import op

revision: str = "0022"
down_revision: str | Sequence[str] | None = "0021"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

VERSION = "2026-12-19"


def upgrade() -> None:
    op.execute(f"INSERT INTO terms_versions (version) VALUES ('{VERSION}') ON CONFLICT DO NOTHING")


def downgrade() -> None:
    op.execute(f"DELETE FROM terms_acceptances WHERE terms_version = '{VERSION}'")
    op.execute(f"DELETE FROM terms_versions WHERE version = '{VERSION}'")
