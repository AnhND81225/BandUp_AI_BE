#!/bin/sh
# Owner-run launcher. Agent/CI must use the isolated acceptance harness, not a secret-bearing env.
set -eu
cd "$(dirname "$0")/.."
# IDEs launched from Finder may not inherit Homebrew/Docker's terminal PATH.
PATH="${PATH:-/usr/bin:/bin}:/opt/homebrew/bin:/usr/local/bin:/Applications/Docker.app/Contents/Resources/bin"
export PATH
mode=${1:-}
if [ "$#" -gt 1 ]; then
  printf '%s\n' 'Usage: run-local.sh [--backend-only | --stop-backend]' >&2
  exit 2
fi
case "$mode" in
  ''|--backend-only|--stop-backend) ;;
  *) printf '%s\n' 'Usage: run-local.sh [--backend-only | --stop-backend]' >&2; exit 2 ;;
esac
if [ "$mode" = '--stop-backend' ] && [ ! -f .env ]; then
  printf '%s\n' 'No local configuration exists; nothing was changed. Run BandUp Backend first.' >&2
  exit 1
fi
command -v docker >/dev/null 2>&1 || { printf '%s\n' 'Install Docker Desktop before running BandUp.' >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { printf '%s\n' 'Docker Compose is unavailable. Check Docker Desktop.' >&2; exit 1; }
if ! docker info >/dev/null 2>&1; then
  if [ "$(uname -s)" = Darwin ] && [ "$mode" != '--stop-backend' ]; then
    printf '%s\n' 'Starting Docker Desktop…'
    open -g -a Docker || { printf '%s\n' 'Unable to open Docker Desktop. Start it manually, then Run again.' >&2; exit 1; }
    bandup_attempt=0
    until docker info >/dev/null 2>&1; do
      bandup_attempt=$((bandup_attempt + 1))
      if [ "$bandup_attempt" -ge 60 ]; then
        printf '%s\n' 'Docker is not ready. Check Docker Desktop and the selected Docker context, then Run again.' >&2
        exit 1
      fi
      sleep 2
    done
  else
    printf '%s\n' 'Docker is not running. Start Docker, then Run again.' >&2
    exit 1
  fi
fi
# Docker consumes runtime configuration; do not source, print, inspect or expand secret values here.
# Limits parallel cold-cache Maven builds without modifying deployment data or paid-call behavior.
export COMPOSE_BAKE=false
export COMPOSE_PARALLEL_LIMIT=1
compose() {
  docker compose --env-file .env --profile messaging -f infra/compose.yaml -f infra/compose.media.yaml -f infra/compose.local.yaml "$@"
}
# Fixed names only; intentional word splitting does not accept user/env service selection.
BANDUP_BACKEND_SERVICES='gateway learning-profile-service content-service practice-service assessment-service ai-tutor-service postgres redis keycloak kafka objectstore mailpit'
if [ "$mode" = '--stop-backend' ]; then
  compose stop $BANDUP_BACKEND_SERVICES
  printf '%s\n' 'Backend stopped. Database/audio volumes and the frontend container are preserved.'
  exit 0
fi
command -v python3 >/dev/null 2>&1 || { printf '%s\n' 'Install Python 3 before running BandUp.' >&2; exit 1; }
python3 scripts/init-local.py
if [ "$mode" = '--backend-only' ]; then
  compose up -d --build --wait --wait-timeout 300 $BANDUP_BACKEND_SERVICES
  printf '%s\n' 'Backend ready: http://localhost:8080' 'Frontend is managed separately; port 3000 was not started by this command.'
else
  compose up -d --build --wait --wait-timeout 300
  printf '%s\n' 'Local app: http://localhost:3000'
fi
printf '%s\n' 'Identity: http://localhost:8081' 'Local email inbox: http://localhost:8025' 'Services keep running in Docker after this Run finishes. Use BandUp Backend - Stop to stop the backend.' 'Provider keys are applied when the service is recreated; no key values are shown.'
