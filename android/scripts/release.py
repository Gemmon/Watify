#!/usr/bin/env python3
"""Checks and the version manifest of an Android release (D-096).

Called by .github/workflows/android-release.yml; tested by scripts/test_release.py (CI's
android job runs it). Python 3.10 or newer, standard library only. Every check prints one
line naming what is wrong on stderr and exits with status 1; nothing here reads a secret.

    python3 scripts/release.py ci-gate --check-runs check-runs.json
    python3 scripts/release.py notes --raw tag-message.txt --out notes.txt
    python3 scripts/release.py fingerprint --apksigner apksigner.txt --expected release-cert.sha256
    python3 scripts/release.py badging --aapt2 badging.txt --version-code 10203 \\
        --version-name 1.2.3 --gradle app/build.gradle.kts
    python3 scripts/release.py newer --current latest.json --version-code 10203
    python3 scripts/release.py manifest --apk app-release.apk --version-code 10203 \\
        --version-name 1.2.3 --min-sdk 26 --fingerprint AA:BB:... --commit <sha> \\
        --notes notes.txt --out latest.json

The manifest is `app/android/latest.json` as backend/src/watify/app_release.py reads it
(`Manifest`); the workflow checks it with that model before it uploads anything.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

APP_PREFIX = "app/android/"
NOTES_MAX = 500
PACKAGE = "app.watify"
# The tag message as GitHub gives it may end with the tag's signature; it is not a note.
_SIGNATURE = re.compile(r"^-----BEGIN (PGP|SSH) SIGNATURE-----$", re.MULTILINE)
# Not anchored and case-insensitive: build-tools 37 on the runner printed no line the old
# `^Signer...$` pattern matched (android-v1.0.0, run 50389526373), while 36 locally did.
# "certificate SHA-256" leaves out the "public key SHA-256" lines.
_SIGNER_DIGEST = re.compile(r"certificate SHA-256 digest:\s*([0-9A-Fa-f:]{64,95})\b", re.IGNORECASE)
_VERIFIED_V2_V3 = re.compile(r"Verified using v(2|3)(?:\.\d)? scheme[^\n]*:\s*true", re.IGNORECASE)


class ReleaseError(Exception):
    """A check failed; the message says which and why, without any secret."""


def apk_key(version_code: int, version_name: str) -> str:
    """The same key as `watify.app_release.apk_key`."""
    return f"{APP_PREFIX}{version_code}/watify-{version_name}.apk"


def normalise_fingerprint(text: str) -> str:
    """`AA:BB:...` (uppercase, colons) from any case, with or without colons."""
    hex_digits = re.sub(r"[\s:]", "", text).lower()
    if not re.fullmatch(r"[0-9a-f]{64}", hex_digits):
        raise ReleaseError(f"not a SHA-256 fingerprint: {text.strip()[:120]!r}")
    return ":".join(hex_digits[i : i + 2] for i in range(0, 64, 2)).upper()


def check_ci_gate(check_runs_text: str) -> str:
    """The newest `ci-gate` of GitHub Actions for the commit passed (GET .../check-runs)."""
    try:
        runs = json.loads(check_runs_text)["check_runs"]
    except (ValueError, KeyError, TypeError):
        raise ReleaseError("could not read the commit's check runs") from None
    gates = [
        run
        for run in runs
        if isinstance(run, dict)
        and run.get("name") == "ci-gate"
        and (run.get("app") or {}).get("slug") == "github-actions"
    ]
    if not gates:
        raise ReleaseError(
            "no ci-gate for this commit: CI has not run on it (push it to main and wait for CI)"
        )
    newest = max(gates, key=lambda run: run.get("started_at") or "")
    url = newest.get("html_url") or "no link"
    if newest.get("status") != "completed":
        raise ReleaseError(
            f"ci-gate is still running for this commit ({url}); when it is green, "
            "re-run this workflow (Actions, Android release, Re-run all jobs)"
        )
    if newest.get("conclusion") != "success":
        raise ReleaseError(f"the newest ci-gate for this commit is {newest.get('conclusion')} ({url})")
    return f"ci-gate passed for this commit: {url}"


def clean_notes(raw: str) -> str:
    """The release notes from an annotated tag's message: no signature, at most 500 characters."""
    text = raw.replace("\r\n", "\n").replace("\r", "\n")
    match = _SIGNATURE.search(text)
    if match:
        text = text[: match.start()]
    text = "\n".join(line.rstrip() for line in text.split("\n")).strip()
    if len(text) > NOTES_MAX:
        raise ReleaseError(
            f"the tag message is {len(text)} characters; release notes are at most {NOTES_MAX}"
        )
    return text


