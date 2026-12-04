"""`python -m watify.admin promote <email>` against Postgres (#26, D-029)."""

import os
import subprocess
import sys
from typing import Any

import pytest
from sqlalchemy import Engine, text

from tests.conftest import create_user
from tests.database import needs_database
from watify.admin import Outcome, main, promote

pytestmark = needs_database


def email_of(db: Engine, user_id: object) -> str:
    with db.connect() as connection:
        return connection.execute(
            text("SELECT email FROM users WHERE id = :id"), {"id": user_id}
        ).scalar_one()


def role_of(db: Engine, user_id: object) -> str:
    with db.connect() as connection:
        return connection.execute(
            text("SELECT role FROM users WHERE id = :id"), {"id": user_id}
        ).scalar_one()


def audit_rows(db: Engine, user_id: object) -> list[Any]:
    with db.connect() as connection:
        return list(
            connection.execute(
                text(
                    "SELECT actor_id, action, target_type, details FROM audit_log "
                    "WHERE target_id = :id"
                ),
                {"id": user_id},
            )
        )


def test_the_module_command_makes_an_admin_and_logs_it(
    db: Engine, migrated_database_url: str
) -> None:
    user = create_user(db)
    email = email_of(db, user)
    assert role_of(db, user) == "user"

    # Mixed case and spaces: the email column is case-insensitive.
    command = [sys.executable, "-m", "watify.admin", "promote", f"  {email.upper()} "]
    env = {**os.environ, "DATABASE_URL": migrated_database_url}
    done = subprocess.run(command, env=env, capture_output=True, text=True, check=False)
    assert done.returncode == 0, done.stderr
    assert "promoted" in done.stderr

    assert role_of(db, user) == "admin"
    (entry,) = audit_rows(db, user)
    assert entry.action == "admin.promote"
    assert entry.target_type == "user"
    assert entry.actor_id is None
    # The log names the user by id only: no email address in it.
    assert email not in str(entry.details)


def test_promoting_an_admin_again_changes_and_logs_nothing(db: Engine) -> None:
    user = create_user(db)
    email = email_of(db, user)
    with db.begin() as connection:
        assert promote(connection, email).outcome is Outcome.PROMOTED
    with db.begin() as connection:
        result = promote(connection, email)
    assert result.outcome is Outcome.ALREADY_ADMIN and result.user_id == user
    assert len(audit_rows(db, user)) == 1


def test_an_unknown_or_inactive_account_is_not_promoted(
    db: Engine, migrated_database_url: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    banned = create_user(db)
    with db.begin() as connection:
        connection.execute(
            text("UPDATE users SET status = 'banned' WHERE id = :id"), {"id": banned}
        )
    with db.begin() as connection:
        assert promote(connection, email_of(db, banned)).outcome is Outcome.NOT_FOUND
        assert promote(connection, "nobody@example.com").outcome is Outcome.NOT_FOUND
    assert role_of(db, banned) == "user"

    monkeypatch.setenv("DATABASE_URL", migrated_database_url)
    assert main(["promote", "nobody@example.com"]) == 1
    assert main(["promote", email_of(db, banned)]) == 1
    assert audit_rows(db, banned) == []
