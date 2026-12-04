#!/bin/sh
# Fails when src/api/generated does not match backend/openapi.json (the client is never
# hand-edited, D-024). Run after `pnpm gen:api`: any difference between the regenerated
# files and what is committed (or staged), or any new file, means the client is stale.
# `pnpm check:api` runs both.
set -eu
dir=src/api/generated
if ! git diff --quiet -- "$dir" || [ -n "$(git ls-files --others --exclude-standard -- "$dir")" ]; then
  git diff --stat -- "$dir"
  git ls-files --others --exclude-standard -- "$dir"
  echo "$dir is stale: run 'pnpm gen:api' in web/ and commit the result" >&2
  exit 1
fi
echo "$dir is up to date"
