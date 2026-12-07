#!/bin/sh
set -eu
# Compatibility entry point. No env file is sourced; deployment is explicit --apply only.
exec python3 "$(dirname "$0")/deploy-staging.py" "$@"
