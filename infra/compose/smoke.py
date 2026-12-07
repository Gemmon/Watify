"""Smoke test of the running compose stack (D-056): `python3 infra/compose/smoke.py`.

Standard library only. Signs up (the verification link is read from the API log, where the
console mailer writes it), uploads one generated WAV through the API and the presigned PUT,
and waits until the track is `ready` and its analysis is `done`. Exits 1 with a reason on any
failure. API_PORT and WEB_PORT are the ones compose.yaml publishes (defaults 8000 and 5173).
"""

import io
import json
import math
import os
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import wave

API = f"http://127.0.0.1:{os.environ.get('API_PORT', '8000')}"
WEB = f"http://127.0.0.1:{os.environ.get('WEB_PORT', '5173')}"
PASSWORD = "Compose-Smoke-1!"
TIMEOUT_SECONDS = 240


def call(method: str, url: str, body: object = None, token: str | None = None) -> object:
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, method=method)
    if body is not None:
        request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            raw = response.read()
    except urllib.error.HTTPError as error:
        raise SystemExit(f"{method} {url}: HTTP {error.code} {error.read().decode()[:500]}") from error
    return json.loads(raw) if raw else None


def click_track_wav(seconds: int = 40, rate: int = 22050, bpm: int = 120) -> bytes:
    """A mono 16-bit WAV with a click on every beat over a quiet A major chord."""
    beat = 60 / bpm * rate
    chord = (220.0, 277.18, 329.63)
    frames = bytearray()
    for i in range(seconds * rate):
        since = (i % beat) / rate
        click = math.exp(-since * 60) * (
            math.sin(2 * math.pi * 90 * since) + 0.6 * math.sin(2 * math.pi * 1800 * since)
        )
        pad = sum(math.sin(2 * math.pi * hz * i / rate) for hz in chord) / 3
        value = max(-1.0, min(1.0, 0.7 * click + 0.15 * pad))
        frames += struct.pack("<h", round(value * 20000))
    out = io.BytesIO()
    with wave.open(out, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(rate)
        wav.writeframes(bytes(frames))
    return out.getvalue()


def verification_token(email: str) -> str:
    """The console mailer logs every email as a JSON line with its links."""
    deadline = time.time() + 60
    while time.time() < deadline:
        logs = subprocess.run(
            ["docker", "compose", "logs", "--no-log-prefix", "api"],
            capture_output=True,
            text=True,
            check=False,
        ).stdout
        for line in logs.splitlines():
            if email not in line or '"email"' not in line:
                continue
            try:
                entry = json.loads(line)
            except json.JSONDecodeError:
                continue
            for link in entry.get("links", []):
                if "/verify-email?token=" in link:
                    return urllib.parse.parse_qs(urllib.parse.urlparse(link).query)["token"][0]
        time.sleep(2)
    raise SystemExit(f"no verification email for {email} in the api log")


def put_original(upload: dict[str, object], payload: bytes) -> None:
    """PUT to the presigned URL. Its host is storage.localhost, which the signature covers:
    connect to loopback and send that host in the Host header."""
    parsed = urllib.parse.urlparse(str(upload["url"]))
    url = parsed._replace(netloc=f"127.0.0.1:{parsed.port}").geturl()
    request = urllib.request.Request(url, data=payload, method="PUT")
    for name, value in dict(upload["headers"]).items():  # type: ignore[arg-type]
        request.add_header(name, value)
    request.add_header("Host", parsed.netloc)
    try:
        urllib.request.urlopen(request, timeout=60).close()
    except urllib.error.HTTPError as error:
        raise SystemExit(f"PUT original: HTTP {error.code} {error.read().decode()[:500]}") from error


def main() -> None:
    health = call("GET", f"{API}/healthz")
    print("api /healthz:", health)
    proxied = call("GET", f"{WEB}/api/healthz")
    print("web /api/healthz through the Vite proxy:", proxied)

    email = f"smoke-{int(time.time())}@example.com"
    terms = call("GET", f"{API}/auth/terms")
    call(
        "POST",
        f"{API}/auth/register",
        {
            "email": email,
            "password": PASSWORD,
            "display_name": "Compose Smoke",
            "terms_version": terms["version"],  # type: ignore[index]
        },
    )
    call("POST", f"{API}/auth/verify", {"token": verification_token(email)})
    tokens = call("POST", f"{API}/auth/login", {"email": email, "password": PASSWORD})
    token = tokens["access_token"]  # type: ignore[index]
    print("signed up and logged in as", email)

    draft = call(
        "POST",
        f"{API}/tracks",
        {"title": "Compose smoke track", "content_type": "audio/wav"},
        token,
    )
    track_id = draft["track"]["id"]  # type: ignore[index]
    put_original(draft["upload"], click_track_wav())  # type: ignore[index, arg-type]
    call("POST", f"{API}/tracks/{track_id}/complete", None, token)
    print("uploaded track", track_id)

    deadline = time.time() + TIMEOUT_SECONDS
    state = ("?", "?")
    while time.time() < deadline:
        track = call("GET", f"{API}/tracks/{track_id}", None, token)
        state = (track["status"], track["analysis_status"])  # type: ignore[index]
        if state[0] in ("rejected", "failed") or state[1] == "failed":
            raise SystemExit(f"track ended as status={state[0]} analysis={state[1]}")
        if state[0] in ("ready", "published") and state[1] == "done":
            print(f"track ready, analysis done: {track['analysis']}")  # type: ignore[index]
            return
        time.sleep(3)
    raise SystemExit(f"timed out: status={state[0]} analysis={state[1]}")


if __name__ == "__main__":
    main()
    sys.exit(0)
