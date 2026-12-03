#!/usr/bin/env bash
if [ -z "${BASH_VERSION:-}" ]; then
  exec bash "$0" "$@"
fi
set -euo pipefail
source "$(dirname "$0")/dataease-env.sh"
dataease_lifecycle_lock
[[ -f "$DATAEASE_PID_FILE" ]] || { echo "DataEase is not running"; exit 0; }
pid="$(cat "$DATAEASE_PID_FILE" 2>/dev/null || true)"
if ! [[ "$pid" =~ ^[1-9][0-9]*$ ]]; then
  echo "Invalid DataEase pid file: $DATAEASE_PID_FILE" >&2
  exit 1
fi
if ! kill -0 "$pid" 2>/dev/null; then
  dataease_clear_state
  echo "DataEase is not running"
  exit 0
fi
if ! dataease_pid_matches "$pid"; then
  echo "Refusing to stop: PID $pid does not belong to this DataEase installation" >&2
  exit 1
fi

if ! kill -TERM "$pid" 2>/dev/null && dataease_pid_matches "$pid"; then
  echo "Unable to signal DataEase (PID=$pid)" >&2
  exit 1
fi
timeout="${DATAEASE_STOP_TIMEOUT:-45}"
[[ "$timeout" =~ ^[1-9][0-9]*$ ]] || timeout=45
if dataease_wait_stopped "$pid" "$timeout"; then
  dataease_clear_state
  echo "DataEase stopped"
  exit 0
fi
echo "Graceful shutdown timed out; process is still running (PID=$pid)" >&2
exit 1
