#!/usr/bin/env bash
# The app's version from a release tag (D-096, docs/plan/next/android-website-distribution.md § 3).
# android-vX.Y.Z gives versionName X.Y.Z and versionCode X*10000 + Y*100 + Z, the same on every
# rebuild of the tag. Anything else is refused with a message on stderr and exit status 1.
#
#   bash scripts/version-from-tag.sh android-v1.2.3
#   version_code=10203
#   version_name=1.2.3
#
# The two lines fit "$GITHUB_OUTPUT" and `eval`; Gradle takes them as
# -Pwatify.versionCode=<version_code> -Pwatify.versionName=<version_name>.
set -euo pipefail

fail() {
  echo "version-from-tag: $1" >&2
  exit 1
}

[ $# -eq 1 ] || fail "usage: version-from-tag.sh android-vX.Y.Z"
tag=$1

# Numbers without leading zeros (android-v1.02.3 would read as 1.2.3 and repeat its code).
# At most 6 digits for X keeps the code below Android's limit of 2100000000.
number='(0|[1-9][0-9]*)'
if ! [[ $tag =~ ^android-v(0|[1-9][0-9]{0,5})\.$number\.$number$ ]]; then
  fail "\"$tag\" is not a release tag: expected android-vX.Y.Z with whole numbers, no leading zeros."
fi
major=${BASH_REMATCH[1]}
minor=${BASH_REMATCH[2]}
patch=${BASH_REMATCH[3]}

# Y and Z each have two decimal places in the code: 100 would collide with the next X or Y.
[ "${#minor}" -le 2 ] || fail "\"$tag\": the minor version $minor must be below 100."
[ "${#patch}" -le 2 ] || fail "\"$tag\": the patch version $patch must be below 100."

code=$((major * 10000 + minor * 100 + patch))
# Local and debug builds are versionCode 1 (app/build.gradle.kts), older than every release.
[ "$code" -ge 2 ] || fail "\"$tag\" gives versionCode $code; a release starts at 2, above local builds."
[ "$code" -le 2100000000 ] || fail "\"$tag\" gives versionCode $code, above Android's 2100000000."

echo "version_code=$code"
echo "version_name=$major.$minor.$patch"
