"""How every reader picks an analysis version (#13, D-059).

Analysis rows (`track_analysis`) and embeddings (`track_embeddings_*`) are stored per
`model_version`, so a new analyzer can be backfilled beside the old one. Readers show one
version, the active one (`ACTIVE_ANALYZER_VERSION`); this module is the single place that
says how: `active_version(settings)` names it, `ANALYSIS_LATERAL` is the SQL join to the
analysis row of the bound `:model_version`, `analysis_for_tracks` runs that join for a list
of tracks, and `EMBEDDING_TABLE` is where the active family's vectors live.

Search (`watify.search.service`), browse, More like this and For you (`watify.recs`) all
build their SQL from these names. A reader that needs analysis data takes them from here
and never hard-codes a version or a table.
"""

from dataclasses import dataclass
from typing import Final
from uuid import UUID

from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.dialects.postgresql import UUID as PG_UUID
from sqlalchemy.ext.asyncio import AsyncSession

from watify.settings import Settings

# One embedding table per model family (D-014). Every analyzer so far writes Discogs-EffNet
# embeddings (1280-d); a new family or dimension adds its table
# (docs/operations/embedding-dimensions.md) and is chosen here.
EMBEDDING_TABLE: Final = "track_embeddings_discogs_effnet"
HNSW_INDEX: Final = "track_embeddings_discogs_effnet_embedding_idx"

# Joins the newest analysis row of `:model_version` as `a` (all null when the track has none
# yet); `t` is the track. Append to a FROM clause that has `tracks t`.
ANALYSIS_LATERAL: Final = (
    "LEFT JOIN LATERAL (SELECT ta.id AS analysis_id, ta.bpm, ta.key, ta.scale, "
    "ta.top_genre, ta.top_style "
    "FROM track_analysis ta WHERE ta.track_id = t.id AND ta.model_version = :model_version "
    "ORDER BY ta.created_at DESC LIMIT 1) a ON true "
)


def active_version(settings: Settings) -> str:
    """The analyzer version reads show."""
    return settings.active_analyzer_version


@dataclass(frozen=True)
class TrackAnalysis:
    track_id: UUID
    bpm: float | None
    key: str | None
    scale: str | None
    top_genre: str | None
    top_style: str | None


# Only the constant `ANALYSIS_LATERAL` is interpolated; the values are bound.
# nosemgrep: avoid-sqlalchemy-text
_FOR_TRACKS = text(
    "SELECT t.id AS track_id, a.bpm, a.key, a.scale, a.top_genre, a.top_style "
    f"FROM tracks t {ANALYSIS_LATERAL}WHERE t.id = ANY(:ids) AND a.analysis_id IS NOT NULL"
).bindparams(bindparam("ids", type_=ARRAY(PG_UUID(as_uuid=True))))


async def analysis_for_tracks(
    session: AsyncSession, track_ids: list[UUID], model_version: str
) -> dict[UUID, TrackAnalysis]:
    """The analysis of `model_version` for each of `track_ids` that has one."""
    if not track_ids:
        return {}
    rows = await session.execute(_FOR_TRACKS, {"ids": track_ids, "model_version": model_version})
    return {
        row.track_id: TrackAnalysis(
            row.track_id, row.bpm, row.key, row.scale, row.top_genre, row.top_style
        )
        for row in rows
    }
