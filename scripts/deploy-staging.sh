#!/bin/sh
set -eu
# Run on the operator-provisioned VPS with runtime configuration already injected.
# This script deliberately does not source/read/write any secret-bearing env file.
: "${PUBLIC_ORIGIN:?}"
: "${IDENTITY_ORIGIN:?}"
: "${OIDC_ISSUER:?}"
: "${CONTENT_DB_PROVISIONED:?Explicitly provision content_db on existing volumes before rollout}"
: "${IMAGE_TAG:?Use an immutable commit tag}"
case "$PUBLIC_ORIGIN:$IDENTITY_ORIGIN:$OIDC_ISSUER" in
  https://*:https://*:https://*) ;;
  *) echo 'Staging requires HTTPS origins and issuer' >&2; exit 1 ;;
esac
cd "$(dirname "$0")/.."
docker compose --env-file /dev/null -f infra/compose.yaml -f infra/compose.staging.yaml config --quiet
docker compose --env-file /dev/null -f infra/compose.yaml -f infra/compose.staging.yaml pull
docker compose --env-file /dev/null -f infra/compose.yaml -f infra/compose.staging.yaml up -d --no-build --wait --wait-timeout 300
curl --fail --silent --show-error "$PUBLIC_ORIGIN/api/v1/auth/session" >/dev/null
echo 'Staging deployment started and public session endpoint responded; run authenticated release smoke before promoting.'
