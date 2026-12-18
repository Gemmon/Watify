#!/usr/bin/env bash
# Tests for ci-decide.sh and deploy-decide.sh (D-079). Builds a throwaway git repository,
# puts a fake `gh` first on PATH that prints canned answers, and checks each decision.
# Run: bash .github/scripts/test-decide.sh  (Git Bash on Windows works too)
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# A fake gh: the weekly lookup prints $FAKE_WEEKLY, the main-runs lookup $FAKE_RUNS.
mkdir -p "$work/bin"
cat > "$work/bin/gh" <<'EOF'
#!/usr/bin/env bash
[ "${FAKE_GH_FAIL:-false}" = false ] || exit 1
case "$*" in
  *event=schedule*) printf '%s\n' "${FAKE_WEEKLY:-}" ;;
  *head_sha=*) printf '%s\n' "${FAKE_VERIFIED_RUN:-}" ;;
  */jobs?*) printf '%s\n' "${FAKE_VERIFIED_JOBS:-}" ;;
  *branch=main*) printf '%s\n' ${FAKE_RUNS:-} ;;
  *) exit 1 ;;
esac
EOF
export REAL_GIT
REAL_GIT=$(command -v git)
cat > "$work/bin/git" <<'EOF'
#!/usr/bin/env bash
if [ "$1" = diff ] && [ "${FAKE_DIFF_FAIL:-false}" = true ]; then exit 128; fi
exec "$REAL_GIT" "$@"
EOF
chmod +x "$work/bin/gh" "$work/bin/git"
export PATH="$work/bin:$PATH"

repo=$work/repo
git init -q -b main "$repo"
cd "$repo"
git config user.email test@example.invalid
git config user.name test
git config commit.gpgsign false
git config core.autocrlf false

commit() { # commit <path> <message>
  mkdir -p "$(dirname "$1")"
  echo "$RANDOM $2" >> "$1"
  git add "$1"
  git commit -q -m "$2"
  git rev-parse HEAD
}

c1=$(commit backend/src/watify/app.py "c1 backend")
commit web/src/app.ts "c1 web" > /dev/null
c1=$(git rev-parse HEAD)
git update-ref refs/remotes/origin/main "$c1"

failures=0
pass=0
# check <name> <output> <key=value>...
check() {
  local name=$1 out=$2; shift 2
  local want got key
  if grep -q '^exit=' <<< "$out"; then
    echo "FAIL $name: decision script returned $(grep '^exit=' <<< "$out")"
    failures=$((failures + 1))
  fi
  for want in "$@"; do
    key=${want%%=*}
    got=$(grep -m1 "^$key=" <<< "$out" || true)
    if [ "$got" != "$want" ]; then
      echo "FAIL $name: want $want, got ${got:-<none>}"
      failures=$((failures + 1))
    else
      pass=$((pass + 1))
    fi
  done
}

ci() { # ci <event> <ref> [VAR=value...]
  local event=$1 ref=$2; shift 2
  env EVENT="$event" REF="$ref" REPO=o/r RUN_ID=1 "$@" bash "$here/ci-decide.sh" 2>/dev/null || echo "exit=$?"
}

# --- ci-decide.sh ---

# Branch, web only.
git switch -q -c feat/web
commit web/src/page.ts "web change" > /dev/null
out=$(ci push refs/heads/feat/web)
check "branch web-only" "$out" mode=changed web=true web-e2e=true backend=false benchmarks=false \
  images=false android=false gitleaks=true semgrep=true trivy=false decide-tests=false

# Branch, release certificate: the web job checks assetlinks.json against it.
git switch -q main
git switch -q -c cert/x
commit android/release-cert.sha256 "cert change" > /dev/null
out=$(ci push refs/heads/cert/x)
check "branch release cert" "$out" web=true web-e2e=true backend=false images=false

# Branch, docs only.
git switch -q main
git switch -q -c docs/x
commit docs/notes.md "docs change" > /dev/null
out=$(ci push refs/heads/docs/x)
check "branch docs-only" "$out" web=false web-e2e=false backend=false semgrep=false trivy=false gitleaks=true

