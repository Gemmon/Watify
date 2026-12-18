#!/usr/bin/env python3
"""Tests for release.py (D-096). Run from android/: python3 scripts/test_release.py
(on Windows: python scripts/test_release.py). CI's android job runs it. Standard library only;
the inputs are made-up tool outputs, no keystore and no APK."""

from __future__ import annotations

import hashlib
import json
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import release  # noqa: E402

HERE = Path(__file__).resolve().parent
OURS = "6C:60:F5:C2:74:00:B1:8C:67:E2:99:28:31:BE:C0:05:47:79:FA:FE:16:C5:1B:CB:31:EC:38:0A:47:BD:BD:6F"
OURS_PLAIN = OURS.replace(":", "").lower()
OTHER_PLAIN = "ab" * 32
COMMIT = "0123456789abcdef0123456789abcdef01234567"


def apksigner(*digests: str, v2: bool = True, v3: bool = True) -> str:
    """Output shaped like `apksigner verify --verbose --print-certs`."""
    lines = [
        "Verifies",
        "Verified using v1 scheme (JAR signing): false",
        f"Verified using v2 scheme (APK Signature Scheme v2): {str(v2).lower()}",
        f"Verified using v3 scheme (APK Signature Scheme v3): {str(v3).lower()}",
        "Verified using v3.1 scheme (APK Signature Scheme v3.1): false",
        "Verified using v4 scheme (APK Signature Scheme v4): false",
        f"Number of signers: {len(digests)}",
    ]
    for number, digest in enumerate(digests, start=1):
        lines += [
            f"Signer #{number} certificate DN: CN=Watify",
            f"Signer #{number} certificate SHA-256 digest: {digest}",
            f"Signer #{number} certificate SHA-1 digest: {'11' * 20}",
            f"Signer #{number} key algorithm: RSA",
            f"Signer #{number} public key SHA-256 digest: {'22' * 32}",
        ]
    return "\n".join(lines) + "\n"


def badging(code: str = "10203", name: str = "1.2.3", package: str = "app.watify", sdk: str = "sdkVersion:'26'") -> str:
    return (
        f"package: name='{package}' versionCode='{code}' versionName='{name}' "
        "platformBuildVersionName='17' platformBuildVersionCode='37' compileSdkVersion='37'\n"
        f"{sdk}\n"
        "targetSdkVersion:'37'\n"
        "uses-permission: name='android.permission.INTERNET'\n"
        "application-label:'Watify'\n"
    )


