"""Data for the k6 load test (#44, D-026): `python3 infra/k6/prepare.py`, before `k6 run`.

Run it with the backend's environment (`cd backend && uv run python ../infra/k6/prepare.py`):
it needs `psycopg`, everything else is the standard library. It does two things against an API
that is already running on a seeded database:

1. Registers USERS accounts, reads each verification link from the API log (the console
   mailer writes it as a JSON line, as in `web/e2e/helpers.ts`), verifies and logs in, and
   writes the access tokens to `tokens.json`. The seed's users have no password, so k6 cannot
   use them. Every call carries `X-Proxy-Secret` and a different `X-Client-IP`, so the
   per-IP rate limits count each user on its own address (`accounts/ratelimit.py`).
2. Gives STREAM_TRACKS seeded published tracks a `kind = 'stream'` row in `track_files`
   (the seed makes none, so `GET /tracks/{id}/stream` would answer 409 for every track;
   presigning does not need the object to exist) and writes their ids to `tracks.json`.

Both output files are git-ignored. Tokens are never printed. Environment: API_URL (default
http://127.0.0.1:8000), API_LOG_FILE, PROXY_SHARED_SECRET and DATABASE_URL (required), USERS
(20), STREAM_TRACKS (500). The API must run with the same PROXY_SHARED_SECRET.
"""

import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

import psycopg

HERE = Path(__file__).resolve().parent
API = os.environ.get("API_URL", "http://127.0.0.1:8000").rstrip("/")
PASSWORD = "K6-Load-Test-1!"
USERS = int(os.environ.get("USERS", "20"))
STREAM_TRACKS = int(os.environ.get("STREAM_TRACKS", "500"))
LOG_TIMEOUT_SECONDS = 60


def need(name: str) -> str:
    value = os.environ.get(name)
    if not value:
        raise SystemExit(f"{name} is not set")
    return value


def call(
    method: str, path: str, body: object = None, ip: str | None = None, secret: str = ""
) -> object:
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(f"{API}{path}", data=data, method=method)
    if body is not None:
        request.add_header("Content-Type", "application/json")
    if ip is not None:
        request.add_header("X-Proxy-Secret", secret)
        request.add_header("X-Client-IP", ip)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            raw = response.read()
    except urllib.error.HTTPError as error:
        # The body can echo a request; print the status and the path only.
        raise SystemExit(f"{method} {path}: HTTP {error.code}") from error
    return json.loads(raw) if raw else None


def verification_tokens(log_file: Path, emails: set[str]) -> dict[str, str]:
    """Wait until the log holds a verification link for every email; return their tokens."""
    found: dict[str, str] = {}
    deadline = time.time() + LOG_TIMEOUT_SECONDS
    while True:
        for line in log_file.read_text(encoding="utf8", errors="replace").splitlines():
            if '"email"' not in line:
                continue
            try:
                entry = json.loads(line)
            except json.JSONDecodeError:
                continue
            if entry.get("event") != "email" or entry.get("to") not in emails:
                continue
            for link in entry.get("links", []):
                if "/verify-email?token=" in link:
                    query = urllib.parse.parse_qs(urllib.parse.urlparse(link).query)
                    found[entry["to"]] = query["token"][0]
        if found.keys() >= emails:
            return found
        if time.time() > deadline:
            raise SystemExit(f"no verification email for {len(emails - found.keys())} users")
        time.sleep(1)


def register_users(secret: str, log_file: Path) -> list[str]:
    run = uuid.uuid4().hex[:8]
    terms = call("GET", "/auth/terms")
    version = terms["version"]  # type: ignore[index]
    # 10.47.x.y: one private address per user, so no per-IP limit is shared.
    users = [(f"k6-{run}-{i}@example.com", f"10.47.{i // 250}.{i % 250 + 1}") for i in range(USERS)]
    for i, (email, ip) in enumerate(users):
        call(
            "POST",
            "/auth/register",
            {
                "email": email,
                "password": PASSWORD,
                "display_name": f"K6 Load {i}",
                "terms_version": version,
            },
            ip,
            secret,
        )
    links = verification_tokens(log_file, {email for email, _ in users})
    access_tokens: list[str] = []
    for email, ip in users:
        call("POST", "/auth/verify", {"token": links[email]}, ip, secret)
        tokens = call("POST", "/auth/login", {"email": email, "password": PASSWORD}, ip, secret)
        access_tokens.append(tokens["access_token"])  # type: ignore[index]
    return access_tokens


def add_stream_files(database_url: str) -> list[str]:
    """Insert a stream file row for random published tracks and return their ids."""
    url = database_url.replace("postgresql+psycopg://", "postgresql://", 1)
    with psycopg.connect(url) as connection:
        rows = connection.execute(
            "SELECT id FROM tracks WHERE status = 'published' AND visibility = 'public' "
            "ORDER BY random() LIMIT %s",
            (STREAM_TRACKS,),
        ).fetchall()
        for (track_id,) in rows:
            connection.execute(
                "INSERT INTO track_files (track_id, kind, storage_key, size_bytes) "
                "VALUES (%s, 'stream', %s, 1000000) ON CONFLICT DO NOTHING",
                (track_id, f"k6/{track_id}/stream.m4a"),
            )
    if not rows:
        raise SystemExit("no published tracks: seed first (python -m watify.seed --tracks N)")
    return [str(track_id) for (track_id,) in rows]


def main() -> None:
    secret = need("PROXY_SHARED_SECRET")
    log_file = Path(need("API_LOG_FILE"))
    database_url = need("DATABASE_URL")
    call("GET", "/healthz")
    track_ids = add_stream_files(database_url)
    (HERE / "tracks.json").write_text(json.dumps(track_ids), encoding="utf8")
    print(f"{len(track_ids)} tracks with a stream file -> tracks.json")
    access_tokens = register_users(secret, log_file)
    (HERE / "tokens.json").write_text(json.dumps(access_tokens), encoding="utf8")
    print(f"{len(access_tokens)} users registered and logged in -> tokens.json")


if __name__ == "__main__":
    main()
    sys.exit(0)
