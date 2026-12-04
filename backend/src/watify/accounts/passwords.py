"""argon2id password hashes (D-022) through pwdlib.

Hashing costs about 64 MiB and tens of milliseconds, so it runs in a worker thread and
never blocks the event loop. Checking a password for an unknown account still hashes
against a dummy value, so the answer takes as long whether or not the email exists.
"""

import asyncio
from functools import cache

from pwdlib import PasswordHash
from pwdlib.hashers.argon2 import Argon2Hasher

MIN_PASSWORD_LENGTH = 8
MAX_PASSWORD_LENGTH = 128

PASSWORD_RULES = (
    "at least 8 characters, with a lowercase letter, an uppercase letter, a digit and a symbol"
)


def password_problems(password: str) -> list[str]:
    """What a new password lacks under the composition rules (D-034); empty when it is fine."""
    problems: list[str] = []
    if len(password) < MIN_PASSWORD_LENGTH:
        problems.append(f"at least {MIN_PASSWORD_LENGTH} characters")
    if not any(c.islower() for c in password):
        problems.append("a lowercase letter")
    if not any(c.isupper() for c in password):
        problems.append("an uppercase letter")
    if not any(c.isdigit() for c in password):
        problems.append("a digit")
    if all(c.isalnum() for c in password):
        problems.append("a symbol (anything other than a letter or digit, a space counts)")
    return problems


def check_new_password(password: str) -> str:
    """Pydantic validator for a new password: raises ValueError naming what is missing."""
    problems = password_problems(password)
    if problems:
        raise ValueError("password needs " + ", ".join(problems))
    return password


_hasher = PasswordHash((Argon2Hasher(),))


@cache
def _dummy_hash() -> str:
    return _hasher.hash("watify-dummy-password-for-timing")


async def hash_password(password: str) -> str:
    return await asyncio.to_thread(_hasher.hash, password)


async def verify_password(password: str, stored: str | None) -> tuple[bool, str | None]:
    """Check `password` against `stored`; returns (valid, new hash if the parameters changed).

    With no stored hash (unknown email, Google-only account) it spends the same time on a
    dummy hash and answers invalid.
    """
    if stored is None:
        await asyncio.to_thread(_hasher.verify, password, _dummy_hash())
        return False, None
    return await asyncio.to_thread(_hasher.verify_and_update, password, stored)
