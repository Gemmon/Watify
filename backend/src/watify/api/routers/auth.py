"""Registration, login, tokens and Google sign-in (#14, #15). Endpoints arrive with those issues."""

from fastapi import APIRouter

router = APIRouter(tags=["auth"])
