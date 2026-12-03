"""Baseline: schema v1 (plan.md § 3).

Revision ID: 0001
Revises:
Create Date: 2026-12-03

Extensions, the v1 tables, the search functions and their indexes. Every table, column
and index here is listed in docs/architecture/data-model.md, and a test compares the two.
Needs PostgreSQL 18 (`uuidv7()`) with pgvector (D-014).
"""

from collections.abc import Sequence
from typing import Any

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import ARRAY, BYTEA, CITEXT, JSONB, TSVECTOR, UUID

revision: str = "0001"
down_revision: str | Sequence[str] | None = None
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

# Discogs-EffNet (discogs-effnet-bs64) embeddings have 1280 dimensions (D-005, D-014).
EMBEDDING_DIMENSIONS = 1280

EXTENSIONS = ("vector", "pg_trgm", "unaccent", "citext")

TIMESTAMPTZ = sa.DateTime(timezone=True)
NOW = sa.text("now()")

# Report and moderation targets: a user target is the user's profile (D-029).
TARGET_TYPES = ("track", "comment", "user", "playlist")


def uuid_pk() -> sa.Column[Any]:
    return sa.Column("id", UUID(as_uuid=True), primary_key=True, server_default=sa.text("uuidv7()"))


def bigint_pk() -> sa.Column[Any]:
    return sa.Column("id", sa.BigInteger, sa.Identity(always=True), primary_key=True)


def timestamp(name: str, *, nullable: bool = False, default: bool = True) -> sa.Column[Any]:
    return sa.Column(name, TIMESTAMPTZ, nullable=nullable, server_default=NOW if default else None)


def ref(
    name: str, target: str, *, ondelete: str, nullable: bool = False, primary_key: bool = False
) -> sa.Column[Any]:
    """A uuid column referencing `target` with an explicit ON DELETE (#16)."""
    return sa.Column(
        name,
        UUID(as_uuid=True),
        sa.ForeignKey(target, ondelete=ondelete),
        nullable=nullable,
        primary_key=primary_key,
    )


def one_of(column: str, values: Sequence[str], name: str | None = None) -> sa.CheckConstraint:
    """Status-like columns are text with a check constraint (D-032): easy to expand."""
    allowed = ", ".join(f"'{value}'" for value in values)
    return sa.CheckConstraint(f"{column} IN ({allowed})", name=name or column)


def gin_trgm(index: str, table: str, column: str) -> None:
    op.execute(f"CREATE INDEX {index} ON {table} USING gin ({column} gin_trgm_ops)")


def upgrade() -> None:
    for extension in EXTENSIONS:
        op.execute(f"CREATE EXTENSION IF NOT EXISTS {extension} WITH SCHEMA public")

    # unaccent() is only STABLE (its dictionary can change); the two-argument form with
    # a fixed dictionary is safe to declare IMMUTABLE, which tsvector expressions need.
    op.execute(
        """
        CREATE FUNCTION public.immutable_unaccent(text) RETURNS text
        LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT
        AS $$ SELECT public.unaccent('public.unaccent'::regdictionary, $1) $$
        """
    )

    create_accounts()
    create_tracks()
    create_analysis()
    create_social()
    create_behaviour()
    create_moderation()
    create_queue()

    # D-020: one function the write paths call (track edits, analysis, overrides), and
    # the reindex task (watify.search_index) after display-name changes and analyzer
    # switches. Effective genre and style = the uploader's override, else the newest
    # analysis row of the active model version (plan.md § 8).
    op.execute(
        """
        CREATE FUNCTION public.refresh_search_document(
            track_ids uuid[], active_model_version text
        ) RETURNS integer
        LANGUAGE plpgsql
        AS $$
        DECLARE
            updated integer;
        BEGIN
            UPDATE public.tracks AS t
            SET search_document = d.document
            FROM (
                SELECT
                    tr.id,
                    setweight(to_tsvector('simple',
                        public.immutable_unaccent(tr.title)), 'A')
                    || setweight(to_tsvector('simple',
                        public.immutable_unaccent(u.display_name)), 'B')
                    || setweight(to_tsvector('simple',
                        public.immutable_unaccent(array_to_string(tr.tags, ' '))), 'C')
                    || setweight(to_tsvector('simple',
                        public.immutable_unaccent(concat_ws(' ',
                            coalesce(o.genre, a.top_genre),
                            coalesce(o.style, a.top_style)))), 'C')
                    AS document
                FROM public.tracks AS tr
                JOIN public.users AS u ON u.id = tr.owner_id
                LEFT JOIN public.track_overrides AS o ON o.track_id = tr.id
                LEFT JOIN LATERAL (
                    SELECT ta.top_genre, ta.top_style
                    FROM public.track_analysis AS ta
                    WHERE ta.track_id = tr.id AND ta.model_version = active_model_version
                    ORDER BY ta.created_at DESC
                    LIMIT 1
                ) AS a ON true
                WHERE tr.id = ANY (track_ids)
            ) AS d
            WHERE t.id = d.id;
            GET DIAGNOSTICS updated = ROW_COUNT;
            RETURN updated;
        END
        $$
        """
    )


