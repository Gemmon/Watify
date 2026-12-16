#!/usr/bin/env bash
# Which parts the deploy workflow deploys (D-069). Called by the `preflight` job of
# .github/workflows/deploy.yml; tested by .github/scripts/test-decide.sh.
#
# A part deploys when the commit changes its files compared with what is live now. Any
# doubt (a baseline that cannot be read, is not a commit here or is not an ancestor) deploys
# the part, never skips it.
#
# Inputs (environment):
#   EVENT        workflow_run | workflow_dispatch (a run by hand deploys everything)
#   SHA          the commit to deploy
#   API_BASE     the commit the live API reports (X-Release), or empty
#   WORKER_BASE  the commit of the live worker image (its Fly image label), or empty
#   WEB_BASE     the commit of the live Pages production deployment, or empty
#
# Prints key=value lines for $GITHUB_OUTPUT: api, worker, web, api-expected (the commit the
# API must report after this run) and reason.
set -euo pipefail

EVENT=${EVENT:?}
SHA=${SHA:?}
API_BASE=${API_BASE:-}
WORKER_BASE=${WORKER_BASE:-}
WEB_BASE=${WEB_BASE:-}

# A change to the deploy logic itself redeploys every part, so a fix to it takes effect.
DEPLOY_LOGIC='^\.github/workflows/deploy\.yml$|^\.github/scripts/deploy-decide\.sh$'
declare -A PATHS=(
  [api]="^backend/|^infra/fly\.api\.toml$|$DEPLOY_LOGIC"
  [worker]="^backend/|^infra/fly\.worker\.toml$|$DEPLOY_LOGIC"
  [web]="^web/|$DEPLOY_LOGIC"
)

reasons=()

# decide <part> <baseline>: prints true or false, and records why.
decide() {
  local part=$1 base=$2 files
  if [ "$EVENT" = workflow_dispatch ]; then
    reasons+=("$part: started by hand")
    echo true; return
  fi
  if [ -z "$base" ]; then
    reasons+=("$part: live version unknown")
    echo true; return
  fi
  if ! git cat-file -e "$base^{commit}" 2>/dev/null \
    || ! git merge-base --is-ancestor "$base" "$SHA" 2>/dev/null; then
    reasons+=("$part: live ${base:0:12} is not an ancestor of ${SHA:0:12}")
    echo true; return
  fi
  files=$(git diff --name-only "$base" "$SHA")
  if [ -n "$files" ] && grep -qE "${PATHS[$part]}" <<< "$files"; then
    reasons+=("$part: changed since live ${base:0:12}")
    echo true
  else
    reasons+=("$part: unchanged since live ${base:0:12}")
    echo false
  fi
}

# Command substitution runs in a subshell, so collect the reasons through a file.
log=$(mktemp)
trap 'rm -f "$log"' EXIT
api=$(decide api "$API_BASE"; printf '%s\n' "${reasons[@]}" > "$log.api")
worker=$(decide worker "$WORKER_BASE"; printf '%s\n' "${reasons[@]}" > "$log.worker")
web=$(decide web "$WEB_BASE"; printf '%s\n' "${reasons[@]}" > "$log.web")
reason=$(cat "$log.api" "$log.worker" "$log.web" | paste -sd ';' - | sed 's/;/; /g')
rm -f "$log.api" "$log.worker" "$log.web"

expected=$SHA
if [ "$api" = false ]; then expected=$API_BASE; fi

cat <<EOF
api=$api
worker=$worker
web=$web
api-expected=$expected
reason=$reason
EOF
