#!/usr/bin/env bash
if [ -z "${BASH_VERSION:-}" ]; then
  exec bash "$0" "$@"
fi
set -euo pipefail
source "$(dirname "$0")/dataease-env.sh"
dataease_lifecycle_lock
"$DATAEASE_HOME/bin/check-env.sh"
mkdir -p "$DATAEASE_HOME/data"/{upload,excel,export,cache,temp,font,static-resource,map,map-origin,geo,appearance,i18n/custom,i18n/front} "$DATAEASE_HOME/conf"
# Relative third-party paths must also resolve inside the installation.
cd "$DATAEASE_HOME"

if [[ -z "${DATAEASE_VERSION:-}" && -r "$DATAEASE_HOME/VERSION" ]]; then
  export DATAEASE_VERSION="$(tr -d '\r\n' < "$DATAEASE_HOME/VERSION")"
fi

secure_value() {
  local env_name="$1" file="$2" bytes="$3" prefix="${4:-}"
  local current="${!env_name:-}"
  if [[ -z "$current" ]]; then
    if [[ -s "$file" ]]; then
      current="$(tr -d '\r\n' < "$file")"
    else
      if command -v openssl >/dev/null 2>&1; then
        current="$prefix$(openssl rand -hex "$bytes")"
      else
        current="$prefix$(head -c "$bytes" /dev/urandom | base64 | tr -d '\r\n/=+')"
      fi
      (umask 077; printf '%s\n' "$current" > "$file")
      chmod 600 "$file" 2>/dev/null || true
    fi
    export "$env_name=$current"
  fi
}

# Existing installations used the signing secret to encrypt data. Preserve that
# key on upgrade, while fresh installations get independent random keys.
legacy_key="${DATAEASE_SECURITY_JWT_SECRET:-}"
if [[ -z "$legacy_key" && -s "$DATAEASE_HOME/conf/jwt-secret" ]]; then
  legacy_key="$(tr -d '\r\n' < "$DATAEASE_HOME/conf/jwt-secret")"
fi
secure_value DATAEASE_SECURITY_JWT_SECRET "$DATAEASE_HOME/conf/jwt-secret" 64
if [[ -z "${DATAEASE_SECURITY_ENCRYPTION_SECRET:-}" && ! -s "$DATAEASE_HOME/conf/encryption-secret" && -n "$legacy_key" ]]; then
  (umask 077; printf '%s\n' "$legacy_key" > "$DATAEASE_HOME/conf/encryption-secret")
fi
secure_value DATAEASE_SECURITY_ENCRYPTION_SECRET "$DATAEASE_HOME/conf/encryption-secret" 64
unset legacy_key
# The community default applies only when the bootstrap administrator is first created.
# New-user/reset credentials remain independent; existing database passwords are not changed.
export DATAEASE_BOOTSTRAP_ADMIN_PASSWORD="${DATAEASE_BOOTSTRAP_ADMIN_PASSWORD:-DataEase@123456}"

if [[ -f "$DATAEASE_PID_FILE" ]]; then
  pid="$(cat "$DATAEASE_PID_FILE" 2>/dev/null || true)"
  if dataease_pid_matches "$pid"; then
    if dataease_is_ready "$pid"; then
      echo "DataEase is already running (PID=$pid)"
      exit 0
    fi
    echo "DataEase process exists but HTTP/database health check failed (PID=$pid)" >&2
    exit 1
  fi
  if [[ "$pid" =~ ^[1-9][0-9]*$ ]] && kill -0 "$pid" 2>/dev/null; then
    echo "Refusing to start: $DATAEASE_PID_FILE points to a different live process (PID=$pid)" >&2
    exit 1
  fi
  rm -f "$DATAEASE_PID_FILE"
fi

rm -f "$DATAEASE_HOME/logs/dataease.ready"
mapfile -t JVM_OPTS < <(grep -Ev '^\s*(#|$)' "$DATAEASE_HOME/conf/jvm.options")
nohup "$JAVA_BIN" "${JVM_OPTS[@]}" \
  -Ddataease.home="$DATAEASE_HOME" \
  -Djava.io.tmpdir="$DATAEASE_HOME/data/temp" \
  -Dspring.config.additional-location="file:$DATAEASE_HOME/conf/" \
  -Dspring.profiles.active=standalone \
  -cp "$DATAEASE_HOME/lib/*" \
  io.dataease.CoreApplication \
  >>"$DATAEASE_CONSOLE_LOG" 2>&1 9>&- &
pid=$!
# Failed or interrupted starts must not leave an unmanaged server behind.
cleanup_failed_start() {
  local result=$?
  trap - EXIT INT TERM
  if (( result != 0 )); then
    if dataease_pid_matches "$pid"; then
      kill -TERM "$pid" 2>/dev/null || true
      if ! dataease_wait_stopped "$pid" 30; then
        echo "Startup failed; process still running (PID=$pid). Use bin/stop.sh" >&2
        exit "$result"
      fi
    fi
    if ! kill -0 "$pid" 2>/dev/null || ! dataease_pid_matches "$pid"; then
      dataease_clear_state
    fi
  fi
  exit "$result"
}
trap cleanup_failed_start EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
printf '%s\n' "$pid" > "$DATAEASE_PID_FILE"
timeout="${DATAEASE_START_TIMEOUT:-180}"
[[ "$timeout" =~ ^[1-9][0-9]*$ ]] || timeout=180
deadline=$((SECONDS + timeout))
while (( SECONDS < deadline )); do
  if ! kill -0 "$pid" 2>/dev/null; then
    echo "DataEase failed to start. See $DATAEASE_CONSOLE_LOG" >&2
    exit 1
  fi
  if dataease_is_ready "$pid"; then
    trap - EXIT INT TERM
    echo "DataEase started and ready (PID=$pid)"
    exit 0
  fi
  sleep 1
done
echo "DataEase has not become ready (PID=$pid). See $DATAEASE_CONSOLE_LOG" >&2
exit 1