# Branch, lockfile: Trivy and the images.
git switch -q main
git switch -q -c deps/x
commit backend/uv.lock "lock change" > /dev/null
out=$(ci push refs/heads/deps/x)
check "branch lockfile" "$out" backend=true trivy=true images=true semgrep=false web=false

# The shared seed fixture selects the benchmarks as well as other backend checks.
git switch -q main
git switch -q -c bench/fixture
commit backend/tests/integration/conftest.py "catalogue fixture change" > /dev/null
out=$(ci push refs/heads/bench/fixture)
check "branch benchmark fixture" "$out" benchmarks=true backend=true images=false

# Branch, the decision script: its tests run, nothing else.
git switch -q main
git switch -q -c ci/x
commit .github/scripts/ci-decide.sh "script change" > /dev/null
out=$(ci push refs/heads/ci/x)
check "branch decide script" "$out" decide-tests=true backend=false web=false

# Branch, the workflow: every part.
git switch -q main
git switch -q -c ci/y
commit .github/workflows/ci.yml "workflow change" > /dev/null
out=$(ci push refs/heads/ci/y)
check "branch ci.yml" "$out" backend=true benchmarks=true web=true web-e2e=true images=true \
  android=true semgrep=true trivy=true decide-tests=true

# main: green c1, backend change c2 green, docs c3: backend does not run.
git switch -q main
c2=$(commit backend/src/watify/x.py "c2 backend")
c3=$(commit docs/readme.md "c3 docs")
out=$(ci push refs/heads/main SHA="$c3" FAKE_RUNS="$c2 $c1")
check "main docs after green backend" "$out" mode=changed base="$c2" backend=false web=false web-e2e=false

# main: the backend commit c2 failed (not among the green runs): backend runs again.
out=$(ci push refs/heads/main SHA="$c3" FAKE_RUNS="$c1")
check "main docs after failed backend" "$out" mode=changed base="$c1" backend=true web-e2e=true web=false

# main: a benchmark path changed since the last green commit.
c4=$(commit backend/src/watify/recs/taste.py "c4 recs")
out=$(ci push refs/heads/main SHA="$c4" FAKE_RUNS="$c3 $c2 $c1")
check "main recs change" "$out" base="$c3" backend=true benchmarks=true images=false

# main: no green commit that is an ancestor (force push, or none known): everything.
out=$(ci push refs/heads/main SHA="$c4" FAKE_RUNS="0123456789012345678901234567890123456789")
check "main unknown base" "$out" mode=full backend=true web=true images=true android=true trivy=true
out=$(ci push refs/heads/main SHA="$c4" FAKE_RUNS="")
check "main no green runs" "$out" mode=full backend=true

# main: a verified merge passed the backend in the branch run.
out=$(ci push refs/heads/main SHA="$c4" FAKE_RUNS="$c3" PASSED_BACKEND=true PASSED_BENCHMARKS=true PASSED_WEB_E2E=true PASSED_SEMGREP=true PASSED_GITLEAKS=true)
check "main verified merge" "$out" backend=false benchmarks=false web-e2e=false semgrep=false gitleaks=true

out=$(ci push refs/heads/main SHA="$c4" FAKE_RUNS="$c3" FORCED=true PASSED_BACKEND=true PASSED_WEB_E2E=true)
check "force push with a known green ancestor" "$out" mode=full backend=true web=true web-e2e=true android=true
out=$(ci push refs/heads/main SHA="$c4" FAKE_RUNS="$c3" FAKE_DIFF_FAIL=true PASSED_BACKEND=true)
check "CI diff failed" "$out" mode=full backend=true web-e2e=true trivy=true
out=$(ci push refs/heads/main SHA="$c4" FAKE_GH_FAIL=true)
check "CI API failed" "$out" mode=full backend=true web=true