def signer_fingerprint(apksigner_output: str, expected_file_text: str) -> str:
    """The one signer's fingerprint from `apksigner verify --verbose --print-certs`, if it is ours."""
    digests = {normalise_fingerprint(d) for d in _SIGNER_DIGEST.findall(apksigner_output)}
    if not digests:
        raise ReleaseError("apksigner printed no signer certificate: the APK is not signed")
    if len(digests) != 1:
        raise ReleaseError(f"the APK has {len(digests)} different signer certificates; expected one")
    if not _VERIFIED_V2_V3.search(apksigner_output):
        raise ReleaseError("apksigner did not verify the APK with signature scheme v2 or v3")
    lines = [line for line in expected_file_text.splitlines() if line.strip()]
    if len(lines) != 1:
        raise ReleaseError("android/release-cert.sha256 must hold exactly one fingerprint line")
    expected = normalise_fingerprint(lines[0])
    (actual,) = digests
    if actual != expected:
        raise ReleaseError(
            f"the APK is signed by {actual}, not by the release key {expected} "
            "(android/release-cert.sha256): wrong keystore in ANDROID_RELEASE_KEYSTORE_BASE64?"
        )
    return actual


def gradle_min_sdk(gradle_text: str) -> int:
    found = re.findall(r"^\s*minSdk\s*=\s*(\d+)\s*$", gradle_text, re.MULTILINE)
    if len(set(found)) != 1:
        raise ReleaseError("could not read one minSdk from app/build.gradle.kts")
    return int(found[0])


def check_badging(aapt2_output: str, version_code: int, version_name: str, min_sdk: int) -> int:
    """Checks `aapt2 dump badging`; returns the APK's minSdk."""
    package = re.search(r"^package: (.*)$", aapt2_output, re.MULTILINE)
    if not package:
        raise ReleaseError("aapt2 printed no package line")
    fields = dict(re.findall(r"(\w+)='([^']*)'", package.group(1)))
    wanted = {"name": PACKAGE, "versionCode": str(version_code), "versionName": version_name}
    for name, value in wanted.items():
        if fields.get(name) != value:
            raise ReleaseError(f"the APK's {name} is {fields.get(name)!r}, expected {value!r}")
    # aapt2 prints the minimum as sdkVersion; minSdkVersion is accepted as well.
    sdk = re.search(r"^(?:sdkVersion|minSdkVersion):'(\d+)'$", aapt2_output, re.MULTILINE)
    if not sdk:
        raise ReleaseError("aapt2 printed no sdkVersion (minSdk) line")
    if int(sdk.group(1)) != min_sdk:
        raise ReleaseError(f"the APK's minSdk is {sdk.group(1)}, expected {min_sdk}")
    return min_sdk


def check_newer(current_text: str | None, version_code: int) -> str:
    """Refuses a version_code that is not above the published one; None = nothing published."""
    if current_text is None:
        return f"No app/android/latest.json yet: {version_code} is the first release."
    try:
        current = json.loads(current_text)["version_code"]
    except (ValueError, KeyError, TypeError):
        raise ReleaseError(
            "app/android/latest.json exists but has no readable version_code; "
            "see docs/operations/android-release.md"
        ) from None
    if not isinstance(current, int) or isinstance(current, bool):
        raise ReleaseError("app/android/latest.json has a version_code that is not a whole number")
    if version_code <= current:
        raise ReleaseError(
            f"versionCode {version_code} is not above the published {current}: "
            "a release only moves forward (tag a higher version)"
        )
    return f"Published is {current}; {version_code} is newer."


