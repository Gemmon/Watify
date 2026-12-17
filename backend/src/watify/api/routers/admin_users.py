"""Administrator directory, account details and role changes (#116, D-083)."""

import asyncio
from datetime import datetime
from typing import Annotated, Literal
from uuid import UUID

from fastapi import APIRouter, Depends, Query, Request, Response
from pydantic import BaseModel
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.deps import CurrentUser, require_admin
from watify.accounts.export import AVATAR_LINK_SECONDS
from watify.accounts.roles import change_role
from watify.api.pagination import (
    MAX_CURSOR_LENGTH,
    Page,
    PageParams,
    build_page,
    decode_cursor,
    page_params,
)
from watify.api.problems import ProblemError, problem_responses
from watify.db import get_session
from watify.domain.moderation import ModAction, ReportReason, TargetType
from watify.search.service import set_typo_threshold
from watify.storage import Storage

router = APIRouter(prefix="/admin/users", tags=["admin"])
Session = Annotated[AsyncSession, Depends(get_session)]
Admin = Annotated[CurrentUser, Depends(require_admin)]

type Role = Literal["user", "admin"]
type Status = Literal["active", "banned", "deleted"]


class DirectoryUser(BaseModel):
    id: UUID
    email: str | None
    display_name: str
    role: Role
    status: Status
    banned_until: datetime | None
    created_at: datetime


class UserReport(BaseModel):
    id: UUID
    created_at: datetime
    target_type: TargetType
    target_id: UUID
    reason: ReportReason
    details: str | None
    status: Literal["open", "resolved"]


class UserAction(BaseModel):
    id: UUID
    created_at: datetime
    target_type: TargetType
    target_id: UUID
    action: ModAction
    note: str | None
    reason_for_user: str | None
    moderator_id: UUID | None


class AdminUserDetail(DirectoryUser):
    bio: str | None
    avatar_url: str | None
    email_verified: bool
    upload_banned: bool
    upheld_strikes: int
    track_counts: dict[str, int]
    reports: Page[UserReport]
    history: Page[UserAction]


class RoleChange(BaseModel):
    role: Role


_COLUMNS = (
    "id, CASE WHEN status <> 'deleted' THEN email::text END AS email, display_name, "
    "role, status, banned_until, created_at"
)
_TARGETS = (
    "WITH targets AS (SELECT 'user' AS type, CAST(:id AS uuid) AS id "
    "UNION ALL SELECT 'track', id FROM tracks WHERE owner_id = :id "
    "UNION ALL SELECT 'comment', id FROM comments WHERE author_id = :id "
    "UNION ALL SELECT 'playlist', id FROM playlists WHERE owner_id = :id) "
)
_DETAIL_LIMIT = 20


async def _audit_read(
    session: AsyncSession, actor: UUID, *, user_id: UUID | None = None, count: int | None = None
) -> None:
    await session.execute(
        text(
            "INSERT INTO audit_log (actor_id, action, target_type, target_id, details) "
            "VALUES (:actor, 'admin.view_user', 'user', :id, "
            "jsonb_strip_nulls(jsonb_build_object('count', CAST(:count AS integer))))"
        ),
        {"actor": actor, "id": user_id, "count": count},
    )
    await session.commit()


@router.get(
    "",
    summary="Search the account directory by display name or exact email",
    operation_id="listAdminUsers",
    responses=problem_responses(400, 401, 403, 422),
)
async def list_users(
    admin: Admin,
    session: Session,
    response: Response,
    params: Annotated[PageParams, Depends(page_params)],
    q: Annotated[str, Query(max_length=320)] = "",
    status: Status | None = None,
    role: Role | None = None,
) -> Page[DirectoryUser]:
    conditions: list[str] = []
    values: dict[str, object] = {"limit": params.limit + 1}
    if query := q.strip():
        if "\x00" in query:
            raise ProblemError(422, "The search contains a value that cannot be stored.")
        if "@" in query:
            conditions.append("status <> 'deleted' AND email = CAST(:q AS citext)")
        else:
            await set_typo_threshold(session)
            conditions.append("immutable_unaccent(:q) <% immutable_unaccent(display_name)")
        values["q"] = query
    if status is not None:
        conditions.append("status = :status")
        values["status"] = status
    if role is not None:
        conditions.append("role = :role")
        values["role"] = role
    if params.cursor is not None:
        at, user_id = decode_cursor(params.cursor, [datetime, UUID])
        conditions.append("(created_at, id) < (:after_at, :after_id)")
        values.update(after_at=at, after_id=user_id)
    where = " WHERE " + " AND ".join(conditions) if conditions else ""
    rows = await session.execute(
        # Only fixed SQL fragments are interpolated; search and filters are bound.
        # nosemgrep: avoid-sqlalchemy-text
        text(f"SELECT {_COLUMNS} FROM users{where} ORDER BY created_at DESC, id DESC LIMIT :limit"),
        values,
    )
    page = build_page(
        [DirectoryUser.model_validate(row, from_attributes=True) for row in rows],
        params.limit,
        key=lambda item: (item.created_at, item.id),
    )
    await _audit_read(session, admin.id, count=sum(item.email is not None for item in page.items))
    response.headers["Cache-Control"] = "no-store"
    return page


