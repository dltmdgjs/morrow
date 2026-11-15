#!/bin/bash
set -euo pipefail

if [[ "${1:-}" != --confirm-empty-database || "$#" != 1 ]]; then
  printf '%s\n' 'Usage: bash deploy/scripts/bootstrap-empty-db.sh --confirm-empty-database' >&2
  printf '%s\n' 'Only for a newly created empty morrow database. Existing databases are never reset.' >&2
  exit 64
fi
: "${SITE_ADDRESS:?Set SITE_ADDRESS to the public hostname or IPv4 first}"

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
compose=(docker compose -f "$script_dir/../compose.yaml")
if [[ -n "$("${compose[@]}" --profile bootstrap ps --status running -q app caddy bootstrap)" ]]; then
  printf '%s\n' 'Stop app, caddy and any prior bootstrap container before initializing a new database.' >&2
  exit 1
fi

"${compose[@]}" up -d --wait db
# The container independently takes a DB lock and verifies an empty schema before
# enabling Hibernate update/imports. Failure leaves data untouched for review.
MORROW_BOOTSTRAP_CONFIRM=EMPTY_NEW_DATABASE_ONLY \
  "${compose[@]}" --profile bootstrap run --rm --no-deps bootstrap