def create_accounts() -> None:
    op.create_table(
        "users",
        uuid_pk(),
        sa.Column("email", CITEXT, nullable=False),
        timestamp("email_verified_at", nullable=True, default=False),
        sa.Column("password_hash", sa.Text, nullable=True),
        sa.Column("display_name", sa.Text, nullable=False),
        sa.Column("bio", sa.Text, nullable=True),
        sa.Column("avatar_key", sa.Text, nullable=True),
        sa.Column("role", sa.Text, nullable=False, server_default="user"),
        sa.Column("status", sa.Text, nullable=False, server_default="active"),
        sa.Column("upload_banned", sa.Boolean, nullable=False, server_default=sa.false()),
        timestamp("profile_cleared_at", nullable=True, default=False),
        timestamp("created_at"),
        timestamp("updated_at"),
        sa.UniqueConstraint("email"),
        one_of("role", ("user", "admin")),
        one_of("status", ("active", "banned", "deleted")),
    )
    gin_trgm("users_display_name_trgm_idx", "users", "display_name")

    op.create_table(
        "auth_identities",
        uuid_pk(),
        ref("user_id", "users.id", ondelete="CASCADE"),
        sa.Column("provider", sa.Text, nullable=False),
        sa.Column("subject", sa.Text, nullable=False),
        timestamp("created_at"),
        sa.UniqueConstraint("provider", "subject"),
        one_of("provider", ("google",)),
    )
    op.create_index("auth_identities_user_id_idx", "auth_identities", ["user_id"])

    op.create_table(
        "refresh_tokens",
        uuid_pk(),
        ref("user_id", "users.id", ondelete="CASCADE"),
        sa.Column("token_hash", BYTEA, nullable=False),
        sa.Column("family_id", UUID(as_uuid=True), nullable=False),
        timestamp("expires_at", default=False),
        timestamp("used_at", nullable=True, default=False),
        timestamp("revoked_at", nullable=True, default=False),
        timestamp("created_at"),
        sa.UniqueConstraint("token_hash"),
    )
    op.create_index("refresh_tokens_family_id_idx", "refresh_tokens", ["family_id"])
    op.create_index("refresh_tokens_user_id_idx", "refresh_tokens", ["user_id"])

    op.create_table(
        "email_tokens",
        uuid_pk(),
        ref("user_id", "users.id", ondelete="CASCADE"),
        sa.Column("purpose", sa.Text, nullable=False),
        sa.Column("token_hash", BYTEA, nullable=False),
        sa.Column("new_email", CITEXT, nullable=True),
        timestamp("expires_at", default=False),
        timestamp("used_at", nullable=True, default=False),
        timestamp("created_at"),
        sa.UniqueConstraint("token_hash"),
        one_of("purpose", ("verify", "reset", "email_change")),
        sa.CheckConstraint(
            "(purpose = 'email_change') = (new_email IS NOT NULL)", name="new_email"
        ),
    )
    op.create_index("email_tokens_user_id_idx", "email_tokens", ["user_id"])

    op.create_table(
        "terms_acceptances",
        ref("user_id", "users.id", ondelete="CASCADE", primary_key=True),
        sa.Column("terms_version", sa.Text, primary_key=True),
        timestamp("accepted_at"),
    )


