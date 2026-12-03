#!/usr/bin/env bash
if [ -z "${BASH_VERSION:-}" ]; then
  exec bash "$0" "$@"
fi
set -euo pipefail
source "$(dirname "$0")/dataease-env.sh"
if [[ ! -f "$DATAEASE_PID_FILE" ]]; then
  echo "DataEase is STOPPED"
  exit 1
fi
pid="$(cat "$DATAEASE_PID_FILE" 2>/dev/null || true)"
if ! [[ "$pid" =~ ^[1-9][0-9]*$ ]]; then
  echo "DataEase pid file is invalid"
  exit 2
fi
if ! kill -0 "$pid" 2>/dev/null; then
  # Status is read-only; it must not delete a PID file created by a concurrent start.
  echo "DataEase is STOPPED (stale pid file)"
  exit 1
fi
if ! dataease_pid_matches "$pid"; then
  echo "DataEase pid file points to another process (PID=$pid)" >&2
  exit 2
fi
if ! dataease_is_ready "$pid"; then
  echo "DataEase is STARTING or UNHEALTHY (PID=$pid)"
  exit 2
fi
echo "DataEase is RUNNING and READY (PID=$pid)"
