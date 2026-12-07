"""More like this (#24), For you and the other shelves, onboarding genres (#25).

Every shelf served to a signed-in user is logged in `rec_impressions` (shelf, position,
track); a play started from a shelf carries the listen `source` `recs:<shelf>`, which is how
clicks are attributed (`watify.recs.impressions`).
"""

from enum import StrEnum
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, Field

from watify.accounts.deps import CurrentUser, current_user, optional_user
from watify.analysis.base import TOP_LEVEL_GENRES
from watify.api.problems import ProblemError, problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage, Session, Track, track_answer
from watify.domain import recs as rules
from watify.domain.similar import DEFAULT_LIMIT, MAX_LIMIT, PER_UPLOADER
from watify.recs import for_you, impressions, similar
from watify.settings import Settings
from watify.tracks import service

router = APIRouter(tags=["recs"])

User = Annotated[CurrentUser, Depends(current_user)]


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
    "see, never the caller's own. 404 for a track the caller may not see. For a "
    "signed-in caller the answer is logged as impressions of the `more_like_this` shelf.",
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
    answer = SimilarTracks(
        items=[
            SimilarTrack(
                track=await track_answer(session, storage, settings, item.track, viewer_id),
                similarity=item.similarity,
            )
            for item in found
        ]
    )
    if viewer_id is not None and found:
        await impressions.log_impressions(
            session, viewer_id, rules.Shelf.MORE_LIKE_THIS, [item.track.id for item in found]
        )
        await session.commit()
    return answer


# --- onboarding genres --------------------------------------------------------------------


class OnboardingGenres(BaseModel):
    genres: list[str] = Field(
        max_length=len(TOP_LEVEL_GENRES),
        description=f"At least {rules.MIN_ONBOARDING_GENRES} different top-level genres "
        f"({'; '.join(TOP_LEVEL_GENRES)}), matched case-insensitively; the answer spells "
        "them as the taxonomy does, in its order",
    )


@router.get(
    "/me/onboarding-genres",
    summary="The caller's onboarding genres",
    description="Empty until the caller picks them.",
    operation_id="getOnboardingGenres",
    responses=problem_responses(401),
)
async def get_onboarding_genres(session: Session, user: User) -> OnboardingGenres:
    stored = set(await for_you.onboarding_genres(session, user.id))
    return OnboardingGenres(genres=[genre for genre in TOP_LEVEL_GENRES if genre in stored])


@router.put(
    "/me/onboarding-genres",
    summary="Pick the genres For you starts from",
    description=f"Replaces the caller's genres; at least {rules.MIN_ONBOARDING_GENRES} "
    "different top-level genres, else 422. Until the caller has listened to or liked "
    "anything, For you is popular tracks in these genres (and new uploads of followed users).",
    operation_id="setOnboardingGenres",
    responses=problem_responses(401, 422),
)
async def set_onboarding_genres(
    body: OnboardingGenres, session: Session, user: User
) -> OnboardingGenres:
    try:
        genres = rules.clean_genres(body.genres, TOP_LEVEL_GENRES)
    except ValueError as exc:
        raise ProblemError(
            422,
            f"{exc}. Pick at least {rules.MIN_ONBOARDING_GENRES} of: "
            + "; ".join(TOP_LEVEL_GENRES)
            + ".",
        ) from None
    await for_you.set_onboarding_genres(session, user.id, genres)
    await session.commit()
    return OnboardingGenres(genres=genres)


# --- shelves ------------------------------------------------------------------------------


class RecommendationShelfName(StrEnum):
    FOR_YOU = rules.Shelf.FOR_YOU.value
    BECAUSE_YOU_LISTENED = rules.Shelf.BECAUSE_YOU_LISTENED.value
    POPULAR_IN_GENRES = rules.Shelf.POPULAR_IN_GENRES.value


class RecommendedTrack(BaseModel):
    track: Track
    sources: list[rules.Source] = Field(
        description="Why it is here: `taste` (near your taste), `followed` (a new upload of "
        "someone you follow), `popular` (popular in your genres), `similar` (near the "
        "`because` track)"
    )


class RecommendationShelf(BaseModel):
    shelf: RecommendationShelfName
    because: Track | None = Field(
        default=None,
        description="because_you_listened: the completed track the shelf is built on",
    )
    items: list[RecommendedTrack] = Field(
        description="Best first, at most 2 per uploader. Play them with the listen source "
        "`recs:<shelf>` so the click is attributed."
    )


def rec_params(settings: Settings) -> for_you.RecParams:
    return for_you.RecParams(
        model_version=settings.active_analyzer_version,
        candidates=settings.similar_candidates,
        ef_search=settings.similar_ef_search,
        lam=settings.similar_mmr_lambda,
    )


@router.get(
    "/me/recommendations",
    summary="A recommendation shelf for the caller",
    description="`for_you`: tracks near the caller's taste (likes, completed and skipped "
    "listens, recent ones weighing more), new uploads of followed users and popular tracks "
    "in the onboarding genres, blended and diversified. `because_you_listened`: tracks like "
    "the caller's most recently completed track (`because`). `popular_in_genres`: most "
    "played in the onboarding genres (overall without any). Never the caller's own tracks, "
    "tracks played in the last 14 days or liked, or tracks of blocked users. The answer "
    "is logged as impressions.",
    operation_id="getRecommendations",
    responses=problem_responses(401),
)
async def get_recommendations(
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    user: User,
    shelf: RecommendationShelfName = RecommendationShelfName.FOR_YOU,
    limit: Annotated[int, Query(ge=1, le=rules.MAX_LIMIT)] = rules.DEFAULT_LIMIT,
) -> RecommendationShelf:
    found = await for_you.recommend(
        session, user.id, rules.Shelf(shelf.value), rec_params(settings), limit=limit
    )
    ids = [item.track_id for item in found.items]
    rows = await similar.tracks_by_id(
        session, ids + ([found.because] if found.because is not None else [])
    )
    answer = RecommendationShelf(
        shelf=shelf,
        because=(
            await track_answer(session, storage, settings, rows[found.because], user.id)
            if found.because is not None and found.because in rows
            else None
        ),
        items=[
            RecommendedTrack(
                track=await track_answer(session, storage, settings, rows[item.track_id], user.id),
                sources=list(item.sources),
            )
            for item in found.items
            if item.track_id in rows
        ],
    )
    await impressions.log_impressions(
        session, user.id, found.shelf, [item.track.id for item in answer.items]
    )
    await session.commit()
    return answer
