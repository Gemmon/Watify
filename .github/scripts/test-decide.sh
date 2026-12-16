#!/usr/bin/env bash
# Tests for ci-decide.sh and deploy-decide.sh (D-069). Builds a throwaway git repository,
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
case "$*" in
  *event=schedule*) printf '%s\n' "${FAKE_WEEKLY:-}" ;;
  *branch=main*) printf '%s\n' ${FAKE_RUNS:-} ;;
  *) exit 1 ;;
esac
EOF
chmod +x "$work/bin/gh"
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
  env EVENT="$event" REF="$ref" REPO=o/r RUN_ID=1 "$@" bash "$here/ci-decide.sh" 2>/dev/null
}

# --- ci-decide.sh ---

# Branch, web only.
git switch -q -c feat/web
commit web/src/page.ts "web change" > /dev/null
out=$(ci push refs/heads/feat/web)
check "branch web-only" "$out" mode=changed web=true web-e2e=true backend=false benchmarks=false \
  images=false android=false gitleaks=true semgrep=true trivy=false decide-tests=false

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
check "main verified merge" "$out" backend=false benchmarks=false web-e2e=false semgrep=false gitleaks=false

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
  env EVENT="$event" "$@" bash "$here/deploy-decide.sh"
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

out=$(deploy workflow_dispatch SHA="$d6" API_BASE="$d6" WORKER_BASE="$d6" WEB_BASE="$d6")
check "deploy by hand" "$out" api=true worker=true web=true api-expected="$d6"

# A live commit newer than the one being deployed (an older SHA by hand is a dispatch).
git switch -q -c side "$d1"
side=$(commit web/src/side.ts "side")
out=$(deploy workflow_run SHA="$d6" API_BASE="$d6" WORKER_BASE="$d6" WEB_BASE="$side")
check "deploy web base not an ancestor" "$out" web=true api=false

echo "$pass checks passed, $failures failed"
[ "$failures" -eq 0 ]
