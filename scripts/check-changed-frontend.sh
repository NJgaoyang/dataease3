#!/usr/bin/env bash
# Read-only checks for changed frontend files; never install or build.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FRONT="$ROOT/core/core-frontend"
cd "$ROOT"
usage() { echo "Usage: $0 [--base <commit> | --all]" >&2; exit 2; }
base=HEAD
all=false
case "$#" in
  0) ;;
  1) [[ "$1" == --all ]] || usage; all=true ;;
  2) [[ "$1" == --base ]] || usage; base="$2" ;;
  *) usage ;;
esac
git rev-parse --is-inside-work-tree >/dev/null
base="$(git rev-parse --verify --end-of-options "$base^{commit}")"
if [[ "$all" == true ]]; then
  cd "$FRONT"
  [[ -x node_modules/.bin/eslint && -x node_modules/.bin/prettier ]] ||
    { echo "ERROR: frontend dependencies missing; install locally first." >&2; exit 1; }
  npm run lint:check
  echo "PASS: full frontend lint (no build)."
  exit 0
fi
tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT
# Explicit commands (not process substitution) ensure Git failures propagate.
# A working-tree check must not silently validate different staged content.
git diff --cached --no-renames --name-only -z -- core/core-frontend/ > "$tmp"
while IFS= read -r -d '' path; do
  if git diff --quiet -- "$path"; then
    continue
  else
    status=$?
    if [[ "$status" == 1 ]]; then
      printf 'ERROR: staged and working-tree contents differ: %s\n' "$path" >&2
      exit 1
    fi
    exit "$status"
  fi
done < "$tmp"
git diff --no-renames --name-only -z --diff-filter=ACDMRT "$base" -- core/core-frontend/ > "$tmp"
git ls-files --others --exclude-standard -z -- core/core-frontend/ >> "$tmp"
declare -A seen=()
format=()
lint=()
full=false
while IFS= read -r -d '' path; do
  rel="${path#core/core-frontend/}"
  [[ -z "${seen[$rel]+x}" ]] || continue
  seen["$rel"]=1
  case "$rel" in
    node_modules/*|dist*/*|public/*|flushbonading/node_modules/*|flushbonading/dist/*|*/package-lock.json|package-lock.json)
      continue ;;
    .eslint*|.prettier*|prettier.config.*|package.json|tsconfig*.json|vite.config.*)
      full=true ;;
  esac
  [[ -f "$FRONT/$rel" && ! -L "$FRONT/$rel" ]] || continue
  case "$rel" in
    src/*.ts|src/*.tsx|src/*.js|src/*.jsx|src/*.vue)
      lint+=("./$rel") ;;
  esac
  case "$rel" in
    *.ts|*.tsx|*.js|*.jsx|*.vue|*.css|*.scss|*.less|*.html|*.json|*.jsonc|*.md|*.yaml|*.yml)
      format+=("./$rel") ;;
  esac
done < "$tmp"
if (( ${#format[@]} == 0 && ${#lint[@]} == 0 )) && [[ "$full" == false ]]; then
  echo "SKIP: no applicable changed frontend files."
  exit 0
fi
cd "$FRONT"
[[ -x node_modules/.bin/eslint && -x node_modules/.bin/prettier ]] ||
  { echo "ERROR: frontend dependencies missing; install locally first." >&2; exit 1; }
if (( ${#format[@]} )); then
  ./node_modules/.bin/prettier --check -- "${format[@]}"
fi
if (( ${#lint[@]} )); then
  ./node_modules/.bin/eslint --no-ignore -- "${lint[@]}"
fi
if [[ "$full" == true ]]; then
  npm run lint:check
fi
echo "PASS: changed frontend checks (no build)."