def create_tracks() -> None:
    op.create_table(
        "tracks",
        uuid_pk(),
        ref("owner_id", "users.id", ondelete="CASCADE"),
        sa.Column("title", sa.Text, nullable=False),
        sa.Column("description", sa.Text, nullable=True),
        sa.Column("tags", ARRAY(sa.Text), nullable=False, server_default="{}"),
        sa.Column("status", sa.Text, nullable=False, server_default="draft"),
        sa.Column("status_reason", sa.Text, nullable=True),
        sa.Column("visibility", sa.Text, nullable=False, server_default="public"),
        sa.Column("duration_ms", sa.Integer, nullable=True),
        timestamp("published_at", nullable=True, default=False),
        ref("matched_track_id", "tracks.id", ondelete="SET NULL", nullable=True),
        sa.Column(
            "search_document", TSVECTOR, nullable=False, server_default=sa.text("''::tsvector")
        ),
        timestamp("created_at"),
        timestamp("updated_at"),
        one_of(
            "status",
            (
                "draft",
                "uploaded",
                "processing",
                "ready",
                "published",
                "rejected",
                "failed",
                "held_for_review",
                "removed",
            ),
        ),
        one_of("visibility", ("public", "private")),
        sa.CheckConstraint("duration_ms >= 0", name="duration_ms"),
    )
    op.create_index("tracks_owner_id_idx", "tracks", ["owner_id"])
    op.create_index("tracks_matched_track_id_idx", "tracks", ["matched_track_id"])
    op.execute(
        "CREATE INDEX tracks_status_published_at_id_idx "
        "ON tracks (status, published_at DESC, id DESC)"
    )
    op.execute("CREATE INDEX tracks_search_document_idx ON tracks USING gin (search_document)")
    gin_trgm("tracks_title_trgm_idx", "tracks", "title")

    op.create_table(
        "track_files",
        uuid_pk(),
        ref("track_id", "tracks.id", ondelete="CASCADE"),
        sa.Column("kind", sa.Text, nullable=False),
        sa.Column("variant", sa.Text, nullable=True),
        sa.Column("storage_key", sa.Text, nullable=True),
        sa.Column("size_bytes", sa.BigInteger, nullable=True),
        sa.Column("sha256", sa.Text, nullable=True),
        sa.Column("fingerprint", ARRAY(sa.Integer), nullable=True),
        timestamp("object_deleted_at", nullable=True, default=False),
        timestamp("delete_after", nullable=True, default=False),
        timestamp("created_at"),
        sa.UniqueConstraint("storage_key"),
        sa.UniqueConstraint(
            "track_id",
            "kind",
            "variant",
            name="track_files_track_id_kind_variant_key",
            postgresql_nulls_not_distinct=True,
        ),
        one_of("kind", ("original", "stream", "cover", "peaks")),
        sa.CheckConstraint("size_bytes >= 0", name="size_bytes"),
        sa.CheckConstraint("sha256 ~ '^[0-9a-f]{64}$'", name="sha256"),
        sa.CheckConstraint("fingerprint IS NULL OR kind = 'original'", name="fingerprint"),
    )
    op.create_index(
        "track_files_sha256_idx",
        "track_files",
        ["sha256"],
        postgresql_where=sa.text("kind = 'original'"),
    )