async def _related_page[T: (UserReport, UserAction)](
    session: AsyncSession, user_id: UUID, cursor: str | None, model: type[T]
) -> Page[T]:
    # These are both indexed by (target_type, target_id).
    table = "reports" if model is UserReport else "moderation_actions"
    values: dict[str, object] = {"id": user_id, "limit": _DETAIL_LIMIT + 1}
    where = ""
    if cursor is not None:
        at, row_id = decode_cursor(cursor, [datetime, UUID])
        values.update(after_at=at, after_id=row_id)
        where = "WHERE (r.created_at, r.id) < (:after_at, :after_id) "
    rows = await session.execute(
        # Only fixed table names and fragments are interpolated.
        # nosemgrep: avoid-sqlalchemy-text
        text(
            f"{_TARGETS}SELECT r.* FROM targets t JOIN {table} r "
            f"ON r.target_type = t.type AND r.target_id = t.id {where}"
            "ORDER BY r.created_at DESC, r.id DESC LIMIT :limit"
        ),
        values,
    )
    return build_page(
        [model.model_validate(row, from_attributes=True) for row in rows],
        _DETAIL_LIMIT,
        key=lambda item: (item.created_at, item.id),
    )


@router.get(
    "/{user_id}",
    summary="An account, its tracks by state, reports and moderation history",
    operation_id="getAdminUser",
    responses=problem_responses(400, 401, 403, 404),
)
async def get_user(
    user_id: UUID,
    admin: Admin,
    session: Session,
    request: Request,
    response: Response,
    reports_cursor: Annotated[str | None, Query(max_length=MAX_CURSOR_LENGTH)] = None,
    history_cursor: Annotated[str | None, Query(max_length=MAX_CURSOR_LENGTH)] = None,
) -> AdminUserDetail:
    row = (
        (
            await session.execute(
                # nosemgrep: avoid-sqlalchemy-text
                text(
                    f"SELECT {_COLUMNS}, bio, avatar_key, upload_banned, "
                    "email_verified_at IS NOT NULL AS email_verified, "
                    "(SELECT count(*) FROM strikes WHERE user_id = :id AND kind = 'copyright') "
                    "AS upheld_strikes FROM users WHERE id = :id"
                ),
                {"id": user_id},
            )
        )
        .mappings()
        .one_or_none()
    )
    if row is None:
        raise ProblemError(404, "No such user.")
    counts = await session.execute(
        text("SELECT status, count(*) FROM tracks WHERE owner_id = :id GROUP BY status"),
        {"id": user_id},
    )
    storage: Storage = request.app.state.storage
    avatar = (
        await asyncio.to_thread(storage.presign_get, row.avatar_key, AVATAR_LINK_SECONDS)
        if row.avatar_key
        else None
    )
    detail = AdminUserDetail.model_validate(
        dict(row)
        | {
            "avatar_url": avatar,
            "track_counts": {status: count for status, count in counts},
            "reports": await _related_page(session, user_id, reports_cursor, UserReport),
            "history": await _related_page(session, user_id, history_cursor, UserAction),
        }
    )
    await _audit_read(session, admin.id, user_id=user_id)
    response.headers["Cache-Control"] = "no-store"
    return detail


@router.put(
    "/{user_id}/role",
    summary="Promote or demote an administrator",
    operation_id="setAdminUserRole",
    responses=problem_responses(401, 403, 404, 409, 422),
)
async def set_role(user_id: UUID, body: RoleChange, admin: Admin, session: Session) -> RoleChange:
    await change_role(session, admin.id, user_id, body.role)
    await session.commit()
    return body