# Weekly: this HEAD already passed a weekly run: only the scans.
out=$(ci schedule refs/heads/main SHA="$c4" FAKE_WEEKLY="https://example.invalid/run/9")
check "weekly already green" "$out" mode=scans-only backend=false web=false web-e2e=false images=false \
  android=false benchmarks=false gitleaks=true semgrep=true trivy=true

# Weekly: not yet: everything.
out=$(ci schedule refs/heads/main SHA="$c4" FAKE_WEEKLY="")
check "weekly full" "$out" mode=full backend=true benchmarks=true web=true web-e2e=true images=true android=true trivy=true

# By hand: everything.
out=$(ci workflow_dispatch refs/heads/main SHA="$c4")
check "dispatch" "$out" mode=full backend=true android=true

# --- deploy-decide.sh ---

deploy() { # deploy <event> [VAR=value...]
  local event=$1; shift
  env EVENT="$event" "$@" bash "$here/deploy-decide.sh" || echo "exit=$?"
}

d1=$c4
d2=$(commit docs/more.md "d2 docs")
out=$(deploy workflow_run SHA="$d2" API_BASE="$d1" WORKER_BASE="$d1" WEB_BASE="$d1")
check "deploy docs-only" "$out" api=false worker=false web=false api-expected="$d1"

d3=$(commit web/src/view.ts "d3 web")
out=$(deploy workflow_run SHA="$d3" API_BASE="$d1" WORKER_BASE="$d1" WEB_BASE="$d1")
check "deploy web-only" "$out" api=false worker=false web=true api-expected="$d1"

d4=$(commit backend/src/watify/y.py "d4 backend")
out=$(deploy workflow_run SHA="$d4" API_BASE="$d1" WORKER_BASE="$d1" WEB_BASE="$d3")
check "deploy backend" "$out" api=true worker=true web=false api-expected="$d4"

d5=$(commit infra/fly.worker.toml "d5 worker config")
out=$(deploy workflow_run SHA="$d5" API_BASE="$d4" WORKER_BASE="$d4" WEB_BASE="$d4")
check "deploy worker config" "$out" api=false worker=true web=false api-expected="$d4"

out=$(deploy workflow_run SHA="$d5" API_BASE="" WORKER_BASE="$d5" WEB_BASE="$d5")
check "deploy unreadable api" "$out" api=true worker=false web=false api-expected="$d5"

out=$(deploy workflow_run SHA="$d5" API_BASE="0123456789012345678901234567890123456789" WORKER_BASE="$d5" WEB_BASE="$d5")
check "deploy unknown api commit" "$out" api=true api-expected="$d5"

d6=$(commit .github/workflows/deploy.yml "d6 deploy logic")
out=$(deploy workflow_run SHA="$d6" API_BASE="$d5" WORKER_BASE="$d5" WEB_BASE="$d5")
check "deploy logic changed" "$out" api=true worker=true web=true

out=$(deploy workflow_run SHA="$d6" API_BASE="$d6" WORKER_BASE="$d6" WEB_BASE="$d5")
check "deploy logic changed with mixed baselines" "$out" api=true worker=true web=true api-expected="$d6"

logic=$(commit .github/scripts/deploy-decide.sh "deploy script added")
git rm -q .github/scripts/deploy-decide.sh
git commit -qm "Remove deploy script"
out=$(deploy workflow_run SHA="$(git rev-parse HEAD)" API_BASE="$logic" WORKER_BASE="$d6" WEB_BASE="$d6")
check "deleted deploy script" "$out" api=true worker=true web=true

out=$(deploy workflow_dispatch SHA="$d6" API_BASE="$d6" WORKER_BASE="$d6" WEB_BASE="$d6")
check "deploy by hand" "$out" api=true worker=true web=true api-expected="$d6"

# A live commit newer than the one being deployed (an older SHA by hand is a dispatch).
git switch -q -c side "$d1"
side=$(commit web/src/side.ts "side")
out=$(deploy workflow_run SHA="$d6" API_BASE="$d6" WORKER_BASE="$d6" WEB_BASE="$side")
check "deploy web base not an ancestor" "$out" web=true api=false