def create_analysis() -> None:
    op.create_table(
        "track_analysis",
        uuid_pk(),
        ref("track_id", "tracks.id", ondelete="CASCADE"),
        sa.Column("analyzer", sa.Text, nullable=False),
        sa.Column("model_id", sa.Text, nullable=False),
        sa.Column("model_version", sa.Text, nullable=False),
        sa.Column("bpm", sa.REAL, nullable=True),
        sa.Column("bpm_confidence", sa.REAL, nullable=True),
        sa.Column("octave_flag", sa.Boolean, nullable=False, server_default=sa.false()),
        sa.Column("key", sa.Text, nullable=True),
        sa.Column("scale", sa.Text, nullable=True),
        sa.Column("loudness_lufs", sa.REAL, nullable=True),
        sa.Column("genres", JSONB, nullable=False, server_default=sa.text("'[]'::jsonb")),
        sa.Column("top_genre", sa.Text, nullable=True),
        sa.Column("top_style", sa.Text, nullable=True),
        sa.Column("acoustid_match", JSONB, nullable=True),
        sa.Column("analysis_ms", sa.Integer, nullable=True),
        timestamp("created_at"),
        sa.UniqueConstraint("track_id", "analyzer", "model_version"),
        one_of("scale", ("major", "minor")),
        sa.CheckConstraint("bpm > 0", name="bpm"),
    )
    op.create_index(
        "track_analysis_model_version_top_genre_idx",
        "track_analysis",
        ["model_version", "top_genre"],
    )
    op.create_index(
        "track_analysis_model_version_bpm_idx", "track_analysis", ["model_version", "bpm"]
    )

    # One table per embedding model (D-014): a new model or dimension gets a new table
    # and its own HNSW index, filled beside this one by the backfill (#13).
    op.execute(
        f"""
        CREATE TABLE track_embeddings_discogs_effnet (
            track_id uuid PRIMARY KEY REFERENCES tracks (id) ON DELETE CASCADE,
            model_version text NOT NULL,
            embedding halfvec({EMBEDDING_DIMENSIONS}) NOT NULL,
            created_at timestamptz NOT NULL DEFAULT now()
        )
        """
    )
    op.execute(
        "CREATE INDEX track_embeddings_discogs_effnet_embedding_idx "
        "ON track_embeddings_discogs_effnet USING hnsw (embedding halfvec_cosine_ops)"
    )

    op.create_table(
        "track_overrides",
        ref("track_id", "tracks.id", ondelete="CASCADE", primary_key=True),
        sa.Column("genre", sa.Text, nullable=True),
        sa.Column("style", sa.Text, nullable=True),
        sa.Column("bpm", sa.REAL, nullable=True),
        timestamp("created_at"),
        timestamp("updated_at"),
        sa.CheckConstraint("bpm > 0", name="bpm"),
    )


def create_social() -> None:
    op.create_table(
        "likes",
        ref("user_id", "users.id", ondelete="CASCADE", primary_key=True),
        ref("track_id", "tracks.id", ondelete="CASCADE", primary_key=True),
        timestamp("created_at"),
    )
    op.create_index("likes_track_id_idx", "likes", ["track_id"])

    op.create_table(
        "playlists",
        uuid_pk(),
        ref("owner_id", "users.id", ondelete="CASCADE"),
        sa.Column("title", sa.Text, nullable=False),
        sa.Column("visibility", sa.Text, nullable=False, server_default="public"),
        timestamp("removed_at", nullable=True, default=False),
        ref("removed_by", "users.id", ondelete="SET NULL", nullable=True),
        timestamp("created_at"),
        timestamp("updated_at"),
        one_of("visibility", ("public", "private")),
    )
    op.create_index("playlists_owner_id_idx", "playlists", ["owner_id"])
    op.create_index("playlists_removed_by_idx", "playlists", ["removed_by"])

    op.create_table(
        "playlist_tracks",
        ref("playlist_id", "playlists.id", ondelete="CASCADE"),
        sa.Column("position", sa.Integer, nullable=False),
        ref("track_id", "tracks.id", ondelete="CASCADE"),
        timestamp("added_at"),
        # Deferred, so a reorder can shift positions inside one transaction (#19).
        sa.PrimaryKeyConstraint("playlist_id", "position", deferrable=True, initially="DEFERRED"),
        sa.CheckConstraint("position >= 0", name="position"),
    )
    op.create_index("playlist_tracks_track_id_idx", "playlist_tracks", ["track_id"])

    op.create_table(
        "follows",
        ref("follower_id", "users.id", ondelete="CASCADE", primary_key=True),
        ref("followee_id", "users.id", ondelete="CASCADE", primary_key=True),
        timestamp("created_at"),
        sa.CheckConstraint("follower_id <> followee_id", name="not_self"),
    )
    op.create_index("follows_followee_id_idx", "follows", ["followee_id"])

    op.create_table(
        "comments",
        uuid_pk(),
        ref("track_id", "tracks.id", ondelete="CASCADE"),
        ref("author_id", "users.id", ondelete="CASCADE"),
        ref("parent_id", "comments.id", ondelete="CASCADE", nullable=True),
        sa.Column("body", sa.Text, nullable=False),
        timestamp("removed_at", nullable=True, default=False),
        timestamp("created_at"),
        timestamp("edited_at", nullable=True, default=False),
        sa.CheckConstraint("parent_id <> id", name="not_own_parent"),
    )
    op.create_index(
        "comments_track_id_created_at_id_idx", "comments", ["track_id", "created_at", "id"]
    )
    op.create_index("comments_author_id_idx", "comments", ["author_id"])
    op.create_index("comments_parent_id_idx", "comments", ["parent_id"])

    op.create_table(
        "blocks",
        ref("blocker_id", "users.id", ondelete="CASCADE", primary_key=True),
        ref("blocked_id", "users.id", ondelete="CASCADE", primary_key=True),
        timestamp("created_at"),
        sa.CheckConstraint("blocker_id <> blocked_id", name="not_self"),
    )
    op.create_index("blocks_blocked_id_idx", "blocks", ["blocked_id"])


