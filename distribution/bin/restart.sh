#!/usr/bin/env bash
if [ -z "${BASH_VERSION:-}" ]; then
  exec bash "$0" "$@"
fi
set -euo pipefail
source "$(dirname "$0")/dataease-env.sh"
dataease_lifecycle_lock
"$(dirname "$0")/stop.sh"
"$(dirname "$0")/start.sh"
