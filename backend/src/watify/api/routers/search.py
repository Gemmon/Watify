"""Search with typo tolerance and filters (#22). Endpoints arrive with those issues."""

from fastapi import APIRouter

router = APIRouter(tags=["search"])
