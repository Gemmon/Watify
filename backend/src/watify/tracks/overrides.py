"""The uploader's corrections of genre, style and BPM (#23, D-020, D-055).

The analysis rows are never changed: a correction is one `track_overrides` row per track, kept
as labelled data (what the analyzer said and what the uploader says it should be). Everywhere
a genre, style or BPM is shown or filtered, the override wins where it is set (`watify.search`).
`style_cleared` (`no_style` in the API, #166) says the track has no style: the effective style
is then null, whatever the analysis found.
Each write refreshes the track's search document, since it holds the effective genre and style.
"""

from dataclasses import dataclass
from enum import StrEnum
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.analysis.base import TOP_LEVEL_GENRES
from watify.api.problems import ProblemError
from watify.search_index import refresh_search_documents
from watify.tracks import service

MAX_BPM = 400.0
MAX_STYLE_LENGTH = 60


class BpmAction(StrEnum):
    DOUBLE = "double"
    HALF = "half"


@dataclass(frozen=True)
class Overrides:
    genre: str | None
    style: str | None
    bpm: float | None
    no_style: bool = False


@dataclass(frozen=True)
class Changes:
    """What a request sets. A key in `values` replaces that field (None clears it); a field
    that is not a key stays as it is."""

    values: dict[str, str | float | bool | None]
    bpm_action: BpmAction | None = None


def canonical_genre(genre: str) -> str:
    """The taxonomy's spelling of a top-level genre, or 422."""
    wanted = genre.strip().lower()
    for known in TOP_LEVEL_GENRES:
        if known.lower() == wanted:
            return known
    raise ProblemError(422, "Not a known genre. Use one of: " + "; ".join(TOP_LEVEL_GENRES) + ".")


def clean_style(style: str) -> str:
    cleaned = " ".join(style.split())
    if not cleaned or len(cleaned) > MAX_STYLE_LENGTH or not cleaned.isprintable():
        raise ProblemError(
            422, f"A style is 1 to {MAX_STYLE_LENGTH} printable characters, or null to clear it."
        )
    return cleaned


async def get_overrides(session: AsyncSession, track_id: UUID) -> Overrides | None:
    row = (
        await session.execute(
            text(
                "SELECT genre, style, bpm, style_cleared FROM track_overrides WHERE track_id = :id"
            ),
            {"id": track_id},
        )
    ).first()
    return None if row is None else Overrides(row.genre, row.style, row.bpm, row.style_cleared)


async def apply_changes(
    session: AsyncSession,
    track_id: UUID,
    owner_id: UUID,
    changes: Changes,
    model_version: str,
) -> Overrides | None:
    """Merge `changes` into the owner's override row and refresh the search document.

    404 for a track that is not the caller's. A double or half action starts from the
    effective BPM (the override, else the analysis) and answers 422 when there is none or the
    result leaves 1 to 400. Commits; returns the override row, None once nothing is overridden.
    """
    await service.owned_track_for_update(session, track_id, owner_id)
    current = await get_overrides(session, track_id) or Overrides(None, None, None)
    merged: dict[str, str | float | bool | None] = {
        "genre": current.genre,
        "style": current.style,
        "bpm": current.bpm,
        "no_style": current.no_style,
    }
    merged.update(changes.values)
    if changes.bpm_action is not None:
        base = current.bpm
        if base is None:
            analysis = await service.active_analysis(session, track_id, model_version)
            base = analysis.bpm if analysis is not None else None
        if base is None:
            raise ProblemError(422, "There is no BPM to double or halve yet.")
        result = round(base * 2 if changes.bpm_action is BpmAction.DOUBLE else base / 2, 1)
        if not 1 <= result <= MAX_BPM:
            raise ProblemError(422, f"A BPM must be between 1 and {MAX_BPM:g}.")
        merged["bpm"] = result
    if not merged["no_style"] and all(merged[field] is None for field in ("genre", "style", "bpm")):
        await session.execute(
            text("DELETE FROM track_overrides WHERE track_id = :id"), {"id": track_id}
        )
    else:
        await session.execute(
            text(
                "INSERT INTO track_overrides (track_id, genre, style, bpm, style_cleared) "
                "VALUES (:id, :genre, :style, :bpm, :no_style) "
                "ON CONFLICT (track_id) DO UPDATE SET genre = excluded.genre, "
                "style = excluded.style, bpm = excluded.bpm, "
                "style_cleared = excluded.style_cleared, updated_at = now()"
            ),
            {"id": track_id, **merged},
        )
    await refresh_search_documents(session, [track_id], model_version)
    await session.commit()
    return await get_overrides(session, track_id)
