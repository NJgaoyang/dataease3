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
# Keep removed spreadsheet functionality out without rejecting ordinary Excel import/export.
assert_absent "Removed spreadsheet implementation is still referenced" -n -E 'CommunitySpreadsheet(Content)?(Entity|Repository|Service|Server)|@univerjs/|/community/spreadsheet|views/menu/spreadsheet|preview-sheet-tab' -- '*.java' '*.ts' '*.vue' '*.js' '*.mjs' '*.cjs' ':(glob)**/package.json' ':(glob)**/package-lock.json'
# Retired source trees must stay absent even if individual filenames change.
retired_paths=(
  sdk/api/api-sync
  sdk/extensions/extensions-sync
  sdk/extensions/extensions-datafilling
  core/core-frontend/src/views/menu/system/report
  core/core-frontend/src/views/pages/menu/system/report
  core/core-frontend/src/views/menu/data/data-filling
  core/core-frontend/src/views/pages/menu/data/data-filling
  core/core-frontend/src/views/component/data-filling
  core/core-frontend/src/views/menu/spreadsheet
  core/core-frontend/src/views/pages/menu/spreadsheet
  core/core-frontend/src/views/menu/setting/plugin
  core/core-frontend/src/views/pages/menu/setting/plugin
)
for path in "${retired_paths[@]}"; do
  if [[ -n "$(git ls-files -- "$path")" ]]; then
    echo "Retired source tree is still tracked: $path" >&2
    exit 1
  fi
done
# Imports into deleted report modules used to survive lint because legacy
# component/menu directories are excluded. Reject them before the Vite build.
assert_absent "Removed scheduled report module is still referenced by frontend source" -n -E "['\"][^'\"]*menu/system/report/[^'\"]+['\"]" -- 'core/core-frontend/src'
# Field-level lineage was retired; preserve SQL authorization and resource-level lineage.
assert_absent "Removed field lineage implementation is still referenced" -n -E 'ChartFieldLineage|ExcelFormulaLineageService|ExcelFormulaReferences|ExcelWorkbookLineage|PhysicalLineageService|SqlFieldLineageService|SqlProjectionIndex|SqlProjectionLineage|LineageProjectionIndexEntity|StarRocksColumnCatalog|core_lineage_projection_index' -- '*.java' '*.ts' '*.vue' '*.sql' 'scripts/test-standalone-lineage.sh'
# Reject fixed legacy roots in production sources and runtime configuration.
assert_absent "Legacy fixed DataEase runtime path is still referenced" -n -E '/opt/dataease3[.]0|"dataease3[.]0"' -- ':(glob)**/src/main/**/*.java' ':(glob)**/src/main/**/application*.yml' ':(glob)**/src/main/**/logback*.xml' 'distribution/conf/*.yml' 'distribution/bin/*.sh'
for file in distribution/conf/application.yml distribution/conf/jvm.options distribution/conf/logback-spring.xml; do
  [[ -s "$file" ]] || { echo "Missing runtime configuration: $file" >&2; exit 1; }
done
# A schema baseline is optional: the first startup creates an empty MySQL
# schema from current JPA metadata. SQL upgrades still need their reviewed
# pre-upgrade baseline for an empty installation.
baseline=distribution/conf/schema/baseline.sql
if [[ -e "$baseline" || -L "$baseline" ]]; then
  [[ -f "$baseline" && ! -L "$baseline" && -s "$baseline" && -r "$baseline" ]] ||
    { echo "Invalid optional baseline: $baseline" >&2; exit 1; }
  grep -Eiq '^[[:space:]]*create[[:space:]]+table[[:space:]]' "$baseline" ||
    { echo "Baseline has no CREATE TABLE statements" >&2; exit 1; }
  if grep -Eiq '^[[:space:]]*(drop|truncate|delete)[[:space:]]' "$baseline"; then
    echo "Baseline contains destructive statements" >&2; exit 1
  fi
else
  shopt -s nullglob
  migrations=(distribution/conf/schema/*.sql)
  shopt -u nullglob
  (( ${#migrations[@]} == 0 )) ||
    { echo "SQL upgrades require a compatible pre-upgrade baseline for fresh installations" >&2; exit 1; }
  echo "No optional SQL baseline: empty MySQL databases initialize automatically at first startup."
fi
if [[ "${1:-}" == --release ]]; then
  bash scripts/generate-frontend-locks.sh --check
  echo "Frontend and source inputs verified. Local JDBC inputs and runtime driver loading are checked by package.sh; database acceptance is separate."
else
  echo "Static source checks passed; compile and runtime validation are separate."
fi
