#!/usr/bin/env bash
# Serialize commands that write to this checkout's Maven/frontend build outputs.
# package.sh already takes this same lock; do not nest package.sh inside this wrapper.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
(( $# > 0 )) || { echo "Usage: $0 COMMAND [ARGS...]" >&2; exit 2; }
command -v flock >/dev/null || { echo "flock is required to serialize builds" >&2; exit 1; }
mkdir -p "$ROOT/target"
exec 8>"$ROOT/target/.package.lock"
flock -n 8 || { echo "Another package or local build is running; retry after it finishes." >&2; exit 1; }
cd "$ROOT"
"$@"
