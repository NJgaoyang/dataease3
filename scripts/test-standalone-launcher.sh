#!/usr/bin/env bash
# Exercise the real Java launcher and PID checks without starting Spring or accessing a database.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
pid=
cleanup() {
  if [[ -n "$pid" ]]; then
    kill -TERM "$pid" 2>/dev/null || true
    wait "$pid" || true
  fi
  rm -rf -- "$work"
}
trap cleanup EXIT
mkdir -p "$work/test home/bin" "$work/classes"
cp "$root/distribution/bin/dataease-env.sh" "$work/test home/bin/"
source "$work/test home/bin/dataease-env.sh"
cat > "$work/CoreApplication.java" <<'JAVA'
package io.dataease;
public class CoreApplication {
    public static void main(String[] args) {
        System.out.println(args[0]);
        java.util.concurrent.locks.LockSupport.parkNanos(30_000_000_000L);
    }
}
JAVA
javac --release 21 -d "$work/classes" "$work/CoreApplication.java" \
  "$root/core/core-backend/src/main/java/io/dataease/standalone/dataease3.java"

check_launcher() {
  local main="$1" expected="$2"
  "$JAVA_BIN" "-Ddataease.home=$DATAEASE_HOME" -cp "$work/classes" "$main" forwarded > "$work/ready" &
  pid=$!
  for ((i=0; i<100; i++)); do
    [[ -s "$work/ready" ]] && break
    sleep 0.05
  done
  grep -Fxq forwarded "$work/ready"
  jps | grep -Fx "$pid $expected"
  dataease_pid_matches "$pid"
  if DATAEASE_HOME="$work/test" dataease_pid_matches "$pid"; then
    echo "Matched a different installation" >&2
    exit 1
  fi
  kill -TERM "$pid"
  wait "$pid" || [[ $? == 143 ]]
  pid=
  rm "$work/ready"
}
check_launcher "$DATAEASE_MAIN_CLASS" dataease3
check_launcher io.dataease.CoreApplication CoreApplication