class Fingerprint(unittest.TestCase):
    def test_normalises_case_and_colons(self) -> None:
        self.assertEqual(release.normalise_fingerprint(OURS_PLAIN), OURS)
        self.assertEqual(release.normalise_fingerprint(OURS.lower()), OURS)
        self.assertEqual(release.normalise_fingerprint(f"  {OURS}\r\n"), OURS)

    def test_refuses_what_is_not_sha256(self) -> None:
        for text in ["", OURS_PLAIN[:-2], OURS_PLAIN + "00", "zz" * 32, "SHA256: " + OURS]:
            with self.assertRaises(release.ReleaseError, msg=text):
                release.normalise_fingerprint(text)

    def test_our_key_passes_whatever_the_committed_format(self) -> None:
        for committed in [OURS + "\n", OURS.lower(), OURS_PLAIN + "\n", "\n" + OURS + "\n\n"]:
            self.assertEqual(release.signer_fingerprint(apksigner(OURS_PLAIN), committed), OURS)

    def test_other_output_layouts_still_give_the_signer(self) -> None:
        # android-v1.0.0 stopped here on the runner's build-tools 37: indented lines, CRLF,
        # warnings first and a v3.1 line must not hide the signer.
        layouts = [
            "\n".join("    " + line for line in apksigner(OURS_PLAIN).splitlines()),
            apksigner(OURS_PLAIN).replace("\n", "\r\n"),
            "WARNING: META-INF/x.kotlin_module not protected by signature.\n" + apksigner(OURS_PLAIN),
            apksigner(OURS_PLAIN).replace("v2 scheme (APK Signature Scheme v2): true", "v2 scheme (APK Signature Scheme v2): false")
            + "Verified using v3.1 scheme (APK Signature Scheme v3.1): true\n",
        ]
        for text in layouts:
            self.assertEqual(release.signer_fingerprint(text, OURS), OURS, msg=text[:60])

    def test_a_public_key_digest_is_not_the_certificate(self) -> None:
        text = apksigner(OURS_PLAIN).replace("certificate SHA-256 digest", "public key SHA-256 digest")
        with self.assertRaises(release.ReleaseError):
            release.signer_fingerprint(text, OURS)

    def test_the_committed_file_is_read_as_is(self) -> None:
        committed = (HERE.parent / "release-cert.sha256").read_text(encoding="utf-8")
        self.assertEqual(release.normalise_fingerprint(committed), OURS)

    def test_another_key_fails_and_names_both(self) -> None:
        with self.assertRaises(release.ReleaseError) as caught:
            release.signer_fingerprint(apksigner(OTHER_PLAIN), OURS)
        self.assertIn("AB:AB", str(caught.exception))
        self.assertIn(OURS, str(caught.exception))

    def test_unsigned_fails(self) -> None:
        with self.assertRaisesRegex(release.ReleaseError, "not signed"):
            release.signer_fingerprint(apksigner(), OURS)
        with self.assertRaisesRegex(release.ReleaseError, "not signed"):
            release.signer_fingerprint("DOES NOT VERIFY\nERROR: Missing META-INF/MANIFEST.MF\n", OURS)

    def test_two_signers_fail(self) -> None:
        with self.assertRaisesRegex(release.ReleaseError, "2 different signer"):
            release.signer_fingerprint(apksigner(OURS_PLAIN, OTHER_PLAIN), OURS)

    def test_the_same_signer_twice_is_one(self) -> None:
        text = apksigner(OURS_PLAIN) + f"Signer (minSdkVersion=33) certificate SHA-256 digest: {OURS_PLAIN}\n"
        self.assertEqual(release.signer_fingerprint(text, OURS), OURS)

    def test_no_v2_or_v3_fails(self) -> None:
        with self.assertRaisesRegex(release.ReleaseError, "v2 or v3"):
            release.signer_fingerprint(apksigner(OURS_PLAIN, v2=False, v3=False), OURS)
        self.assertEqual(release.signer_fingerprint(apksigner(OURS_PLAIN, v2=False), OURS), OURS)

    def test_the_committed_file_must_hold_one_line(self) -> None:
        for committed in ["", "\n", OURS + "\n" + OURS + "\n"]:
            with self.assertRaisesRegex(release.ReleaseError, "exactly one"):
                release.signer_fingerprint(apksigner(OURS_PLAIN), committed)


