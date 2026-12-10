#!/usr/bin/env bash
# Explicit local verification only; never called by a GitHub workflow.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
case "${1:-}" in
  ""|--package) ;;
  *) echo "Usage: $0 [--package]" >&2; exit 2 ;;
esac
(( $# <= 1 )) || { echo "Usage: $0 [--package]" >&2; exit 2; }
echo "Verifying source revision: $(git rev-parse HEAD)"
bash scripts/verify-standalone-source.sh
if [[ "${1:-}" == --package ]]; then
  # Preserve the existing single production distribution and build checks.
  bash package.sh
else
  # Hold the same lock as package.sh for the entire compile/test sequence.
  bash scripts/with-build-lock.sh bash -euo pipefail -c '
    (cd core/core-frontend && npm ci --include=dev --no-audit --no-fund && npm run lint:check)
    mvn -f sdk/pom.xml install -Dcheckstyle.skip=true
    mvn -f core/core-backend/pom.xml test -Dcheckstyle.skip=true
  '
fi
(
  cd core/core-frontend
  shopt -s nullglob
  cases=(tests/*/regression.cjs tests/chart-performance/*-regression.cjs)
  (( ${#cases[@]} > 0 )) || { echo "No frontend regressions found" >&2; exit 1; }
  # Keep independent test processes bounded on standalone build hosts.
  node --test --test-concurrency=4 "${cases[@]}"
)
echo "Local compile and regression checks completed for $(git rev-parse HEAD)."
echo "Deployment, real database/browser, AI provider and performance acceptance remain separate."
