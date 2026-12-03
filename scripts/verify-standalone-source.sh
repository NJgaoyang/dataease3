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
# Keep the known standalone path entry points free of fixed installation roots.
assert_absent "Legacy fixed DataEase runtime path in storage entry point" -n -E '/opt/dataease3[.]0|"dataease3[.]0"' -- 'sdk/common/src/main/java/io/dataease/utils/ConfigUtils.java' 'sdk/common/src/main/java/io/dataease/constant/StaticResourceConstants.java' 'core/core-backend/src/main/java/io/dataease/standalone/StandalonePaths.java' 'core/core-backend/src/main/java/io/dataease/visualization/server/StaticResourceServer.java' 'core/core-backend/src/main/java/io/dataease/font/manage/FontManage.java' 'core/core-backend/src/main/java/io/dataease/font/manage/FontSettingsManage.java' 'core/core-backend/src/main/java/io/dataease/exportCenter/manage/ExportCenterManage.java' 'core/core-backend/src/main/java/io/dataease/exportCenter/manage/ExportCenterDownLoadManage.java' 'core/core-backend/src/main/java/io/dataease/share/manage/ShareSecretManage.java' 'core/core-backend/src/main/resources/logback-spring.xml' 'distribution/conf/*.yml' 'distribution/bin/*.sh'
# Report additional legacy path references for review without rejecting historical SQL
# or non-standalone profiles which are not part of this deployment.
if git grep -n -E '/opt/dataease3[.]0|"dataease3[.]0"' -- 'core/core-backend/src/main/**/*.java' 'sdk/**/src/main/**/*.java'; then
  echo "WARNING: review additional legacy runtime path references listed above" >&2
else
  scan_status=$?
  [[ "$scan_status" == 1 ]] || exit "$scan_status"
fi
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
