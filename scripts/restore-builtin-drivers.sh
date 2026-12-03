#!/usr/bin/env bash
# Restore exact original release inputs locally; no builds, commits, or CI.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REV=a43e40d6b55da94b0811e95f87411a72b8bd1848
SOURCE="${1:---check}"
case "$SOURCE" in
  --check|--release) ;;
  --upstream) command -v curl >/dev/null ;;
  *) git -C "$SOURCE" cat-file -e "$REV^{commit}" ;;
esac
if [[ "$SOURCE" != --check && "$SOURCE" != --release ]]; then
  echo "Restore only after reviewing the vendor driver redistribution terms."
fi
missing=0
while read -r hash name extra; do
  [[ -z "$hash" || "$hash" == \#* ]] && continue
  [[ "$hash" =~ ^[0-9a-f]{40}$ && "$name" =~ ^[A-Za-z0-9._-]+\.jar$ && -z "${extra:-}" ]] || exit 2
  file="$ROOT/drivers/$name"
  if [[ -e "$file" || -L "$file" ]]; then
    [[ -f "$file" && ! -L "$file" && "$(git hash-object "$file")" == "$hash" ]] || {
      echo "Driver differs from pinned source: $name" >&2
      exit 1
    }
  elif [[ "$SOURCE" == --check || "$SOURCE" == --release ]]; then
    echo "Missing built-in driver: $name" >&2
    missing=1
    continue
  else
    temp="$(mktemp "$ROOT/drivers/.restore.XXXXXX")"
    trap 'rm -f -- "$temp"' EXIT
    if [[ "$SOURCE" == --upstream ]]; then
      curl --fail --silent --show-error --location --proto '=https' --proto-redir '=https' \
        "https://raw.githubusercontent.com/dataease/dataease/$REV/drivers/$name" -o "$temp"
    else
      git -C "$SOURCE" show "$REV:drivers/$name" > "$temp"
    fi
    [[ "$(git hash-object "$temp")" == "$hash" ]] || {
      echo "Driver integrity check failed: $name" >&2
      exit 1
    }
    chmod 644 "$temp"
    mv -- "$temp" "$file"
    trap - EXIT
    echo "Restored: $name"
  fi
  if [[ "$SOURCE" == --release ]]; then
    [[ "$(git -C "$ROOT" rev-parse "HEAD:drivers/$name" 2>/dev/null || true)" == "$hash" ]] || {
      echo "Review and commit driver input: drivers/$name" >&2
      missing=1
    }
  fi
done < "$ROOT/drivers/builtin-drivers.manifest"
(( missing == 0 )) || exit 1
echo "Pinned driver input verification passed."
