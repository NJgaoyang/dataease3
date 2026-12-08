#!/usr/bin/env bash
if [ -z "${BASH_VERSION:-}" ]; then
  exec bash "$0" "$@"
fi
set -euo pipefail
source "$(dirname "$0")/dataease-env.sh"
command -v flock >/dev/null || { echo "flock (util-linux) is required" >&2; exit 1; }
command -v curl >/dev/null || { echo "curl is required for HTTP readiness probes" >&2; exit 1; }
command -v sha256sum >/dev/null || { echo "sha256sum is required for JAR integrity checks" >&2; exit 1; }
version="$("$JAVA_BIN" -version 2>&1 | head -n1)"
major="$("$JAVA_BIN" -version 2>&1 | awk -F[\".] '/version/ {print $2; exit}')"
[[ "$major" == "21" ]] || { echo "Java 21 is required; found: $version" >&2; exit 1; }
[[ -s "$DATAEASE_HOME/VERSION" ]] || { echo "Missing VERSION" >&2; exit 1; }
[[ -r "$DATAEASE_HOME/conf/application.yml" ]] || { echo "Missing conf/application.yml" >&2; exit 1; }
[[ -r "$DATAEASE_HOME/conf/jvm.options" ]] || { echo "Missing conf/jvm.options" >&2; exit 1; }
[[ -r "$DATAEASE_HOME/conf/logback-spring.xml" ]] || { echo "Missing conf/logback-spring.xml" >&2; exit 1; }
[[ -f "$DATAEASE_HOME/lib/dataease-server.jar" ]] || { echo "Missing lib/dataease-server.jar" >&2; exit 1; }

manifest="$DATAEASE_HOME/lib/.manifest"
[[ -s "$manifest" && -r "$manifest" ]] || { echo "Missing lib/.manifest" >&2; exit 1; }
if [[ -r "$manifest" ]]; then
  expected="$(mktemp)"
  actual="$(mktemp)"
  trap 'rm -f "$expected" "$actual"' EXIT
  LC_ALL=C sort -u "$manifest" > "$expected"
  find "$DATAEASE_HOME/lib" -maxdepth 1 -type f -name '*.jar' -printf '%f\n' | LC_ALL=C sort -u > "$actual"

  missing="$(LC_ALL=C comm --check-order -23 "$expected" "$actual")"
  stale="$(LC_ALL=C comm --check-order -13 "$expected" "$actual")"
  if [[ -n "$missing" ]]; then
    echo "Runtime library set is incomplete. Missing JARs:" >&2
    printf '%s\n' "$missing" >&2
    exit 1
  fi
  if [[ -n "$stale" ]]; then
    echo "Stale JARs detected under $DATAEASE_HOME/lib. Deploy into a clean directory:" >&2
    printf '%s\n' "$stale" >&2
    exit 1
  fi
fi
checksum_manifest="$DATAEASE_HOME/lib/.manifest.sha256"
[[ -s "$checksum_manifest" && -r "$checksum_manifest" ]] || { echo "Missing lib/.manifest.sha256" >&2; exit 1; }
if [[ -r "$checksum_manifest" ]]; then
  # Require a checksum for every packaged JAR, with no extra entries.
  cut -c 67- "$checksum_manifest" | LC_ALL=C sort > "$actual"
  cmp -s "$expected" "$actual" || { echo "JAR checksum manifest does not match the library manifest" >&2; exit 1; }
  (cd "$DATAEASE_HOME/lib" && sha256sum --check --strict --quiet .manifest.sha256) || {
    echo "Runtime library checksum validation failed" >&2; exit 1;
  }
fi

[[ -f "$DATAEASE_HOME/web/index.html" ]] || { echo "Missing web/index.html" >&2; exit 1; }
[[ -w "$DATAEASE_HOME" ]] || { echo "DATAEASE_HOME is not writable: $DATAEASE_HOME" >&2; exit 1; }
echo "Environment OK: $version"
