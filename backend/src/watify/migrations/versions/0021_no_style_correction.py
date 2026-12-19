"""The uploader can say a track has no style (#166).

`track_overrides.style_cleared` set means the effective style is null, whatever the analysis
found; unset, the correction wins where there is one, else the analysis (D-055). Expand only:
an older API never sets the column, and its rows keep their meaning.

Revision ID: 0021
Revises: 0020
Create Date: 2026-12-19
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0021"
down_revision: str | Sequence[str] | None = "0020"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

REFRESH_WITH_NO_STYLE = """
        CREATE OR REPLACE FUNCTION public.refresh_search_document(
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
                            CASE WHEN o.style_cleared THEN NULL
                                ELSE coalesce(o.style, a.top_style) END))), 'C')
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

REFRESH_BEFORE = """
        CREATE OR REPLACE FUNCTION public.refresh_search_document(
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


def upgrade() -> None:
    op.add_column(
        "track_overrides",
        sa.Column("style_cleared", sa.Boolean(), nullable=False, server_default=sa.false()),
    )
    op.execute(REFRESH_WITH_NO_STYLE)


def downgrade() -> None:
    op.execute(REFRESH_BEFORE)
    op.drop_column("track_overrides", "style_cleared")