# Treat both sides of renames as changed and keep unusual pathnames intact.
git switch -q -c rename "$c1"
mkdir -p docs
git mv backend/src/watify/app.py docs/renamed.py
git rm -q web/src/app.ts
commit $'web/src/line\nbreak.ts' "rename, delete and add a name with a newline" > /dev/null
out=$(ci push refs/heads/rename)
check "branch moved backend source to docs" "$out" mode=changed backend=true web=true web-e2e=true semgrep=true
out=$(deploy workflow_run SHA="$(git rev-parse HEAD)" API_BASE="$c1" WORKER_BASE="$c1" WEB_BASE="$c1")
check "deploy rename and delete" "$out" api=true worker=true web=true
git rm -q $'web/src/line\nbreak.ts'
git commit -qm "Remove the file with a newline"
out=$(ci push refs/heads/rename)
check "branch deleted web source" "$out" web=true web-e2e=true
out=$(deploy workflow_run SHA="$d6" API_BASE="$d6" WORKER_BASE="$d6" WEB_BASE="$d6" FAKE_DIFF_FAIL=true)
check "deploy diff failed" "$out" api=true worker=true web=true api-expected="$d6"
out=$(deploy workflow_run SHA="$d6" API_BASE=HEAD WORKER_BASE="$d6" WEB_BASE="$d6")
check "deploy refuses a symbolic baseline" "$out" api=true worker=false web=false

git switch -q -c unusual "$c1"
commit $'backend/src/watify/path\nwith space.py' "add an unusual backend path" > /dev/null
out=$(ci push refs/heads/unusual)
check "branch unusual pathname" "$out" backend=true semgrep=true web=false

# Two independent merges of the same parents have two merge bases.
tree=$(git rev-parse "$c1^{tree}")
left=$(git commit-tree "$tree" -p "$c1" -m left)
right=$(git commit-tree "$tree" -p "$c1" -m right)
left_merge=$(git commit-tree "$tree" -p "$left" -p "$right" -m "merge right into left")
right_merge=$(git commit-tree "$tree" -p "$right" -p "$left" -m "merge left into right")
git update-ref refs/remotes/origin/main "$left_merge"
out=$(ci push refs/heads/criss-cross SHA="$right_merge")
check "branch multiple merge bases" "$out" mode=full backend=true web=true
git update-ref refs/remotes/origin/main "$c1"

git clone -q --depth=1 "file://$repo" "$work/shallow"
git -C "$work/shallow" update-ref refs/remotes/origin/main "$(git rev-parse HEAD)"
out=$(cd "$work/shallow" && ci push refs/heads/unusual)
check "shallow checkout with a known merge base" "$out" mode=full backend=true web=true
out=$(cd "$work/shallow" && deploy workflow_run SHA="$(git rev-parse HEAD)" \
  API_BASE="$(git rev-parse HEAD)" WORKER_BASE="$(git rev-parse HEAD)" WEB_BASE="$(git rev-parse HEAD)")
check "deploy shallow checkout" "$out" api=true worker=true web=true

# Exercise the exact shell blocks used by Actions, which are kept inline to avoid a checkout
# in ci-gate and to allow deploy dispatch from a ref older than the decision script.
workflow_step() {
  awk -v step="$2" '
    $0 == "      - name: " step || $0 == "        name: " step { found = 1 }
    found && /^        run: \|/ { body = 1; next }
    body && /^          / { print substr($0, 11); next }
    body && NF { exit }
  ' "$1"
}

verify=$(workflow_step "$here/../workflows/ci.yml" "Verified merge (push to main only)")
ci_step=$(workflow_step "$here/../workflows/ci.yml" "Decide what runs")
gate=$(workflow_step "$here/../workflows/ci.yml" "Every triggered job passed")
deploy_step=$(workflow_step "$here/../workflows/deploy.yml" "Decide what deploys")
[ -n "$verify" ] && [ -n "$ci_step" ] && [ -n "$gate" ] && [ -n "$deploy_step" ]

