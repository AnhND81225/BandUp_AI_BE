#!/bin/sh
# Owner-run launcher. Agent/CI must use the isolated acceptance harness, not a secret-bearing env.
set -eu
cd "$(dirname "$0")/.."
python3 scripts/init-local.py
# Docker consumes runtime configuration; do not source, print, inspect or expand secret values here.
# Limits parallel cold-cache Maven builds without modifying deployment data or paid-call behavior.
export COMPOSE_BAKE=false
export COMPOSE_PARALLEL_LIMIT=1
docker compose --env-file .env --profile messaging -f infra/compose.yaml -f infra/compose.media.yaml -f infra/compose.local.yaml up -d --build --wait
printf '%s\n' 'Local app: http://localhost:3000' 'Identity: http://localhost:8081' 'Local email inbox: http://localhost:8025' 'Provider keys are applied when the service is recreated; no key values are shown.'
