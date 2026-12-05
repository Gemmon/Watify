"""More like this (#24); For you (#25) arrives with its issue."""

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, Field

from watify.accounts.deps import CurrentUser, optional_user
from watify.api.problems import problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Session, Track, track_answer
from watify.domain.similar import DEFAULT_LIMIT, MAX_LIMIT, PER_UPLOADER
from watify.recs import similar
from watify.tracks import service

router = APIRouter(tags=["recs"])


class SimilarTrack(BaseModel):
    track: Track
    similarity: float = Field(
        description="Cosine similarity of the two tracks' audio embeddings (1 = identical)"
    )


class SimilarTracks(BaseModel):
    items: list[SimilarTrack] = Field(
        description="Most similar first, diversified; empty while the track has no embedding"
    )


@router.get(
    "/tracks/{track_id}/similar",
    summary="Tracks that sound like this one",
    description="Nearest neighbours of the track's audio embedding (active analyzer "
    "version), re-ranked for variety (MMR), with at most "
    f"{PER_UPLOADER} tracks per uploader. Only published public tracks the caller may "
    "see, never the caller's own. 404 for a track the caller may not see.",
    operation_id="listSimilarTracks",
    responses=problem_responses(401, 404),
)
async def list_similar_tracks(
    track_id: UUID,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    viewer: Annotated[CurrentUser | None, Depends(optional_user)],
    limit: Annotated[int, Query(ge=1, le=MAX_LIMIT)] = DEFAULT_LIMIT,
) -> SimilarTracks:
    viewer_id = viewer.id if viewer is not None else None
    await service.visible_track(session, track_id, viewer_id)
    found = await similar.similar_tracks(
        session,
        track_id,
        viewer_id,
        model_version=settings.active_analyzer_version,
        candidates=max(settings.similar_candidates, limit),
        ef_search=settings.similar_ef_search,
        lam=settings.similar_mmr_lambda,
        limit=limit,
    )
    return SimilarTracks(
        items=[
            SimilarTrack(
                track=await track_answer(session, storage, settings, item.track, viewer_id),
                similarity=item.similarity,
            )
            for item in found
        ]
    )
