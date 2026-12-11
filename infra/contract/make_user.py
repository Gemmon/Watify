"""Register, verify and log in one test user for the contract run (#41, ADR 0063).

Verification uses the console mailer: the API logs the verification link as JSON in the
file named by API_LOG_FILE (the same way web/e2e/helpers.ts reads it). The access token is
appended as CONTRACT_TOKEN to the file named by GITHUB_ENV (masked in the log first), or to
the file named by the first argument; it is never printed.

Usage: python3 infra/contract/make_user.py [token-env-file]
Environment: API_URL (default http://localhost:8000), API_LOG_FILE (required).
"""

from __future__ import annotations

import json
import os
import secrets
import sys
import time
import urllib.error
import urllib.request
from urllib.parse import parse_qs, urlparse

API = os.environ.get("API_URL", "http://localhost:8000").rstrip("/")


def call(method: str, path: str, body: dict | None = None) -> tuple[int, dict | None]:
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(
        API + path,
        data=data,
        method=method,
        headers={"Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            return resp.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as err:
        return err.code, None


def find_link(log_file: str, to: str) -> str | None:
    try:
        with open(log_file, encoding="utf-8") as handle:
            lines = handle.read().splitlines()
    except OSError:
        return None
    for line in lines:
        if '"email"' not in line or to not in line:
            continue
        try:
            entry = json.loads(line)
        except ValueError:
            continue
        if entry.get("event") != "email" or entry.get("to") != to:
            continue
        for link in entry.get("links") or []:
            if "/verify-email?token=" in link:
                return link
    return None


def main() -> int:
    log_file = os.environ["API_LOG_FILE"]
    email = f"contract-{secrets.token_hex(6)}@example.com"
    # The API rule: a lowercase letter, an uppercase letter, a digit and a symbol.
    password = "Aa1!" + secrets.token_urlsafe(20)
    status, terms = call("GET", "/auth/terms")
    assert status == 200 and terms, f"terms: {status}"
    status, _ = call(
        "POST",
        "/auth/register",
        {
            "email": email,
            "password": password,
            "display_name": "Contract Test",
            "terms_version": terms["version"],
        },
    )
    assert status in (200, 201, 202), f"register: {status}"
    link = None
    for _ in range(40):
        link = find_link(log_file, email)
        if link:
            break
        time.sleep(0.5)
    assert link, "no verification link in the API log"
    token = parse_qs(urlparse(link).query)["token"][0]
    status, _ = call("POST", "/auth/verify", {"token": token})
    assert status == 204, f"verify: {status}"
    status, tokens = call("POST", "/auth/login", {"email": email, "password": password})
    assert status == 200 and tokens, f"login: {status}"
    access = tokens["access_token"]
    github_env = os.environ.get("GITHUB_ENV")
    target = github_env or (sys.argv[1] if len(sys.argv) > 1 else None)
    if not target:
        print(
            "no GITHUB_ENV and no file argument; nowhere to put the token",
            file=sys.stderr,
        )
        return 1
    if github_env:
        print(f"::add-mask::{access}")
    with open(target, "a", encoding="utf-8") as out:
        out.write(f"CONTRACT_TOKEN={access}\n")
    print(f"test user {email} ready")
    return 0


if __name__ == "__main__":
    sys.exit(main())
