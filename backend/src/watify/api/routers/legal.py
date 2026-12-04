"""Legal texts and re-acceptance of the terms (#27, D-029, D-038)."""

from datetime import datetime
from typing import Annotated, Final

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field
from sqlalchemy.ext.asyncio import AsyncSession

from watify import legal
from watify.accounts import service
from watify.accounts.deps import CurrentUser, current_user
from watify.api.problems import ProblemError, problem_responses
from watify.db import get_session

router = APIRouter(tags=["legal"])

Session = Annotated[AsyncSession, Depends(get_session)]
SignedIn = Annotated[CurrentUser, Depends(current_user)]

DOC_NAMES: Final = ", ".join(legal.DOCUMENTS)


class LegalDocument(BaseModel):
    doc: str = Field(description=f"One of: {DOC_NAMES}.")
    version: str = Field(description="The terms version this text belongs to.")
    published_at: datetime
    media_type: str = Field(default="text/markdown", description="Format of `content`.")
    content: str


class AcceptTermsRequest(BaseModel):
    terms_version: str = Field(
        description="The version being accepted; must be the current one (`GET /auth/terms`)."
    )


@router.get(
    "/legal/{doc}",
    summary="The current version of the terms, privacy policy or copyright policy",
    description=f"`doc` is one of: {DOC_NAMES}. Markdown, versioned with the terms.",
    operation_id="getLegalDocument",
    responses=problem_responses(404),
)
async def get_legal_document(doc: str, session: Session) -> LegalDocument:
    if doc not in legal.DOCUMENTS:
        raise ProblemError(404, f"There is no legal document called {doc!r}.")
    current = await service.current_terms(session)
    if current is None:
        raise ProblemError(404, "No terms version is published.")
    content = legal.read_text(current.version, doc)
    if content is None:
        raise ProblemError(404, "The text of the current version is not available.")
    return LegalDocument(
        doc=doc, version=current.version, published_at=current.published_at, content=content
    )


@router.post(
    "/me/terms",
    status_code=204,
    summary="Accept the current terms version",
    description="Records that the signed-in user accepted the current version, which "
    "unlocks the posting endpoints again after a new version was published.",
    operation_id="acceptTerms",
    responses=problem_responses(401, 409),
)
async def accept_terms(body: AcceptTermsRequest, user: SignedIn, session: Session) -> None:
    await service.accept_current_terms(session, user.id, body.terms_version)
