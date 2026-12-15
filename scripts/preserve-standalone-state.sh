#!/usr/bin/env bash
# Copy state from a stopped instance into a fresh extraction of the same instance.
set -euo pipefail

[[ $# == 2 ]] || { echo "Usage: $0 <stopped-installation> <fresh-extraction>" >&2; exit 2; }
fail() { echo "$*" >&2; exit 1; }
[[ ! -L "$1" && ! -L "$2" ]] || fail "Refusing a linked installation directory."
previous="$(realpath -e -- "$1")"
staged="$(realpath -e -- "$2")"

[[ "$previous/" != "$staged/"* && "$staged/" != "$previous/"* ]] ||
  fail "Installation and staging directories must be separate."
for root in "$previous" "$staged"; do
  [[ -d "$root/conf" && ! -L "$root/conf" && -d "$root/data" && ! -L "$root/data" ]] ||
    fail "Expected standalone conf and data directories."
  [[ ! -e "$root/logs/dataease.pid" ]] || fail "Stop the installation before copying its state."
done
[[ -f "$staged/conf/application.yml" ]] || fail "Missing staged application.yml"
[[ -z "$(find "$staged/data" -mindepth 1 -print -quit)" ]] || fail "Staging data directory must be empty."

files=(application.yml jwt-secret encryption-secret share-secret.json)
for name in "${files[@]}"; do
  src="$previous/conf/$name"
  dest="$staged/conf/$name"
  [[ ! -L "$src" && ! -L "$dest" ]] || fail "Refusing linked configuration: $name"
  [[ "$name" == application.yml || ! -e "$dest" ]] || fail "Staging already contains $name"
  if [[ -e "$src" ]]; then
    [[ -f "$src" && -s "$src" ]] || fail "Invalid configuration: $name"
  fi
done
[[ -s "$previous/conf/application.yml" ]] || fail "Missing previous application.yml"
[[ -s "$previous/conf/jwt-secret" || -n "${DATAEASE_SECURITY_JWT_SECRET:-}" ]] ||
  fail "Supply the original signing secret before upgrading."

# start.sh also supports older installations that use the signing key for encryption.
for name in "${files[@]}"; do
  if [[ -f "$previous/conf/$name" ]]; then
    install -m 600 -- "$previous/conf/$name" "$staged/conf/$name"
  fi
done
cp -a -- "$previous/data/." "$staged/data/"