class Badging(unittest.TestCase):
    def test_gradle_min_sdk_from_the_real_build_file(self) -> None:
        text = (HERE.parent / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertEqual(release.gradle_min_sdk(text), 26)

    def test_gradle_min_sdk_must_be_one(self) -> None:
        for text in ["", "minSdk = 26\nminSdk = 28\n", "minSdk = libs.versions.min\n"]:
            with self.assertRaises(release.ReleaseError, msg=text):
                release.gradle_min_sdk(text)

    def test_matching_badging_passes(self) -> None:
        self.assertEqual(release.check_badging(badging(), 10203, "1.2.3", 26), 26)
        self.assertEqual(release.check_badging(badging(sdk="minSdkVersion:'26'"), 10203, "1.2.3", 26), 26)

    def test_each_difference_fails(self) -> None:
        cases = {
            "versionCode": badging(code="1"),
            "versionName": badging(name="1.0"),
            "name": badging(package="app.watify.debug"),
            "minSdk is 21": badging(sdk="sdkVersion:'21'"),
            "no sdkVersion": badging(sdk="targetSdkVersion:'37'"),
        }
        for message, text in cases.items():
            with self.assertRaisesRegex(release.ReleaseError, message):
                release.check_badging(text, 10203, "1.2.3", 26)
        with self.assertRaisesRegex(release.ReleaseError, "no package line"):
            release.check_badging("", 10203, "1.2.3", 26)


def check_run(started: str, status: str = "completed", conclusion: str | None = "success", **other: object) -> dict[str, object]:
    run: dict[str, object] = {
        "name": "ci-gate",
        "status": status,
        "conclusion": conclusion,
        "started_at": started,
        "html_url": f"https://github.com/o/r/actions/runs/1/job/{started[-3:-1]}",
        "app": {"slug": "github-actions"},
    }
    run.update(other)
    return run


def check_runs(*runs: dict[str, object]) -> str:
    return json.dumps({"total_count": len(runs), "check_runs": list(runs)})


class CiGate(unittest.TestCase):
    def test_a_green_gate_passes(self) -> None:
        self.assertIn("passed", release.check_ci_gate(check_runs(check_run("2026-12-18T10:00:00Z"))))

    def test_the_newest_counts(self) -> None:
        older_red = check_run("2026-12-18T09:00:00Z", conclusion="failure")
        newer_green = check_run("2026-12-18T10:00:00Z")
        self.assertIn("passed", release.check_ci_gate(check_runs(newer_green, older_red)))
        newer_red = check_run("2026-12-18T11:00:00Z", conclusion="failure")
        with self.assertRaisesRegex(release.ReleaseError, "is failure"):
            release.check_ci_gate(check_runs(newer_green, newer_red))

    def test_a_running_gate_asks_for_a_rerun(self) -> None:
        running = check_run("2026-12-18T11:00:00Z", status="in_progress", conclusion=None)
        with self.assertRaisesRegex(release.ReleaseError, "still running.*Re-run"):
            release.check_ci_gate(check_runs(check_run("2026-12-18T10:00:00Z"), running))

    def test_no_gate_fails(self) -> None:
        for text in [
            check_runs(),
            check_runs(check_run("2026-12-18T10:00:00Z", name="android")),
            check_runs(check_run("2026-12-18T10:00:00Z", app={"slug": "someone-else"})),
            check_runs(check_run("2026-12-18T10:00:00Z", app=None)),
        ]:
            with self.assertRaisesRegex(release.ReleaseError, "no ci-gate"):
                release.check_ci_gate(text)

    def test_skipped_or_cancelled_is_not_green(self) -> None:
        for conclusion in ["skipped", "cancelled", "neutral", "timed_out", None]:
            with self.assertRaises(release.ReleaseError, msg=conclusion):
                release.check_ci_gate(check_runs(check_run("2026-12-18T10:00:00Z", conclusion=conclusion)))

    def test_an_unreadable_answer_fails(self) -> None:
        for text in ["", "{", "[]", '{"message": "Not Found"}']:
            with self.assertRaisesRegex(release.ReleaseError, "could not read"):
                release.check_ci_gate(text)


class Newer(unittest.TestCase):
    def test_nothing_published_is_fine(self) -> None:
        self.assertIn("first release", release.check_newer(None, 10000))

    def test_only_a_higher_code_passes(self) -> None:
        current = json.dumps({"version_code": 10000, "version_name": "1.0.0"})
        self.assertIn("newer", release.check_newer(current, 10001))
        for code in [10000, 9999, 2]:
            with self.assertRaisesRegex(release.ReleaseError, "not above the published 10000"):
                release.check_newer(current, code)

    def test_an_unreadable_manifest_stops_the_release(self) -> None:
        for text in ["", "{", "[]", "{}", '{"version_code": "10000"}', '{"version_code": true}', '{"version_code": 1.5}']:
            with self.assertRaises(release.ReleaseError, msg=text):
                release.check_newer(text, 20000)


class Notes(unittest.TestCase):
    def test_cleans_line_ends_and_spaces(self) -> None:
        self.assertEqual(release.clean_notes("  \r\nFaster start.  \r\nFixes.\r\n\r\n"), "Faster start.\nFixes.")

    def test_drops_a_signature(self) -> None:
        raw = "First release.\n-----BEGIN PGP SIGNATURE-----\n\nabc\n-----END PGP SIGNATURE-----\n"
        self.assertEqual(release.clean_notes(raw), "First release.")
        raw = "Hi.\n\n-----BEGIN SSH SIGNATURE-----\nabc\n-----END SSH SIGNATURE-----\n"
        self.assertEqual(release.clean_notes(raw), "Hi.")

    def test_500_characters_at_most(self) -> None:
        self.assertEqual(len(release.clean_notes("é" * 500)), 500)
        with self.assertRaisesRegex(release.ReleaseError, "501 characters"):
            release.clean_notes("é" * 501)

    def test_empty_is_allowed(self) -> None:
        self.assertEqual(release.clean_notes(""), "")


class Manifest(unittest.TestCase):
    released = datetime(2026, 12, 18, 10, 30, 5, 123456, tzinfo=timezone(timedelta(hours=1)))

    def build(self, **changes: object) -> dict[str, object]:
        values: dict[str, object] = {
            "apk": b"not really an apk",
            "version_code": 10000,
            "version_name": "1.0.0",
            "min_sdk": 26,
            "fingerprint": OURS_PLAIN,
            "commit": COMMIT,
            "notes": "First release.\n",
            "released_at": self.released,
        }
        values.update(changes)
        return release.build_manifest(**values)  # type: ignore[arg-type]

    def test_every_field_as_the_api_reads_it(self) -> None:
        self.assertEqual(
            self.build(),
            {
                "version_code": 10000,
                "version_name": "1.0.0",
                "min_sdk": 26,
                "size_bytes": 17,
                "sha256": hashlib.sha256(b"not really an apk").hexdigest(),
                "signing_cert_sha256": OURS,
                "apk_key": "app/android/10000/watify-1.0.0.apk",
                "released_at": "2026-12-18T09:30:05Z",
                "commit": COMMIT,
                "notes": "First release.",
            },
        )

    def test_refuses_a_bad_commit_or_a_naive_time(self) -> None:
        with self.assertRaisesRegex(release.ReleaseError, "commit"):
            self.build(commit="main")
        with self.assertRaisesRegex(release.ReleaseError, "zone"):
            self.build(released_at=datetime(2026, 12, 18))

    def test_the_command_line_writes_utf8_json_with_lf(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / "app.apk").write_bytes(b"\x00apk")
            (folder / "raw.txt").write_bytes("Première version.\r\n".encode())
            notes, out = folder / "notes.txt", folder / "latest.json"
            self.assertEqual(release.main(["notes", "--raw", str(folder / "raw.txt"), "--out", str(notes)]), 0)
            args = [
                "manifest", "--apk", str(folder / "app.apk"), "--version-code", "10203",
                "--version-name", "1.2.3", "--min-sdk", "26", "--fingerprint", OURS,
                "--commit", COMMIT, "--notes", str(notes), "--released-at", "2026-12-18T10:00:00Z",
                "--out", str(out),
            ]  # fmt: skip
            self.assertEqual(release.main(args), 0)
            raw = out.read_bytes()
            self.assertNotIn(b"\r", raw)
            document = json.loads(raw.decode("utf-8"))
            self.assertEqual(document["notes"], "Première version.")
            self.assertEqual(document["released_at"], "2026-12-18T10:00:00Z")
            self.assertEqual(document["apk_key"], "app/android/10203/watify-1.2.3.apk")
            self.assertEqual(document["size_bytes"], 4)

    def test_a_failed_check_exits_1(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            current = Path(tmp) / "latest.json"
            current.write_text('{"version_code": 10203}', encoding="utf-8")
            self.assertEqual(release.main(["newer", "--current", str(current), "--version-code", "10203"]), 1)
            self.assertEqual(release.main(["newer", "--version-code", "10203"]), 0)


if __name__ == "__main__":
    unittest.main(verbosity=1)
