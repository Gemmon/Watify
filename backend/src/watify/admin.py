"""Administration from the command line: `python -m watify.admin promote <email>` (#26, D-029).

The first admin is made here, against the database that `DATABASE_URL` names.
Existing admins can also manage roles through the API. A CLI promotion writes an `audit_log` row
(`admin.promote`, target the user, no actor) that holds no email address. Promoting an
admin again changes nothing and logs nothing.

Exit status: 0 on success (also when the user was already an admin), 1 when no active
account has that email.
"""

import argparse
import sys
from dataclasses import dataclass
from enum import StrEnum
from uuid import UUID

from sqlalchemy import Connection, create_engine, text

from watify.settings import Settings


class Outcome(StrEnum):
    PROMOTED = "promoted"
    ALREADY_ADMIN = "already admin"
    NOT_FOUND = "not found"


@dataclass(frozen=True)
class Promotion:
    outcome: Outcome
    user_id: UUID | None = None


def promote(connection: Connection, email: str) -> Promotion:
    """Give the active account with this email the admin role, and log it."""
    row = connection.execute(
        text(
            "SELECT id, role FROM users WHERE email = CAST(:email AS citext) "
            "AND status = 'active' FOR UPDATE"
        ),
        {"email": email.strip()},
    ).first()
    if row is None:
        return Promotion(Outcome.NOT_FOUND)
    if row.role == "admin":
        return Promotion(Outcome.ALREADY_ADMIN, row.id)
    connection.execute(
        text("UPDATE users SET role = 'admin', updated_at = now() WHERE id = :id"),
        {"id": row.id},
    )
    connection.execute(
        text(
            "INSERT INTO audit_log (actor_id, action, target_type, target_id, details) "
            "VALUES (NULL, 'admin.promote', 'user', :id, CAST(:details AS jsonb))"
        ),
        {"id": row.id, "details": '{"via": "cli"}'},
    )
    return Promotion(Outcome.PROMOTED, row.id)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m watify.admin")
    commands = parser.add_subparsers(dest="command", required=True)
    promote_parser = commands.add_parser("promote", help="make an account an administrator")
    promote_parser.add_argument("email", help="the account's email address")
    args = parser.parse_args(argv)

    engine = create_engine(Settings().database_url.get_secret_value())
    try:
        with engine.begin() as connection:
            result = promote(connection, args.email)
    finally:
        engine.dispose()
    if result.outcome is Outcome.NOT_FOUND:
        print("no active account has that email", file=sys.stderr)
        return 1
    print(f"{result.outcome}: user {result.user_id}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
