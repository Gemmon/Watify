"""Data for the Maestro flows: `python3 android/maestro/prepare.py`, on the watify-android-it stack.

Standard library only. Makes a creator with published tracks (the backend's CC0 fixtures) and a
verified listener, and prints the variables the flows need. Running it again makes new ones.
"""

import importlib.util
import json
import os
import subprocess
import time
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CONTAINER = os.environ.get("API_CONTAINER", "watify-android-it-api-1")
os.environ.setdefault("API_PORT", "8001")

spec = importlib.util.spec_from_file_location("smoke", ROOT / "infra/compose/smoke.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)

PASSWORD = "Maestro-1!"
TRACKS = [
    ("Acid house", "electronic-acid-house-doctor-dreamchip.ogg"),
    ("Anitra dance", "classical-grieg-anitras-dance-musopen.ogg"),
    ("At the park", "jazz-at-the-park-manwithmetalpig.ogg"),
    ("Punk short", "rock-punk-rock-short31-bainmack.ogg"),
]


def verification_token(email: str) -> str:
    for _ in range(40):
        logs = subprocess.run(["docker", "logs", "--since", "5m", CONTAINER], capture_output=True, text=True)
        for line in (logs.stdout + logs.stderr).splitlines():
            if email in line and "/verify-email?token=" in line:
                link = next(x for x in json.loads(line)["links"] if "/verify-email?" in x)
                return urllib.parse.parse_qs(urllib.parse.urlparse(link).query)["token"][0]
        time.sleep(0.5)
    raise SystemExit(f"no verification email for {email} in the log of {CONTAINER}")


def account(name: str) -> tuple[str, str]:
    """A verified account: its email and an access token."""
    email = f"{name.lower()}@example.com"
    version = smoke.call("GET", f"{smoke.API}/auth/terms")["version"]
    body = {"email": email, "password": PASSWORD, "display_name": name, "terms_version": version}
    smoke.call("POST", f"{smoke.API}/auth/register", body)
    smoke.call("POST", f"{smoke.API}/auth/verify", {"token": verification_token(email)})
    tokens = smoke.call("POST", f"{smoke.API}/auth/login", {"email": email, "password": PASSWORD})
    return email, tokens["access_token"]


def publish(token: str, title: str, file: str) -> None:
    draft = smoke.call("POST", f"{smoke.API}/tracks", {"title": title, "content_type": "audio/ogg"}, token)
    url = f"{smoke.API}/tracks/{draft['track']['id']}"
    smoke.put_original(draft["upload"], (ROOT / "backend/tests/fixtures/cc0" / file).read_bytes())
    smoke.call("POST", f"{url}/complete", None, token)
    while smoke.call("GET", url, None, token)["analysis_status"] == "pending":
        time.sleep(1)
    smoke.call("POST", f"{url}/publish", None, token)


run = format(int(time.time()), "x")[-5:]
creator = f"Creator{run}"
_, creator_token = account(creator)
for title, file in TRACKS:
    publish(creator_token, f"{title} {run}", file)
listener, _ = account(f"Listener{run}")
print(f"-e RUN={run} -e CREATOR={creator} -e EMAIL={listener} -e PASSWORD={PASSWORD}")
