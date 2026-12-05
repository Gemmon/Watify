"""Analysis as its own job after the track is ready (#86, D-051).

Revision ID: 0007
Revises: 0006
Create Date: 2026-12-05

Expand only: one nullable column and one new table, which the previous release ignores.

- `track_files.loudness_lufs`: the original's integrated loudness from the transcoder's
  loudnorm pass 1, stored when the track becomes ready, so the analysis job, which runs
  later, records the whole original's loudness without measuring it again (D-045).
- `track_analysis_failures`: one row per track and analyzer version whose analysis job ran
  out of retries; the track API answers `analysis_status = failed` from it, and a later
  successful run deletes it.
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import UUID

revision: str = "0007"
down_revision: str | Sequence[str] | None = "0006"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("track_files", sa.Column("loudness_lufs", sa.REAL, nullable=True))
    op.create_table(
        "track_analysis_failures",
        sa.Column(
            "track_id",
            UUID(as_uuid=True),
            sa.ForeignKey("tracks.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("model_version", sa.Text, nullable=False),
        sa.Column("attempts", sa.Integer, nullable=False),
        sa.Column("error", sa.Text, nullable=True),
        sa.Column(
            "failed_at", sa.TIMESTAMP(timezone=True), nullable=False, server_default=sa.func.now()
        ),
        sa.PrimaryKeyConstraint("track_id", "model_version"),
        sa.CheckConstraint("attempts > 0", name="track_analysis_failures_attempts_check"),
    )


def downgrade() -> None:
    op.drop_table("track_analysis_failures")
    op.drop_column("track_files", "loudness_lufs")
