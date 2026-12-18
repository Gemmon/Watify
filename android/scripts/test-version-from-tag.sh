#!/usr/bin/env bash
# Tests for version-from-tag.sh (D-096). Run from android/: bash scripts/test-version-from-tag.sh
# (Git Bash on Windows works too). CI's android job runs it.
set -uo pipefail

script="$(cd "$(dirname "$0")" && pwd)/version-from-tag.sh"
pass=0
failures=0

# accepts <tag> <versionCode> <versionName>
accepts() {
  local out want
  want=$(printf 'version_code=%s\nversion_name=%s' "$2" "$3")
  if out=$(bash "$script" "$1" 2>&1) && [ "$out" = "$want" ]; then
    pass=$((pass + 1))
  else
    echo "FAIL: $1 should give $2 / $3, got: $out"
    failures=$((failures + 1))
  fi
}

# refuses <tag> <part of the message>
refuses() {
  local out
  if out=$(bash "$script" "$1" 2>&1); then
    echo "FAIL: \"$1\" should be refused, got: $out"
    failures=$((failures + 1))
  elif [[ $out != *"$2"* ]]; then
    echo "FAIL: \"$1\" refused without \"$2\": $out"
    failures=$((failures + 1))
  else
    pass=$((pass + 1))
  fi
}

accepts android-v1.2.3 10203 1.2.3
accepts android-v1.0.0 10000 1.0.0
accepts android-v0.1.0 100 0.1.0
accepts android-v0.0.2 2 0.0.2
accepts android-v2.99.99 29999 2.99.99
accepts android-v10.0.1 100001 10.0.1
accepts android-v209999.99.99 2099999999 209999.99.99

refuses android-v1.100.0 "minor version 100 must be below 100"
refuses android-v1.0.100 "patch version 100 must be below 100"
refuses android-v0.0.0 "a release starts at 2"
refuses android-v0.0.1 "a release starts at 2"
accepts android-v210000.0.0 2100000000 210000.0.0
refuses android-v210000.0.1 "above Android's 2100000000"
refuses android-v1000000.0.0 "not a release tag"
refuses android-v1.2 "not a release tag"
refuses android-v1.2.3.4 "not a release tag"
refuses android-v1.02.3 "not a release tag"
refuses android-v01.2.3 "not a release tag"
refuses android-v1.2.3-beta "not a release tag"
refuses v1.2.3 "not a release tag"
refuses 1.2.3 "not a release tag"
refuses android-1.2.3 "not a release tag"
refuses refs/tags/android-v1.2.3 "not a release tag"
refuses " android-v1.2.3" "not a release tag"
refuses "android-v1.2.3 " "not a release tag"
refuses "$(printf 'android-v1.2.3\nandroid-v1.2.4')" "not a release tag"
refuses android-v1.-2.3 "not a release tag"
refuses android-v1.2.x "not a release tag"
refuses "" "not a release tag"

# No argument, or two.
if out=$(bash "$script" 2>&1) || [[ $out != *usage* ]]; then
  echo "FAIL: no argument should print the usage, got: $out"
  failures=$((failures + 1))
else
  pass=$((pass + 1))
fi
if out=$(bash "$script" android-v1.2.3 android-v1.2.4 2>&1) || [[ $out != *usage* ]]; then
  echo "FAIL: two arguments should print the usage, got: $out"
  failures=$((failures + 1))
else
  pass=$((pass + 1))
fi

echo "version-from-tag: $pass passed, $failures failed"
[ "$failures" -eq 0 ]
