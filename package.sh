#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION="$(sed -n 's/.*<dataease.version>\([^<]*\)<\/dataease.version>.*/\1/p' "$ROOT/pom.xml" | head -n1)"
[[ "$VERSION" =~ ^[A-Za-z0-9][A-Za-z0-9._-]*$ && "$VERSION" != *..* ]] || { echo "Invalid DataEase version" >&2; exit 1; }

FRONT="$ROOT/core/core-frontend"
BACK="$ROOT/core/core-backend"
# One production build; database initialization belongs to runtime startup.
MODE="${1:-}"
[[ $# == 0 || ( $# == 1 && "$MODE" == --full ) ]] || { echo "Usage: $0 [--full]" >&2; exit 2; }
SECONDS=0
source "$ROOT/scripts/package-functions.sh"
FINAL_DIST_ROOT="$ROOT/target/dataease-$VERSION"
ARCHIVE="$ROOT/target/dataease-$VERSION-bin.tar.gz"

command -v java >/dev/null || { echo "Java 21 is required" >&2; exit 1; }
command -v mvn >/dev/null || { echo "Maven 3.9+ is required" >&2; exit 1; }
command -v node >/dev/null || { echo "Node.js is required to build the frontend" >&2; exit 1; }
command -v npm >/dev/null || { echo "npm is required to build the frontend" >&2; exit 1; }
command -v flock >/dev/null || { echo "flock is required to serialize builds" >&2; exit 1; }
command -v sha256sum >/dev/null || { echo "sha256sum is required" >&2; exit 1; }
mkdir -p "$ROOT/target"
exec 8>"$ROOT/target/.package.lock"
flock -n 8 || { echo "Another package or local build is running; retry after it finishes." >&2; exit 1; }

# Never leave an earlier successful archive at the canonical output path while
# a new build is running or after it fails. Keep the previous release for recovery.
PREVIOUS_ARCHIVE_DIR=""
backend_pid=""
report_package_failure() {
  local code="$1"
  if [[ -n "$backend_pid" ]]; then
    wait "$backend_pid" || true
  fi
  if (( code != 0 )); then
    echo "Packaging failed (exit=$code). Do not deploy a previous release as the new build." >&2
    if [[ -n "$PREVIOUS_ARCHIVE_DIR" ]]; then
      echo "Previous archive/checksum preserved in: $PREVIOUS_ARCHIVE_DIR" >&2
    fi
  fi
  return "$code"
}
trap 'report_package_failure "$?"' EXIT
if [[ -e "$ARCHIVE" || -L "$ARCHIVE" || -e "$ARCHIVE.sha256" || -L "$ARCHIVE.sha256" ]]; then
  PREVIOUS_ARCHIVE_DIR="$(mktemp -d "$ROOT/target/.previous-package.XXXXXX")"
  for previous in "$ARCHIVE" "$ARCHIVE.sha256"; do
    if [[ -e "$previous" || -L "$previous" ]]; then
      mv -- "$previous" "$PREVIOUS_ARCHIVE_DIR/"
    fi
  done
  echo "Previous package moved to: $PREVIOUS_ARCHIVE_DIR"
fi
echo "Building source revision: $(git -C "$ROOT" rev-parse HEAD)"

java_version="$(java -version 2>&1)"
grep -qE 'version "21([."]|$)' <<< "$java_version" || { echo "Java 21 is required" >&2; exit 1; }
maven_version="$(mvn -version 2>&1)"
grep -qE 'Apache Maven (3\.(9|[1-9][0-9])\.|[4-9][0-9]*\.)' <<< "$maven_version" || { echo "Maven 3.9+ is required" >&2; exit 1; }
node -e 'const [a,b]=process.versions.node.split(".").map(Number);if (!(a===20&&b>=19||a===22&&b>=12||a>=24)) {console.error("Node 20.19+, 22.12+, or 24+ required");process.exit(1)}'

# Always perform the offline source checks before resolving dependencies.
bash "$ROOT/scripts/verify-standalone-source.sh" --release
bash "$ROOT/scripts/test-standalone-lineage.sh"
# Local vendor JDBC inputs: fail before expensive frontend/backend builds.
DRIVER_DIR="$ROOT/drivers"
BUILTIN_DRIVER_NAMES=(
  DmJdbcDriver18.jar
  ImpalaJDBC42-2.6.26.1031.jar
  clickhouse-jdbc-0.4.6.jar
  db2jcc-db2jcc4.jar
  gaussdbjdbc.jar
  kingbase8-9.0.1.jar
  mariadb-java-client-3.3.7.jar
  mssql-jdbc-13.4.0.jre11.jar
  ojdbc10-19.19.0.0.jar
  postgresql-42.7.11.jar
  redshift-jdbc42-2.1.0.34.jar
)
for name in "${BUILTIN_DRIVER_NAMES[@]}"; do
  [[ -f "$DRIVER_DIR/$name" && ! -L "$DRIVER_DIR/$name" && -s "$DRIVER_DIR/$name" ]] || {
    echo "Missing or invalid local JDBC driver: $DRIVER_DIR/$name" >&2
    exit 1
  }
done
echo "Source checks: ${SECONDS}s"
build_backend() {
  local start=$SECONDS
  echo "[3/6] install parent POM and SDK artifacts"
  # Only clean SDK outputs. The root target holds the build lock and release archives.
  if [[ "$MODE" == --full ]]; then
    mvn -f "$ROOT/sdk/pom.xml" clean -Dcheckstyle.skip=true
  fi
  mvn -f "$ROOT/pom.xml" install -Dcheckstyle.skip=true
  echo "SDK: $((SECONDS - start))s"
  start=$SECONDS
  echo "[4/6] build plain backend jar"
  mvn -f "$BACK/pom.xml" clean package -Dcheckstyle.skip=true -Dspring-boot.repackage.skip=true
  echo "Backend: $((SECONDS - start))s"
}

# Standalone Maven packages a plain JAR. It does not consume the Vite output.
# Give smaller machines and constrained containers the sequential path.
if [[ "$MODE" != --full ]] && node -e '
  const os = require("node:os")
  const mem = Math.min(os.totalmem(), process.constrainedMemory?.() || Infinity)
  process.exit(os.availableParallelism() >= 4 && mem >= 12 * 1024 ** 3 ? 0 : 1)
'; then
  echo "Running frontend and backend in parallel"
  build_backend &
  backend_pid=$!
fi
echo "[1/6] prepare frontend dependencies"
(cd "$FRONT" && prepare_frontend "$MODE" "$ROOT/target/.package-cache")
if [[ -n "$backend_pid" ]]; then
  backend_status=0
  wait "$backend_pid" || backend_status=$?
  backend_pid=""
  if (( backend_status != 0 )); then exit "$backend_status"; fi
else
  build_backend
fi

assembly_start=$SECONDS
echo "[5/6] assemble distribution"
# Assemble beside the final release; the previous successful archive has already
# been preserved outside the canonical output path.
STAGING="$(mktemp -d "$ROOT/target/.dataease-package.XXXXXX")"
cleanup_package() {
  local code=$?
  if (( code != 0 )); then
    # A failed publication must not expose a partial archive/checksum pair.
    for partial in "$ARCHIVE" "$ARCHIVE.sha256"; do
      if [[ -e "$partial" || -L "$partial" ]]; then
        mv -- "$partial" "$STAGING/" || echo "Unable to isolate incomplete output: $partial" >&2
      fi
    done
    report_package_failure "$code" || true
  fi
  # If interrupted between publication renames, restore the previous directory
  # or leave its backup untouched for manual recovery.
  if [[ -e "$STAGING/previous-distribution" && ! -e "$FINAL_DIST_ROOT" ]]; then
    mv -- "$STAGING/previous-distribution" "$FINAL_DIST_ROOT" || {
      echo "Previous distribution preserved at $STAGING/previous-distribution" >&2
      return "$code"
    }
  fi
  if [[ "$code" != 0 && -e "$STAGING/previous-distribution" ]]; then
    echo "Previous distribution preserved at $STAGING/previous-distribution" >&2
    return "$code"
  fi
  rm -rf -- "$STAGING"
  return "$code"
}
trap cleanup_package EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
DIST_ROOT="$STAGING/dataease-$VERSION"
mkdir -p "$DIST_ROOT"/{bin,conf,lib,web,resources,data,logs,licenses}
cp -a "$ROOT/distribution/bin/." "$DIST_ROOT/bin/"
cp -a "$ROOT/distribution/conf/." "$DIST_ROOT/conf/"
cp -a "$FRONT/dist/." "$DIST_ROOT/web/"
[[ -d "$ROOT/mapFiles" ]] && cp -a "$ROOT/mapFiles" "$DIST_ROOT/resources/maps"
[[ -d "$ROOT/staticResource" ]] && cp -a "$ROOT/staticResource" "$DIST_ROOT/resources/static"

mapfile -t app_jars < <(find "$BACK/target" -maxdepth 1 -type f -name 'core-backend-*.jar' ! -name '*sources*' ! -name '*javadoc*' ! -name '*tests*' | LC_ALL=C sort)
[[ "${#app_jars[@]}" -eq 1 ]] || { echo "Expected exactly one plain backend jar" >&2; exit 1; }
APP_JAR="${app_jars[0]}"
cp "$APP_JAR" "$DIST_ROOT/lib/dataease-server.jar"

mvn -f "$BACK/pom.xml" dependency:copy-dependencies \
  -DincludeScope=runtime \
  -DoutputDirectory="$DIST_ROOT/lib" \
  -DexcludeArtifactIds=core-backend

# Use only the explicitly listed local vendor drivers. Never download or restore them.
# Remove Maven copies of these connector families before using the local files.
for name in "${BUILTIN_DRIVER_NAMES[@]}"; do
  family="$(sed -E 's/-[0-9].*\.jar$|\.jar$//' <<< "$name")"
  for existing in "$DIST_ROOT/lib/$family.jar" "$DIST_ROOT/lib/$family"-[0-9]*.jar; do
    [[ ! -f "$existing" ]] || rm -- "$existing"
  done
  cp -- "$DRIVER_DIR/$name" "$DIST_ROOT/lib/$name"
done
# DB2's Maven artifact uses a different basename from the original vendor file.
for existing in "$DIST_ROOT/lib"/jcc-[0-9]*.jar; do
  [[ ! -f "$existing" ]] || rm -- "$existing"
done
# Record the exact local inputs included in this release.
(cd "$DIST_ROOT/lib" && sha256sum "${BUILTIN_DRIVER_NAMES[@]}") > "$DIST_ROOT/licenses/builtin-drivers.sha256"
# Verify every declared built-in class against the assembled runtime classpath.
java --class-path "$DIST_ROOT/lib/*" "$ROOT/scripts/VerifyJdbcDrivers.java"

# Record the exact runtime JAR set. check-env.sh uses this to reject stale JARs
# left behind when a new distribution is extracted over an older installation.
find "$DIST_ROOT/lib" -maxdepth 1 -type f -name '*.jar' -printf '%f\n' | LC_ALL=C sort > "$DIST_ROOT/lib/.manifest"
(cd "$DIST_ROOT/lib" && while IFS= read -r jar; do sha256sum "$jar"; done < .manifest > .manifest.sha256)

mvn -f "$BACK/pom.xml" dependency:list -DincludeScope=runtime -DoutputFile="$ROOT/target/dependency-list.txt" -DappendOutput=false
cp "$ROOT/target/dependency-list.txt" "$DIST_ROOT/licenses/dependency-list.txt"
cp "$ROOT/distribution/README.md" "$DIST_ROOT/README.md"
cp "$ROOT/distribution/RELEASE-ACCEPTANCE.md" "$DIST_ROOT/RELEASE-ACCEPTANCE.md"
cp "$ROOT/distribution/SOURCE-CLOSEOUT.md" "$DIST_ROOT/SOURCE-CLOSEOUT.md"
{
  printf 'commit=%s\n' "$(git -C "$ROOT" rev-parse HEAD)"
  printf 'built=%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  printf 'backend=%s\n' "$(sha256sum "$DIST_ROOT/lib/dataease-server.jar" | cut -d ' ' -f1)"
  if [[ -z "$(git -C "$ROOT" status --porcelain --untracked-files=normal)" ]]; then
    printf 'worktree=clean\n'
  else
    printf 'worktree=dirty\n'
  fi
} > "$DIST_ROOT/SOURCE-REVISION"
cp "$ROOT/LICENSE" "$DIST_ROOT/LICENSE"
[[ -f "$ROOT/THIRD-PARTY-NOTICES" ]] && {
  cp "$ROOT/THIRD-PARTY-NOTICES" "$DIST_ROOT/THIRD-PARTY-NOTICES"
  cp "$ROOT/THIRD-PARTY-NOTICES" "$DIST_ROOT/licenses/THIRD-PARTY-NOTICES"
}
printf '%s\n' "$VERSION" > "$DIST_ROOT/VERSION"
chmod +x "$DIST_ROOT"/bin/*.sh

# Verify the staged layout before publishing. This does not start the application.
"$DIST_ROOT/bin/check-env.sh"
echo "Assembly and checks: $((SECONDS - assembly_start))s"
archive_start=$SECONDS
echo "[6/6] create archive"
archive_name="$(basename "$ARCHIVE")"
if command -v pigz >/dev/null; then
  tar -cf - -C "$STAGING" "dataease-$VERSION" | pigz -c > "$STAGING/$archive_name"
else
  tar -czf "$STAGING/$archive_name" -C "$STAGING" "dataease-$VERSION"
fi
( cd "$STAGING" && sha256sum "$archive_name" > "$archive_name.sha256" && sha256sum --check --strict "$archive_name.sha256" )
# Refuse to replace an existing symlink or an actual running installation.
[[ ! -L "$FINAL_DIST_ROOT" ]] || { echo "Refusing to replace symlink: $FINAL_DIST_ROOT" >&2; exit 1; }
# A clean previous build may contain an older version of the shipped config.
# Compare it with its own recorded Git revision before treating it as customized.
unmodified_target_conf() {
  if diff -qr "$ROOT/distribution/conf" "$FINAL_DIST_ROOT/conf" >/dev/null 2>&1; then
    return 0
  fi
  local previous_revision
  [[ -f "$FINAL_DIST_ROOT/SOURCE-REVISION" && ! -L "$FINAL_DIST_ROOT/SOURCE-REVISION" ]] || return 1
  previous_revision="$(sed -n 's/^commit=//p' "$FINAL_DIST_ROOT/SOURCE-REVISION")"
  [[ "$previous_revision" =~ ^[0-9a-f]{40}$ ]] || return 1
  mkdir -p "$STAGING/previous-config" || return 1
  git -C "$ROOT" archive "$previous_revision" distribution/conf | tar -x -C "$STAGING/previous-config" || return 1
  diff -qr "$STAGING/previous-config/distribution/conf" "$FINAL_DIST_ROOT/conf" >/dev/null 2>&1
}
if [[ -e "$FINAL_DIST_ROOT" ]]; then
  # Never replace a stopped instance containing user data, generated secrets,
  # custom configuration or logs. The target directory is build output only.
  if [[ -e "$FINAL_DIST_ROOT/logs/dataease.pid" ||
        -e "$FINAL_DIST_ROOT/conf/jwt-secret" ||
        -e "$FINAL_DIST_ROOT/conf/encryption-secret" ||
        -e "$FINAL_DIST_ROOT/conf/initial-user-password" ||
        -e "$FINAL_DIST_ROOT/conf/bootstrap-admin-password" ]] ||
     [[ -n "$(find "$FINAL_DIST_ROOT/data" "$FINAL_DIST_ROOT/logs" -mindepth 1 -print -quit 2>/dev/null || true)" ]] ||
     ! unmodified_target_conf; then
    echo "Existing target contains runtime state or customized configuration. Move it before packaging." >&2
    exit 1
  fi
fi
if [[ -e "$FINAL_DIST_ROOT" ]]; then mv -- "$FINAL_DIST_ROOT" "$STAGING/previous-distribution"; fi
if ! mv -- "$DIST_ROOT" "$FINAL_DIST_ROOT"; then
  [[ ! -e "$STAGING/previous-distribution" ]] || mv -- "$STAGING/previous-distribution" "$FINAL_DIST_ROOT"
  exit 1
fi
# Same filesystem: each rename is atomic. A checksum mismatch detects interruption
# between the two publication renames.
mv -f -- "$STAGING/$archive_name" "$ARCHIVE"
mv -f -- "$STAGING/$archive_name.sha256" "$ARCHIVE.sha256"
echo "Created: $ARCHIVE"
echo "Source revision:"
cat "$FINAL_DIST_ROOT/SOURCE-REVISION"
echo "Archive and checksum: $((SECONDS - archive_start))s"
# The new pair is complete. Failure of housekeeping must never roll it back.
trap - EXIT INT TERM
cleanup_package
prune_package_history "$ROOT/target"
echo "Packaging completed in ${SECONDS}s"