def create_behaviour() -> None:
    op.create_table(
        "listen_events",
        bigint_pk(),
        # SET NULL anonymises a deleted account's events (D-029, #16).
        ref("user_id", "users.id", ondelete="SET NULL", nullable=True),
        ref("track_id", "tracks.id", ondelete="CASCADE"),
        sa.Column("event", sa.Text, nullable=False),
        sa.Column("position_ms", sa.Integer, nullable=False),
        sa.Column("listened_ms", sa.Integer, nullable=True),
        sa.Column("source", sa.Text, nullable=False),
        sa.Column("client_event_id", UUID(as_uuid=True), nullable=False),
        timestamp("occurred_at", default=False),
        timestamp("received_at"),
        # NULLS DISTINCT (the default): anonymised rows never collide.
        sa.UniqueConstraint("user_id", "client_event_id"),
        one_of("event", ("start", "end")),
        sa.CheckConstraint("position_ms >= 0", name="position_ms"),
        sa.CheckConstraint("listened_ms >= 0", name="listened_ms"),
    )
    op.execute(
        "CREATE INDEX listen_events_user_id_occurred_at_idx "
        "ON listen_events (user_id, occurred_at DESC)"
    )
    op.create_index("listen_events_track_id_idx", "listen_events", ["track_id"])
    op.create_index("listen_events_occurred_at_idx", "listen_events", ["occurred_at"])

    op.create_table(
        "listen_daily",
        bigint_pk(),
        sa.Column("day", sa.Date, nullable=False),
        ref("user_id", "users.id", ondelete="SET NULL", nullable=True),
        ref("track_id", "tracks.id", ondelete="CASCADE"),
        sa.Column("plays", sa.Integer, nullable=False, server_default="0"),
        sa.Column("listened_ms", sa.BigInteger, nullable=False, server_default="0"),
        sa.Column("completions", sa.Integer, nullable=False, server_default="0"),
        sa.Column("skips", sa.Integer, nullable=False, server_default="0"),
        # NULLS DISTINCT (the default): anonymising two users' rows for the same day
        # and track must not collide.
        sa.UniqueConstraint("day", "user_id", "track_id"),
    )
    op.execute("CREATE INDEX listen_daily_user_id_day_idx ON listen_daily (user_id, day DESC)")
    op.create_index("listen_daily_track_id_idx", "listen_daily", ["track_id"])

    op.create_table(
        "track_stats",
        ref("track_id", "tracks.id", ondelete="CASCADE", primary_key=True),
        sa.Column("play_count", sa.BigInteger, nullable=False, server_default="0"),
        sa.Column("like_count", sa.BigInteger, nullable=False, server_default="0"),
        timestamp("updated_at"),
    )

    op.execute(
        f"""
        CREATE TABLE user_taste (
            user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
            model_version text NOT NULL,
            taste halfvec({EMBEDDING_DIMENSIONS}) NOT NULL,
            updated_at timestamptz NOT NULL DEFAULT now(),
            CONSTRAINT user_taste_pkey PRIMARY KEY (user_id, model_version)
        )
        """
    )

    op.create_table(
        "rec_impressions",
        bigint_pk(),
        ref("user_id", "users.id", ondelete="CASCADE"),
        sa.Column("shelf", sa.Text, nullable=False),
        sa.Column("position", sa.Integer, nullable=False),
        ref("track_id", "tracks.id", ondelete="CASCADE"),
        timestamp("shown_at"),
        one_of("shelf", ("for_you", "because_you_listened", "popular_in_genres", "more_like_this")),
        sa.CheckConstraint("position >= 0", name="position"),
    )
    op.create_index(
        "rec_impressions_user_id_shown_at_idx", "rec_impressions", ["user_id", "shown_at"]
    )
    op.create_index("rec_impressions_track_id_idx", "rec_impressions", ["track_id"])

    op.create_table(
        "onboarding_genres",
        ref("user_id", "users.id", ondelete="CASCADE", primary_key=True),
        sa.Column("genre", sa.Text, primary_key=True),
        timestamp("created_at"),
    )


