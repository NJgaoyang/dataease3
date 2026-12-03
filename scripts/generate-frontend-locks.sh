#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mode="${1:-}"
case "$mode" in ""|--missing-only|--check) ;; *) echo "Usage: $0 [--missing-only|--check]" >&2; exit 2;; esac
if [[ "$mode" != --check ]]; then
  command -v npm >/dev/null || { echo "npm is required" >&2; exit 1; }
fi
command -v node >/dev/null || { echo "Node.js is required" >&2; exit 1; }
for dir in "$ROOT/core/core-frontend" "$ROOT/core/core-frontend/flushbonading"; do
  [[ -f "$dir/package.json" ]] || { echo "Missing $dir/package.json" >&2; exit 1; }
  if [[ "$mode" != --check ]] && { [[ "$mode" != --missing-only ]] || [[ ! -f "$dir/package-lock.json" ]]; }; then
    (cd "$dir" && npm install --package-lock-only --ignore-scripts --include=dev --no-audit --no-fund)
  fi
  [[ -s "$dir/package-lock.json" ]] || { echo "Failed to generate $dir/package-lock.json" >&2; exit 1; }
  (cd "$dir" && node -e 'const p=require("./package.json"),l=require("./package-lock.json");if(l.lockfileVersion<2||!l.packages||!l.packages[""])throw Error("Unsupported lockfile");for(const group of ["dependencies","devDependencies","optionalDependencies"]){const a=p[group]||{},b=l.packages[""][group]||{};if(Object.keys(a).length!==Object.keys(b).length||Object.entries(a).some(([k,v])=>b[k]!==v))throw Error("Lockfile mismatch: "+group)}')
done
echo "Both frontend lockfiles match their package manifests. Review and commit generated changes; npm ci still verifies the resolved tree."
