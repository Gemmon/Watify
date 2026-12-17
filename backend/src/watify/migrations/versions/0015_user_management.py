"""Add suspension, report outcome and user-management indexes (#116).

Revision ID: 0015
Revises: 0014
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0015"
down_revision: str | Sequence[str] | None = "0014"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

_ACTIONS = "'remove', 'restore', 'clear_profile', 'warn', 'ban', 'uphold_copyright_strike'"


def upgrade() -> None:
    op.add_column("users", sa.Column("banned_until", sa.DateTime(timezone=True)))
    op.add_column("moderation_actions", sa.Column("reason_for_user", sa.String(500)))
    op.add_column("reports", sa.Column("outcome", sa.Text()))
    op.drop_constraint(op.f("moderation_actions_action_check"), "moderation_actions", type_="check")
    op.create_check_constraint(
        op.f("moderation_actions_action_check"),
        "moderation_actions",
        f"action IN ({_ACTIONS}, 'suspend')",
    )
    op.create_index("users_created_id_idx", "users", ["created_at", "id"])
    op.create_index("users_status_created_id_idx", "users", ["status", "created_at", "id"])
    op.create_index("users_role_created_id_idx", "users", ["role", "created_at", "id"])
    op.create_index(
        "users_suspension_due_idx",
        "users",
        ["banned_until"],
        postgresql_where=sa.text("status = 'banned' AND banned_until IS NOT NULL"),
    )
    op.create_index(
        "reports_reporter_created_id_idx", "reports", ["reporter_id", "created_at", "id"]
    )


def downgrade() -> None:
    op.execute("UPDATE moderation_actions SET action = 'ban' WHERE action = 'suspend'")
    op.drop_constraint(op.f("moderation_actions_action_check"), "moderation_actions", type_="check")
    op.create_check_constraint(
        op.f("moderation_actions_action_check"), "moderation_actions", f"action IN ({_ACTIONS})"
    )
    op.drop_index("reports_reporter_created_id_idx", table_name="reports")
    op.drop_index("users_suspension_due_idx", table_name="users")
    op.drop_index("users_role_created_id_idx", table_name="users")
    op.drop_index("users_status_created_id_idx", table_name="users")
    op.drop_index("users_created_id_idx", table_name="users")
    op.drop_column("reports", "outcome")
    op.drop_column("moderation_actions", "reason_for_user")
    op.drop_column("users", "banned_until")
