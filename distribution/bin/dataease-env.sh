#!/usr/bin/env bash
set -euo pipefail
BIN_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export DATAEASE_HOME="$(cd "$BIN_DIR/.." && pwd)"
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
  JAVA_BIN="$(command -v java || true)"
fi
[[ -n "$JAVA_BIN" ]] || { echo "java not found; install Java 21 or set JAVA_HOME" >&2; exit 1; }
export JAVA_BIN
DATAEASE_MAIN_CLASS=io.dataease.standalone.dataease3
export DATAEASE_PID_FILE="$DATAEASE_HOME/logs/dataease.pid"
export DATAEASE_CONSOLE_LOG="$DATAEASE_HOME/logs/console.log"

dataease_pid_matches() {
  local pid="${1:-}"
  [[ "$pid" =~ ^[1-9][0-9]*$ ]] || return 1
  kill -0 "$pid" 2>/dev/null || return 1
  # Match complete arguments, including the old launcher during upgrades.
  local arg home_matches=0
  while IFS= read -r -d '' arg; do
    case "$arg" in
      "-Ddataease.home=$DATAEASE_HOME") home_matches=1 ;;
      "$DATAEASE_MAIN_CLASS"|io.dataease.CoreApplication)
        [[ "$home_matches" == 1 ]] && return 0
        return 1
        ;;
    esac
  done 2>/dev/null < "/proc/$pid/cmdline"
  return 1
}

# A ready marker identifies the process and records its actual HTTP address/port.
# Probe the live servlet and database, not merely the existence of the marker.
dataease_is_ready() {
  local pid="$1" marker_pid url body
  local marker="$DATAEASE_HOME/logs/dataease.ready"
  [[ -r "$marker" ]] || return 1
  {
    IFS= read -r marker_pid || return 1
    IFS= read -r url || return 1
  } < "$marker"
  [[ "$marker_pid" == "$pid" && "$url" =~ ^https?:// ]] || return 1
  body="$(curl --noproxy '*' --connect-timeout 2 --max-time 4 --fail --silent -- "${DATAEASE_HEALTH_URL:-$url}")" || return 1
  [[ "$body" == "$pid" ]]
}

# One installation-wide lock for start, stop and the entire restart operation.
# A restart's child scripts reuse the same inherited file description.
dataease_lifecycle_lock() {
  local lock="$DATAEASE_HOME/logs/dataease-start.lock"
  mkdir -p "$DATAEASE_HOME/logs"
  if [[ "${DATAEASE_LIFECYCLE_LOCK_HELD:-}" != 1 || ! /proc/$$/fd/9 -ef "$lock" ]]; then
    exec 9>"$lock"
  fi
  flock -n 9 || { echo "Another DataEase lifecycle operation is in progress" >&2; return 1; }
  export DATAEASE_LIFECYCLE_LOCK_HELD=1
}

dataease_wait_stopped() {
  local pid="$1" seconds="$2" deadline
  deadline=$((SECONDS + seconds))
  while kill -0 "$pid" 2>/dev/null; do
    # A vanished/reused PID must never receive another signal.
    if ! dataease_pid_matches "$pid"; then return 0; fi
    (( SECONDS < deadline )) || return 1
    sleep 1
  done
}

dataease_clear_state() {
  rm -f "$DATAEASE_PID_FILE" "$DATAEASE_HOME/logs/dataease.ready"
}
