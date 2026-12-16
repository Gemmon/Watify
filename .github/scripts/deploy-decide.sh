#!/usr/bin/env bash
# Which parts the deploy workflow deploys (D-079). Called by the `preflight` job of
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
  [api]="^backend/|^infra/fly\.api\.toml$"
  [worker]="^backend/|^infra/fly\.worker\.toml$"
  [web]="^web/"
)

reasons=()
deploy_logic_changed=false
diff=$(mktemp)
trap 'rm -f "$diff"' EXIT
shallow=$(git rev-parse --is-shallow-repository 2>/dev/null) || shallow=true

# decide <part> <baseline>: sets the part's output and records why.
decide() {
  local part=$1 base=$2 path matched=false
  printf -v "$part" %s true
  if [ "$EVENT" = workflow_dispatch ]; then
    reasons+=("$part: started by hand")
  elif [ "$shallow" != false ]; then
    reasons+=("$part: incomplete git history")
  elif [[ ! "$base" =~ ^[0-9a-f]{40}$ ]]; then
    reasons+=("$part: live version unknown")
  elif ! git merge-base --is-ancestor "$base" "$SHA" 2>/dev/null; then
    reasons+=("$part: live ${base:0:12} is not a known ancestor of ${SHA:0:12}")
  elif ! git diff --name-only --no-renames -z "$base" "$SHA" > "$diff"; then
    reasons+=("$part: could not read changed paths")
  else
    while IFS= read -r -d '' path; do
      if [[ "$path" =~ $DEPLOY_LOGIC ]]; then
        deploy_logic_changed=true
        reasons+=("$part: deploy logic changed since live ${base:0:12}")
        return
      elif [[ "$path" =~ ${PATHS[$part]} ]]; then
        matched=true
      fi
    done < "$diff"
    if [ "$matched" = true ]; then
      reasons+=("$part: changed since live ${base:0:12}")
    else
      printf -v "$part" %s false
      reasons+=("$part: unchanged since live ${base:0:12}")
    fi
  fi
}

decide api "$API_BASE"
decide worker "$WORKER_BASE"
decide web "$WEB_BASE"
printf -v reason '%s; ' "${reasons[@]}"
reason=${reason%; }
if [ "$deploy_logic_changed" = true ]; then
  api=true
  worker=true
  web=true
  reason+="; deploying every part after a change to the deploy logic"
fi

expected=$SHA
if [ "$api" = false ]; then expected=$API_BASE; fi

cat <<EOF
api=$api
worker=$worker
web=$web
api-expected=$expected
reason=$reason
EOF