def create_moderation() -> None:
    op.create_table(
        "reports",
        uuid_pk(),
        # SET NULL keeps the evidence without naming a deleted reporter.
        ref("reporter_id", "users.id", ondelete="SET NULL", nullable=True),
        sa.Column("target_type", sa.Text, nullable=False),
        sa.Column("target_id", UUID(as_uuid=True), nullable=False),
        sa.Column("reason", sa.Text, nullable=False),
        sa.Column("details", sa.Text, nullable=True),
        sa.Column("status", sa.Text, nullable=False, server_default="open"),
        timestamp("created_at"),
        timestamp("resolved_at", nullable=True, default=False),
        one_of("target_type", TARGET_TYPES),
        one_of("reason", ("copyright", "abuse", "spam", "other")),
        one_of("status", ("open", "resolved")),
    )
    op.create_index("reports_status_created_at_idx", "reports", ["status", "created_at"])
    op.create_index("reports_target_type_target_id_idx", "reports", ["target_type", "target_id"])
    op.create_index("reports_reporter_id_idx", "reports", ["reporter_id"])

    op.create_table(
        "moderation_actions",
        uuid_pk(),
        ref("moderator_id", "users.id", ondelete="SET NULL", nullable=True),
        ref("report_id", "reports.id", ondelete="SET NULL", nullable=True),
        sa.Column("target_type", sa.Text, nullable=False),
        sa.Column("target_id", UUID(as_uuid=True), nullable=False),
        sa.Column("action", sa.Text, nullable=False),
        sa.Column("note", sa.Text, nullable=True),
        timestamp("created_at"),
        one_of("target_type", TARGET_TYPES),
        one_of(
            "action",
            ("remove", "restore", "clear_profile", "warn", "ban", "uphold_copyright_strike"),
        ),
    )
    op.create_index(
        "moderation_actions_target_type_target_id_idx",
        "moderation_actions",
        ["target_type", "target_id"],
    )
    op.create_index("moderation_actions_moderator_id_idx", "moderation_actions", ["moderator_id"])
    op.create_index("moderation_actions_report_id_idx", "moderation_actions", ["report_id"])

    op.create_table(
        "strikes",
        uuid_pk(),
        ref("user_id", "users.id", ondelete="CASCADE"),
        sa.Column("kind", sa.Text, nullable=False, server_default="copyright"),
        ref("moderation_action_id", "moderation_actions.id", ondelete="SET NULL", nullable=True),
        timestamp("upheld_at"),
        one_of("kind", ("copyright",)),
    )
    op.create_index("strikes_user_id_idx", "strikes", ["user_id"])
    op.create_index("strikes_moderation_action_id_idx", "strikes", ["moderation_action_id"])

    # No foreign key and no personal data beyond the hash: it outlives the account (D-029).
    op.create_table(
        "banned_identities",
        sa.Column("email_sha256", sa.Text, primary_key=True),
        sa.Column("reason", sa.Text, nullable=False),
        sa.Column("strike_count", sa.Integer, nullable=False, server_default="0"),
        timestamp("created_at"),
        one_of("reason", ("copyright_strikes", "ban")),
        sa.CheckConstraint("email_sha256 ~ '^[0-9a-f]{64}$'", name="email_sha256"),
        sa.CheckConstraint("strike_count >= 0", name="strike_count"),
    )

    op.create_table(
        "audit_log",
        bigint_pk(),
        ref("actor_id", "users.id", ondelete="SET NULL", nullable=True),
        sa.Column("action", sa.Text, nullable=False),
        sa.Column("target_type", sa.Text, nullable=True),
        sa.Column("target_id", UUID(as_uuid=True), nullable=True),
        sa.Column("details", JSONB, nullable=True),
        timestamp("created_at"),
    )
    op.create_index("audit_log_actor_id_idx", "audit_log", ["actor_id"])
    op.create_index("audit_log_created_at_idx", "audit_log", ["created_at"])


