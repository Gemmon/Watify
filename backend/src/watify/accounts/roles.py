"""Serialize changes that can reduce the number of active administrators."""

from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.api.problems import ProblemError


async def lock_active_admins(session: AsyncSession, target_id: UUID) -> set[UUID]:
    """Lock the target and active admins, in UUID order, before checking their roles."""
    rows = await session.execute(
        text(
            "SELECT id, role, status FROM users WHERE id = :id "
            "OR (role = 'admin' AND status = 'active') ORDER BY id FOR NO KEY UPDATE"
        ),
        {"id": target_id},
    )
    return {row.id for row in rows if row.role == "admin" and row.status == "active"}


def require_another_admin(admins: set[UUID], target_id: UUID) -> None:
    if admins == {target_id}:
        raise ProblemError(409, "Promote another active administrator first.")


async def change_role(session: AsyncSession, actor_id: UUID, target_id: UUID, role: str) -> None:
    admins = await lock_active_admins(session, target_id)
    if actor_id not in admins:
        raise ProblemError(403, "Only active administrators can do this.")
    if role == "user" and actor_id == target_id:
        raise ProblemError(409, "You cannot demote yourself.")
    row = (
        await session.execute(
            text("SELECT role, status FROM users WHERE id = :id"), {"id": target_id}
        )
    ).first()
    if row is None:
        raise ProblemError(404, "No such user.")
    if role == "admin" and row.status != "active":
        raise ProblemError(409, "Only active accounts can be promoted.")
    if row.role == role:
        return
    if role == "user":
        require_another_admin(admins, target_id)
    await session.execute(
        text("UPDATE users SET role = :role, updated_at = now() WHERE id = :id"),
        {"id": target_id, "role": role},
    )
    await session.execute(
        text(
            "INSERT INTO audit_log (actor_id, action, target_type, target_id) "
            "VALUES (:actor, :action, 'user', :id)"
        ),
        {
            "actor": actor_id,
            "action": "admin.promote" if role == "admin" else "admin.demote",
            "id": target_id,
        },
    )
