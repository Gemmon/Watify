"""Cron and worker endpoints behind a shared secret (#5). Endpoints arrive with those issues."""

from fastapi import APIRouter

router = APIRouter(tags=["internal"])