def create_queue() -> None:
    # Own SKIP LOCKED queue (D-015). If the spike (#3) picks Procrastinate, #5 replaces
    # this table with Procrastinate's schema in its own migration.
    op.create_table(
        "jobs",
        uuid_pk(),
        sa.Column("kind", sa.Text, nullable=False),
        sa.Column("payload", JSONB, nullable=False, server_default=sa.text("'{}'::jsonb")),
        sa.Column("idempotency_key", sa.Text, nullable=True),
        sa.Column("status", sa.Text, nullable=False, server_default="queued"),
        sa.Column("attempts", sa.Integer, nullable=False, server_default="0"),
        timestamp("run_after"),
        sa.Column("locked_by", sa.Text, nullable=True),
        timestamp("locked_at", nullable=True, default=False),
        sa.Column("last_error", sa.Text, nullable=True),
        timestamp("created_at"),
        timestamp("updated_at"),
        sa.UniqueConstraint("kind", "idempotency_key"),
        one_of("status", ("queued", "running", "done", "failed")),
        sa.CheckConstraint("attempts >= 0", name="attempts"),
    )
    op.create_index(
        "jobs_run_after_idx",
        "jobs",
        ["run_after"],
        postgresql_where=sa.text("status = 'queued'"),
    )
    op.create_index(
        "jobs_locked_at_idx",
        "jobs",
        ["locked_at"],
        postgresql_where=sa.text("status = 'running'"),
    )


# Reverse creation order, so every table goes after the tables that reference it.
TABLES = (
    "jobs",
    "audit_log",
    "banned_identities",
    "strikes",
    "moderation_actions",
    "reports",
    "onboarding_genres",
    "rec_impressions",
    "user_taste",
    "track_stats",
    "listen_daily",
    "listen_events",
    "blocks",
    "comments",
    "follows",
    "playlist_tracks",
    "playlists",
    "likes",
    "track_overrides",
    "track_embeddings_discogs_effnet",
    "track_analysis",
    "track_files",
    "tracks",
    "terms_acceptances",
    "email_tokens",
    "refresh_tokens",
    "auth_identities",
    "users",
)


def downgrade() -> None:
    op.execute("DROP FUNCTION public.refresh_search_document(uuid[], text)")
    for table in TABLES:
        op.drop_table(table)
    op.execute("DROP FUNCTION public.immutable_unaccent(text)")
    for extension in reversed(EXTENSIONS):
        op.execute(f"DROP EXTENSION IF EXISTS {extension}")
