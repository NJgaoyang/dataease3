#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
fixture="$(mktemp -d)"
trap 'rm -rf "$fixture"' EXIT
mkdir -p "$fixture"/{bin,lib,conf,web}
cp "$ROOT"/distribution/bin/{check-env,dataease-env}.sh "$fixture/bin/"
printf '3.4.0\n' > "$fixture/VERSION"
touch "$fixture"/conf/{application.yml,jvm.options,logback-spring.xml} "$fixture/web/index.html"
# Mixed case and punctuation deliberately exercise non-C collations.
printf 'server\n' > "$fixture/lib/dataease-server.jar"
printf 'upper\n' > "$fixture/lib/Z.jar"
printf 'lower\n' > "$fixture/lib/a.jar"
printf 'dash\n' > "$fixture/lib/a-b.jar"
(
  cd "$fixture/lib"
  printf '%s\n' *.jar | LC_ALL=C sort > .manifest
  while IFS= read -r jar; do sha256sum "$jar"; done < .manifest > .manifest.sha256
)
locales=(C)
if locale -a | grep -iE '^zh_CN\.(utf8|utf-8)$' >/dev/null; then
  locales+=("zh_CN.UTF-8")
fi
for loc in "${locales[@]}"; do
  LC_ALL="$loc" bash "$fixture/bin/check-env.sh"
  touch "$fixture/lib/obsolete.jar"
  if output="$(LC_ALL="$loc" bash "$fixture/bin/check-env.sh" 2>&1)"; then
    echo "Unexpected success with stale JAR ($loc)" >&2; exit 1
  fi
  grep -F 'Stale JARs detected' <<< "$output" >/dev/null
  rm "$fixture/lib/obsolete.jar"
  mv "$fixture/lib/Z.jar" "$fixture/Z.jar"
  if output="$(LC_ALL="$loc" bash "$fixture/bin/check-env.sh" 2>&1)"; then
    echo "Unexpected success with missing JAR ($loc)" >&2; exit 1
  fi
  grep -F 'Missing JARs' <<< "$output" >/dev/null
  mv "$fixture/Z.jar" "$fixture/lib/Z.jar"
  printf 'modified\n' >> "$fixture/lib/Z.jar"
  if output="$(LC_ALL="$loc" bash "$fixture/bin/check-env.sh" 2>&1)"; then
    echo "Unexpected success with changed JAR ($loc)" >&2; exit 1
  fi
  grep -F 'Runtime library checksum validation failed' <<< "$output" >/dev/null
  printf 'upper\n' > "$fixture/lib/Z.jar"
  echo "Manifest checks passed ($loc): clean, stale, missing, corrupted"
done