def build_manifest(
    *,
    apk: bytes,
    version_code: int,
    version_name: str,
    min_sdk: int,
    fingerprint: str,
    commit: str,
    notes: str,
    released_at: datetime,
) -> dict[str, object]:
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ReleaseError(f"not a commit SHA: {commit!r}")
    if released_at.tzinfo is None:
        raise ReleaseError("released_at needs a time zone")
    return {
        "version_code": version_code,
        "version_name": version_name,
        "min_sdk": min_sdk,
        "size_bytes": len(apk),
        "sha256": hashlib.sha256(apk).hexdigest(),
        "signing_cert_sha256": normalise_fingerprint(fingerprint),
        "apk_key": apk_key(version_code, version_name),
        "released_at": released_at.astimezone(timezone.utc)
        .replace(microsecond=0)
        .strftime("%Y-%m-%dT%H:%M:%SZ"),
        "commit": commit,
        "notes": clean_notes(notes),
    }


def _read(path: str) -> str:
    return Path(path).read_text(encoding="utf-8")


def _write(path: str, text: str) -> None:
    # UTF-8 and LF on every system, so a test on Windows writes what the runner writes.
    with open(path, "w", encoding="utf-8", newline="\n") as file:
        file.write(text)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="release.py", description=__doc__.split("\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)

    gate = commands.add_parser("ci-gate", help="the newest ci-gate of the commit passed")
    gate.add_argument("--check-runs", required=True)

    notes = commands.add_parser("notes", help="release notes from the tag message")
    notes.add_argument("--raw", required=True)
    notes.add_argument("--out", required=True)

    fingerprint = commands.add_parser("fingerprint", help="the signer is the release key")
    fingerprint.add_argument("--apksigner", required=True)
    fingerprint.add_argument("--expected", required=True)

    badging = commands.add_parser("badging", help="package, version and minSdk of the APK")
    badging.add_argument("--aapt2", required=True)
    badging.add_argument("--version-code", type=int, required=True)
    badging.add_argument("--version-name", required=True)
    badging.add_argument("--gradle", required=True)

    newer = commands.add_parser("newer", help="the version is above the published one")
    newer.add_argument("--current", help="the published latest.json; leave out when there is none")
    newer.add_argument("--version-code", type=int, required=True)

    manifest = commands.add_parser("manifest", help="print app/android/latest.json")
    manifest.add_argument("--apk", required=True)
    manifest.add_argument("--version-code", type=int, required=True)
    manifest.add_argument("--version-name", required=True)
    manifest.add_argument("--min-sdk", type=int, required=True)
    manifest.add_argument("--fingerprint", required=True)
    manifest.add_argument("--commit", required=True)
    manifest.add_argument("--notes", required=True, help="a file with the cleaned notes")
    manifest.add_argument("--released-at", help="ISO-8601 with a zone; default now")
    manifest.add_argument("--out", required=True)

    args = parser.parse_args(argv)
    try:
        if args.command == "ci-gate":
            print(check_ci_gate(_read(args.check_runs)))
        elif args.command == "notes":
            _write(args.out, clean_notes(_read(args.raw)))
        elif args.command == "fingerprint":
            print(signer_fingerprint(_read(args.apksigner), _read(args.expected)))
        elif args.command == "badging":
            min_sdk = gradle_min_sdk(_read(args.gradle))
            check_badging(_read(args.aapt2), args.version_code, args.version_name, min_sdk)
            print(f"min_sdk={min_sdk}")
        elif args.command == "newer":
            current = _read(args.current) if args.current else None
            print(check_newer(current, args.version_code))
        else:
            released_at = (
                datetime.fromisoformat(args.released_at.replace("Z", "+00:00"))
                if args.released_at
                else datetime.now(timezone.utc)
            )
            document = build_manifest(
                apk=Path(args.apk).read_bytes(),
                version_code=args.version_code,
                version_name=args.version_name,
                min_sdk=args.min_sdk,
                fingerprint=args.fingerprint,
                commit=args.commit,
                notes=_read(args.notes),
                released_at=released_at,
            )
            _write(args.out, json.dumps(document, indent=2, ensure_ascii=False) + "\n")
    except ReleaseError as error:
        print(f"release: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
