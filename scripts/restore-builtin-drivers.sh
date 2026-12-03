#!/usr/bin/env bash
# Prepare pinned upstream JDBC inputs locally; no build, commit, or CI.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REV=a43e40d6b55da94b0811e95f87411a72b8bd1848
SOURCE="${1:---check}"
CACHE="$ROOT/target/builtin-drivers"
DEST="$ROOT/drivers"
case "$SOURCE" in
  --check|--release) ;;
  --check-prepared) DEST="$CACHE" ;;
  --prepare)
    DEST="$CACHE"
    mkdir -p "$DEST"
    ;;
  --upstream) ;;
  *) git -C "$SOURCE" cat-file -e "$REV^{commit}" ;;
esac
[[ -s "$ROOT/drivers/builtin-drivers.manifest" ]] || { echo "Missing driver manifest" >&2; exit 1; }
verify_driver() {
  [[ -f "$1" && ! -L "$1" && "$(git hash-object "$1")" == "$2" ]] || {
    echo "Driver differs from pinned source: $1; remove the invalid file and retry" >&2
    exit 1
  }
}
missing=0
count=0
declare -A seen=()
while read -r hash name extra; do
  [[ -z "$hash" || "$hash" == \#* ]] && continue
  [[ "$hash" =~ ^[0-9a-f]{40}$ && "$name" =~ ^[A-Za-z0-9._-]+\.jar$ && -z "${extra:-}" ]] || exit 2
  [[ -z "${seen[$name]:-}" ]] || { echo "Duplicate driver manifest entry: $name" >&2; exit 2; }
  seen[$name]=1
  count=$((count+1))
  file="$DEST/$name"
  if [[ -e "$file" || -L "$file" ]]; then
    verify_driver "$file" "$hash"
  elif [[ "$SOURCE" == --check || "$SOURCE" == --release || "$SOURCE" == --check-prepared ]]; then
    echo "Missing built-in driver: $file" >&2
    missing=1
    continue
  else
    temp="$(mktemp "$DEST/.restore.XXXXXX")"
    trap 'rm -f -- "$temp"' EXIT
    if [[ "$SOURCE" == --prepare ]]; then
      if [[ -e "$ROOT/drivers/$name" || -L "$ROOT/drivers/$name" ]]; then
        verify_driver "$ROOT/drivers/$name" "$hash"
        cp -- "$ROOT/drivers/$name" "$temp"
      elif [[ -n "${DATAEASE_DRIVER_SOURCE:-}" ]]; then
        git -C "$DATAEASE_DRIVER_SOURCE" show "$REV:drivers/$name" > "$temp"
      elif git -C "$ROOT" cat-file -e "$REV:drivers/$name" 2>/dev/null; then
        git -C "$ROOT" show "$REV:drivers/$name" > "$temp"
      else
        echo "Fetching pinned upstream driver: $name"
        command -v curl >/dev/null || { echo "curl or DATAEASE_DRIVER_SOURCE is required" >&2; exit 1; }
        curl --fail --silent --show-error --location --retry 3 --connect-timeout 20 --max-time 600 --proto '=https' --proto-redir '=https' \
          "https://raw.githubusercontent.com/dataease/dataease/$REV/drivers/$name" -o "$temp"
      fi
    elif [[ "$SOURCE" == --upstream ]]; then
      curl --fail --silent --show-error --location --retry 3 --connect-timeout 20 --max-time 600 --proto '=https' --proto-redir '=https' \
        "https://raw.githubusercontent.com/dataease/dataease/$REV/drivers/$name" -o "$temp"
    else
      git -C "$SOURCE" show "$REV:drivers/$name" > "$temp"
    fi
    verify_driver "$temp" "$hash"
    chmod 644 "$temp"
    mv -- "$temp" "$file"
    trap - EXIT
    echo "Prepared: $file"
  fi
  if [[ "$SOURCE" == --release ]]; then
    [[ "$(git -C "$ROOT" rev-parse "HEAD:drivers/$name" 2>/dev/null || true)" == "$hash" ]] || {
      echo "Driver is not committed: drivers/$name" >&2
      missing=1
    }
  fi
done < "$ROOT/drivers/builtin-drivers.manifest"
(( count == 11 && missing == 0 )) || { echo "Pinned JDBC input set incomplete" >&2; exit 1; }
echo "Pinned driver input verification passed."
