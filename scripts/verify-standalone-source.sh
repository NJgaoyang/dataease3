#!/usr/bin/env bash
# Read-only source checks. No dependency resolution, builds, DB access, or CI.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
case "${1:-}" in ""|--release) ;; *) echo "Usage: $0 [--release]" >&2; exit 2;; esac
for file in package.sh scripts/*.sh distribution/bin/*.sh; do
  bash -n "$file"
done
# A grep error is not the same as a successful search with no matches.
assert_absent() {
  local description="$1" code
  shift
  if git grep "$@"; then
    echo "$description" >&2
    exit 1
  else
    code=$?
    if [[ "$code" != 1 ]]; then
      echo "Source scan failed with status $code" >&2
      exit "$code"
    fi
  fi
}
git rev-parse --is-inside-work-tree >/dev/null
# Prevent reintroduction of the removed standalone plugin implementations.
assert_absent "Removed standalone plugin implementation is still referenced" -n -E 'CommunityDatasourceProviders|CommunityDatasourceExtension|JdbcPluginRegistry|ChartPaletteRegistry|ChartRendererRegistry|communityChartRenderers|communityDatasourcePlugins|/community/(jdbc-plugins|chart-palettes|chart-renderers|datasource-plugins)' -- '*.java' '*.ts' '*.vue'
assert_absent "Removed external authentication implementation is still referenced" -n -E 'ExternalAuthConfigService|ExternalAuthorizationService|ExternalIdentityService|Saml2AuthorizationService|ExternalBridgeTokenService|IdentityBindingService|AuthTransactionRepository|AuthConfigRepository' -- 'core/core-backend/src/main/**/*.java'
# Retain only the protocol-neutral compatibility DTOs, not OpenSAML runtime types.
assert_absent "Removed SAML runtime is still referenced" -n -E 'org\.opensaml|<artifactId>opensaml-' -- ':(glob)**/src/main/**/*.java' ':(glob)**/pom.xml'
assert_absent "Removed Redis implementation is still referenced by Java sources" -n -E 'org\.springframework\.data\.redis|io\.lettuce\.core|redis\.clients\.jedis|RedisCacheImpl|RedisCacheListener' -- '*.java'
assert_absent "Removed external identity persistence is still referenced" -n -E 'UserIdentityEntity|UserIdentityRepository|core_user_identity' -- ':(glob)**/src/main/**/*.java'
for file in distribution/conf/application.yml distribution/conf/jvm.options distribution/conf/logback-spring.xml; do
  [[ -s "$file" ]] || { echo "Missing runtime configuration: $file" >&2; exit 1; }
done
missing=0
for file in core/core-frontend/package-lock.json core/core-frontend/flushbonading/package-lock.json distribution/conf/schema/baseline.sql; do
  if [[ ! -s "$file" ]]; then echo "LOCAL VALIDATION REQUIRED: $file is not generated"; missing=1; fi
done
if [[ "${1:-}" == --release ]]; then
  [[ "$missing" == 0 ]] || { echo "Release inputs are incomplete" >&2; exit 1; }
  bash scripts/restore-builtin-drivers.sh --release
  bash scripts/generate-frontend-locks.sh --check
  # A reviewed baseline is still required to pass a clean MySQL startup.
  grep -Eiq '^[[:space:]]*create[[:space:]]+table[[:space:]]' distribution/conf/schema/baseline.sql ||
    { echo "Baseline has no CREATE TABLE statements" >&2; exit 1; }
  if grep -Eiq '^[[:space:]]*(drop|truncate|delete)[[:space:]]' distribution/conf/schema/baseline.sql; then
    echo "Baseline contains destructive statements" >&2; exit 1
  fi
  for file in core/core-frontend/package-lock.json core/core-frontend/flushbonading/package-lock.json distribution/conf/schema/baseline.sql; do
    git ls-files --error-unmatch "$file" >/dev/null || { echo "Release input not tracked: $file" >&2; exit 1; }
    git diff --quiet HEAD -- "$file" || { echo "Commit reviewed release input: $file" >&2; exit 1; }
  done
  echo "Release inputs are present and tracked; clean database and runtime validation are still required."
else
  echo "Static source checks passed; compile and runtime validation are separate."
fi
