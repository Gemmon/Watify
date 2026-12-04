"""Job queue: Procrastinate's schema replaces the own `jobs` table (#5, D-015, D-035).

Revision ID: 0003
Revises: 0002
Create Date: 2026-12-03

Spike 001 § 5 confirmed Procrastinate on PostgreSQL 18, so the queue is Procrastinate's
(`procrastinate_jobs`, `procrastinate_events`, `procrastinate_periodic_defers`,
`procrastinate_workers`, their types, functions and triggers), installed from the copy
of Procrastinate 3.12.0's schema in `migrations/sql/`. Its later releases ship SQL
migration files; a Watify migration runs those when the dependency is upgraded.

Expand/contract: the baseline's `jobs` table is dropped in the same step rather than in
a later release, because nothing has ever read or written it (no release used it), so
no running code depends on it. The downgrade drops everything Procrastinate created and
recreates `jobs` as the baseline had it, empty.
"""

from collections.abc import Sequence
from pathlib import Path

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import JSONB, UUID

revision: str = "0003"
down_revision: str | Sequence[str] | None = "0002"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

PROCRASTINATE_SCHEMA = Path(__file__).resolve().parents[1] / "sql" / "procrastinate-3.12.0.sql"

# Reverse creation order: events and periodic defers reference jobs, jobs reference workers.
PROCRASTINATE_TABLES = (
    "procrastinate_events",
    "procrastinate_periodic_defers",
    "procrastinate_jobs",
    "procrastinate_workers",
)

# Returns a `procrastinate_jobs` row, so it has to go before that table.
ROW_TYPE_FUNCTIONS = ("procrastinate_fetch_job_v2",)

# The trigger functions go after the tables, whose triggers use them.
PROCRASTINATE_FUNCTIONS = (
    "procrastinate_defer_jobs_v2",
    "procrastinate_defer_periodic_job_v3",
    "procrastinate_finish_job_v1",
    "procrastinate_cancel_job_v1",
    "procrastinate_retry_job_v1",
    "procrastinate_retry_job_v2",
    "procrastinate_notify_queue_job_inserted_v1",
    "procrastinate_notify_queue_abort_job_v1",
    "procrastinate_trigger_function_status_events_insert_v1",
    "procrastinate_trigger_function_status_events_update_v1",
    "procrastinate_trigger_function_scheduled_events_v1",
    "procrastinate_trigger_abort_requested_events_procedure_v1",
    "procrastinate_unlink_periodic_defers_v1",
    "procrastinate_register_worker_v1",
    "procrastinate_unregister_worker_v1",
    "procrastinate_update_heartbeat_v1",
    "procrastinate_prune_stalled_workers_v1",
)

PROCRASTINATE_TYPES = (
    "procrastinate_job_to_defer_v2",
    "procrastinate_lock_mode",
    "procrastinate_job_event_type",
    "procrastinate_job_status",
)


def run_script(sql: str) -> None:
    """Run a multi-statement script inside the migration's transaction.

    The script goes to the driver without parameters, so psycopg sends it as one simple
    query (several statements, `%` left alone); offline mode prints it as it is.
    """
    context = op.get_context()
    if context.as_sql:
        context.impl.static_output(sql)
        return
    dbapi_connection = op.get_bind().connection.dbapi_connection
    assert dbapi_connection is not None
    cursor = dbapi_connection.cursor()
    try:
        cursor.execute(sql)
    finally:
        cursor.close()


def upgrade() -> None:
    op.drop_table("jobs")
    run_script(PROCRASTINATE_SCHEMA.read_text(encoding="utf-8"))


def downgrade() -> None:
    op.execute(f"DROP FUNCTION {', '.join(ROW_TYPE_FUNCTIONS)}")
    for table in PROCRASTINATE_TABLES:
        op.execute(f"DROP TABLE {table}")
    op.execute(f"DROP FUNCTION {', '.join(PROCRASTINATE_FUNCTIONS)}")
    op.execute(f"DROP TYPE {', '.join(PROCRASTINATE_TYPES)}")

    # The baseline's own queue table (0001), unused.
    now = sa.text("now()")
    timestamptz = sa.DateTime(timezone=True)
    op.create_table(
        "jobs",
        sa.Column("id", UUID(as_uuid=True), primary_key=True, server_default=sa.text("uuidv7()")),
        sa.Column("kind", sa.Text, nullable=False),
        sa.Column("payload", JSONB, nullable=False, server_default=sa.text("'{}'::jsonb")),
        sa.Column("idempotency_key", sa.Text, nullable=True),
        sa.Column("status", sa.Text, nullable=False, server_default="queued"),
        sa.Column("attempts", sa.Integer, nullable=False, server_default="0"),
        sa.Column("run_after", timestamptz, nullable=False, server_default=now),
        sa.Column("locked_by", sa.Text, nullable=True),
        sa.Column("locked_at", timestamptz, nullable=True),
        sa.Column("last_error", sa.Text, nullable=True),
        sa.Column("created_at", timestamptz, nullable=False, server_default=now),
        sa.Column("updated_at", timestamptz, nullable=False, server_default=now),
        sa.UniqueConstraint("kind", "idempotency_key"),
        sa.CheckConstraint("status IN ('queued', 'running', 'done', 'failed')", name="status"),
        sa.CheckConstraint("attempts >= 0", name="attempts"),
    )
    op.create_index(
        "jobs_run_after_idx", "jobs", ["run_after"], postgresql_where=sa.text("status = 'queued'")
    )
    op.create_index(
        "jobs_locked_at_idx",
        "jobs",
        ["locked_at"],
        postgresql_where=sa.text("status = 'running'"),
    )
