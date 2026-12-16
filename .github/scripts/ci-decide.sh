#!/usr/bin/env bash
# Which parts of CI run for this commit (D-057, D-069). Called by the `prepare` job of
# .github/workflows/ci.yml; tested by .github/scripts/test-decide.sh.
#
# Prints key=value lines for $GITHUB_OUTPUT. Any doubt (no base, a failed lookup) means
# running the part, never skipping it.
#
# Inputs (environment):
#   EVENT          push | schedule | workflow_dispatch
#   REF            the pushed ref, e.g. refs/heads/main
#   SHA            the commit under test (default: HEAD)
#   REPO           owner/name, for the GitHub API (gh)
#   RUN_ID         this run's id, so the weekly check does not count itself
#   PASSED_<PART>  "true" when the verified-merge check found the part passed (main only):
#                  BACKEND BENCHMARKS WEB WEB_E2E IMAGES ANDROID GITLEAKS SEMGREP TRIVY
set -euo pipefail

EVENT=${EVENT:?}
REF=${REF:?}
SHA=${SHA:-$(git rev-parse HEAD)}
REPO=${REPO:-}
RUN_ID=${RUN_ID:-0}
MAIN_REF=refs/heads/main
# The ci.yml file itself changes every part.
WORKFLOW='^\.github/workflows/ci\.yml$'

# One extended regular expression per part, matched against the changed paths.
declare -A PART=(
  [backend]="^backend/|^infra/fly\.[^/]*\.toml$|^docs/architecture/data-model\.md$|$WORKFLOW"
  # The 10,000-track benchmarks (pytest marker `benchmark`): the code they measure, the seed,
  # the migrations that shape their catalogue, and the tests and fixtures themselves.
  [benchmarks]="^backend/src/watify/search/|^backend/src/watify/search_index\.py$|^backend/src/watify/recs/|^backend/src/watify/seed\.py$|^backend/src/watify/migrations/|^backend/tests/integration/(test_search_benchmark|test_similar|test_recs_evaluate|conftest)\.py$|^backend/tests/database\.py$|$WORKFLOW"
  [web]="^web/|^backend/openapi\.json$|^infra/contract/|$WORKFLOW"
  # The images and the optional compose stack (D-056): Dockerfiles, the locks they install
  # from and the compose files. A failed image build on deploy keeps the previous release.
  [images]="^backend/Dockerfile\.|^backend/\.dockerignore$|^backend/uv\.lock$|^compose[^/]*\.yaml$|^\.env\.compose$|^infra/compose/|^web/pnpm-lock\.yaml$|$WORKFLOW"
  [android]="^android/|^backend/openapi\.json$|$WORKFLOW"
  # Semgrep reads the app code; Trivy reads the lockfiles and Gradle files (D-044, D-069).
  [semgrep]="^backend/src/|^web/src/|^web/functions/|$WORKFLOW"
  [trivy]="^backend/uv\.lock$|^web/pnpm-lock\.yaml$|^pnpm-lock\.yaml$|^package-lock\.json$|^android/.*\.gradle\.kts$|^android/gradle/libs\.versions\.toml$|$WORKFLOW"
  # The decision scripts and their test.
  [decide-tests]="^\.github/scripts/|^\.github/workflows/(ci|deploy)\.yml$"
)

note() { echo "$1" >&2; }

# mode: full | changed | scans-only
mode=changed
base=
reason=

if [ "$EVENT" = workflow_dispatch ]; then
  mode=full
  reason="Started by hand: every part runs."
elif [ "$EVENT" = schedule ]; then
  # Weekly. Same HEAD already green in an earlier scheduled run: only the scans, which can
  # find new vulnerabilities in unchanged lockfiles.
  prev=$(gh api "repos/$REPO/actions/workflows/ci.yml/runs?head_sha=$SHA&event=schedule&per_page=20" \
    --jq "[.workflow_runs[] | select(.conclusion == \"success\" and .id != $RUN_ID)] | first | .html_url // empty" \
    2>/dev/null) || prev=
  if [ -n "$prev" ]; then
    mode=scans-only
    reason="$SHA already passed a weekly run ($prev): only the security scans run."
  else
    mode=full
    reason="Weekly run: every part runs."
  fi
elif [ "$REF" != "$MAIN_REF" ]; then
  # A branch: compare with where it left main.
  if base=$(git merge-base origin/main "$SHA" 2>/dev/null); then
    reason="Branch: compared with main at ${base:0:12}."
  else
    mode=full
    reason="Branch: no common ancestor with origin/main, every part runs."
  fi
else
  # main: compare with the newest main commit whose CI passed, so a failed push followed by
  # an unrelated one still runs what failed.
  candidates=$(gh api "repos/$REPO/actions/workflows/ci.yml/runs?branch=main&status=success&per_page=50" \
    --jq '.workflow_runs[].head_sha' 2>/dev/null) || candidates=
  for candidate in $candidates; do
    [ "$candidate" = "$SHA" ] && continue
    if git cat-file -e "$candidate^{commit}" 2>/dev/null \
      && git merge-base --is-ancestor "$candidate" "$SHA" 2>/dev/null; then
      base=$candidate
      break
    fi
  done
  if [ -n "$base" ]; then
    reason="main: compared with ${base:0:12}, the last main commit whose CI passed."
  else
    mode=full
    reason="main: no earlier green main commit found among the last 50 runs, every part runs."
  fi
fi

changed_files=
if [ "$mode" = changed ]; then
  changed_files=$(git diff --name-only "$base" "$SHA")
fi

# changed <part>: true when a changed path matches the part's pattern.
changed() {
  if [ -n "$changed_files" ] && grep -qE "${PART[$1]}" <<< "$changed_files"; then
    echo true
  else
    echo false
  fi
}

# passed <PART>: the verified-merge check found it passed in the branch run.
passed() {
  local name="PASSED_$1"
  [ "${!name:-}" = true ]
}

# run <part> <PASSED name>
run() {
  if [ "$mode" = scans-only ] || passed "$2"; then
    echo false
  elif [ "$mode" = full ]; then
    echo true
  else
    changed "$1"
  fi
}

# scan <part> <PASSED name>: the scans run on a scans-only run too.
scan() {
  if passed "$2"; then
    echo false
  elif [ "$mode" = full ] || [ "$mode" = scans-only ]; then
    echo true
  else
    changed "$1"
  fi
}

backend=$(run backend BACKEND)
web=$(run web WEB)
web_e2e=false
if [ "$mode" != scans-only ] && ! passed WEB_E2E; then
  if [ "$mode" = full ] || [ "$(changed backend)" = true ] || [ "$(changed web)" = true ]; then
    web_e2e=true
  fi
fi
gitleaks=true
if passed GITLEAKS; then gitleaks=false; fi

note "$reason"
cat <<EOF
mode=$mode
base=$base
backend=$backend
benchmarks=$(run benchmarks BENCHMARKS)
web=$web
web-e2e=$web_e2e
images=$(run images IMAGES)
android=$(run android ANDROID)
gitleaks=$gitleaks
semgrep=$(scan semgrep SEMGREP)
trivy=$(scan trivy TRIVY)
decide-tests=$(if [ "$mode" = full ]; then echo true; else changed decide-tests; fi)
reason=$reason
EOF