git switch -q -c merge-branch "$c1"
branch=$(commit web/src/merging.ts "branch work")
git switch -q -c merges "$c1"
git merge -q --no-ff merge-branch -m "merge with same tree"
merge=$(git rev-parse HEAD)
: > "$work/verified"
GITHUB_OUTPUT="$work/verified" GITHUB_SHA="$merge" FAKE_VERIFIED_RUN="3 https://example.invalid/run/3" \
  FAKE_VERIFIED_JOBS=$'passed-web=true\npassed-web-e2e=false' bash -e -c "$verify" >/dev/null
check "verified merge matches branch tree" "$(cat "$work/verified")" sha="$branch" passed-web=true passed-web-e2e=false
out=$(ci push refs/heads/main SHA="$merge" FAKE_RUNS="$c1" PASSED_WEB=true PASSED_WEB_E2E=false)
check "verified merge still runs its changed part skipped on the branch" "$out" web=false web-e2e=true gitleaks=true

git switch -q -c modified-merge "$c1"
commit docs/merge.md "main moved" >/dev/null
git merge -q --no-ff merge-branch -m "merge with a different tree"
merge=$(git rev-parse HEAD)
: > "$work/verified"
GITHUB_OUTPUT="$work/verified" GITHUB_SHA="$merge" FAKE_VERIFIED_RUN="3 https://example.invalid/run/3" \
  FAKE_VERIFIED_JOBS="passed-web=true" bash -e -c "$verify" >/dev/null
check "merge with a different tree cannot reuse branch results" "sha=$(sed -n 's/^sha=//p' "$work/verified")" sha=
out=$(ci push refs/heads/main SHA="$merge" FAKE_RUNS="$c1")
check "changed parts run on a merge with a different tree" "$out" web=true web-e2e=true

gate_result() {
  local result=0
  env PREPARE_RESULT=success BACKEND=false BENCHMARKS=false BACKEND_RESULT=skipped \
    WEB=false WEB_RESULT=skipped WEB_E2E=false WEB_E2E_RESULT=skipped IMAGES=false \
    IMAGES_RESULT=skipped ANDROID=false ANDROID_RESULT=skipped VERIFIED_RUN= "$@" \
    bash -e -c "$gate" >/dev/null || result=$?
  echo "gate=$result"
}

check "gate allows deliberate skips" "$(gate_result)" gate=0
check "gate rejects skipped prepare" "$(gate_result PREPARE_RESULT=skipped)" gate=1
check "gate rejects skipped requested jobs" "$(gate_result WEB=true)" gate=1
check "gate rejects skipped requested benchmarks" "$(gate_result BENCHMARKS=true)" gate=1
check "gate accepts benchmark-only backend success" "$(gate_result BENCHMARKS=true BACKEND_RESULT=success)" gate=0
check "gate rejects missing decisions" "$(gate_result WEB=)" gate=1
check "gate rejects cancelled jobs" "$(gate_result WEB=true WEB_RESULT=cancelled)" gate=1

# Neither decision script exists in the throwaway repo. The workflow fallbacks still
# select everything. Only the decision blocks execute here.
: > "$work/ci-output"
GITHUB_OUTPUT="$work/ci-output" bash -e -c "$ci_step" >/dev/null 2>&1
check "workflow CI fallback" "$(cat "$work/ci-output")" backend=true benchmarks=true web=true \
  web-e2e=true images=true android=true gitleaks=true semgrep=true trivy=true decide-tests=true

for event in workflow_dispatch workflow_run; do
  : > "$work/deploy-output"
  GITHUB_OUTPUT="$work/deploy-output" EVENT="$event" SHA="$c1" bash -e -c "$deploy_step" >/dev/null 2>&1
  check "workflow deploy fallback for $event" "$(cat "$work/deploy-output")" api=true worker=true web=true api-expected="$c1"
done

echo "$pass checks passed, $failures failed"
[ "$failures" -eq 0 ]
