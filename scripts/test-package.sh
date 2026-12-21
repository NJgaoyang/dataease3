#!/usr/bin/env bash
# Exercise the packaging orchestration with tiny local fixtures, no registry or Maven access.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
cd "$work"
mkdir -p scripts tools drivers distribution/{bin,conf} core/core-backend/target
front=core/core-frontend
mkdir -p "$front"/{src,config,public,patches,flushbonading}
cp "$root/package.sh" .
cp "$root/scripts/package-functions.sh" scripts/
echo '<dataease.version>1.2.3</dataease.version>' > pom.xml
echo 'test' > LICENSE
touch distribution/{README,RELEASE-ACCEPTANCE,SOURCE-CLOSEOUT}.md
echo 'exit 0' > distribution/bin/check-env.sh
echo 'exit 0' > scripts/test-standalone-lineage.sh
echo '[[ "$1" == --release ]]' > scripts/verify-standalone-source.sh
for file in "$root"/drivers/*.jar; do echo fixture > "drivers/${file##*/}"; done
touch "$front"/{package.json,package-lock.json,flushbonading/package-lock.json}
echo first > "$front/src/component.vue"
export CALLS="$work/calls"
cat > tools/git <<'MOCK'
#!/usr/bin/env bash
if [[ "$3" == rev-parse ]]; then printf '%040d\n' 1; fi
MOCK
cat > tools/java <<'MOCK'
#!/usr/bin/env bash
echo 'openjdk version "21.0.1"'
MOCK
cat > tools/mvn <<'MOCK'
#!/usr/bin/env bash
set -eu
case "$*" in
  -version) echo 'Apache Maven 3.9.9' ;;
  *" clean package "*)
    echo backend >> "$CALLS"
    [[ "${FAIL:-}" != backend ]]
    echo server > core/core-backend/target/core-backend-1.2.3.jar ;;
  *" clean "*)
    [[ "$2" == "$PWD/sdk/pom.xml" ]]
    echo sdk-clean >> "$CALLS" ;;
  *" install "*)
    [[ "$2" == "$PWD/pom.xml" ]]
    echo parent-and-sdk >> "$CALLS"
    [[ "${FAIL:-}" != sdk ]] ;;
  *dependency:list*) echo runtime > target/dependency-list.txt ;;
  *dependency:copy-dependencies*) ;;
  *) exit 76 ;;
esac
MOCK
cat > tools/npm <<'MOCK'
#!/usr/bin/env bash
set -eu
echo "$*" >> "$CALLS"
case "$1" in
  --version) echo 10 ;;
  ci)
    rm -rf node_modules
    mkdir -p node_modules/.bin
    touch node_modules/.bin/{eslint,vue-tsc,vite}
    chmod +x node_modules/.bin/*
    echo dependency > node_modules/data ;;
  run)
    case "$2" in
      lint:check) [[ "${FAIL:-}" != lint ]] ;;
      ts:check) [[ "$*" == *--incremental* && "${FAIL:-}" != types ]] ;;
      build:base)
        [[ "${FAIL:-}" != vite ]]
        mkdir -p dist/js
        for page in index mobile panel; do cp src/component.vue "dist/$page.html"; done
        echo helper > dist/js/div_import_0.0.0-dataease.js ;;
      *) exit 77 ;;
    esac ;;
  *) exit 78 ;;
esac
MOCK
chmod +x tools/*
export PATH="$work/tools:$PATH"
archive=dataease-1.2.3-bin.tar.gz
package_fixture() {
  : > "$CALLS"
  bash package.sh "$@" > output.log 2>&1 || { cat output.log; exit 1; }
  (cd target && sha256sum --strict --check "$archive.sha256" >/dev/null)
  tar -xOzf "target/$archive" dataease-1.2.3/web/mobile.html | cmp - "$front/src/component.vue"
  tar -xOzf "target/$archive" dataease-1.2.3/SOURCE-REVISION > revision
  grep -Eq '^built=[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$' revision
  local backend_hash
  backend_hash="$(tar -xOzf "target/$archive" dataease-1.2.3/lib/dataease-server.jar | sha256sum | cut -d ' ' -f1)"
  grep -Fxq "backend=$backend_hash" revision
  for step in lint:check ts:check parent-and-sdk backend; do grep -q "$step" "$CALLS"; done
}
package_fixture
grep -q '^ci ' "$CALLS"
package_fixture
grep -q 'Vite: verified cache hit' output.log
[[ -z "$(find target -name '.previous-package.*' -print -quit)" ]]
echo second > "$front/src/component.vue"
package_fixture
grep -q 'dependencies: verified cache hit' output.log
grep -q 'run build:base' "$CALLS"
echo damaged > "$front/dist/index.html"
package_fixture
grep -q 'run build:base' "$CALLS"
echo changed > "$front/node_modules/data"
package_fixture
grep -q '^ci ' "$CALLS"
echo patch > "$front/patches/changed.patch"
package_fixture
grep -q '^ci ' "$CALLS"
VITE_FIXTURE=1 package_fixture
grep -q 'run build:base' "$CALLS"
package_fixture --full
grep -Fxq 'sdk-clean' "$CALLS"
grep -q '^ci ' "$CALLS"
grep -q 'run build:base' "$CALLS"
mkdir target/.previous-package.Abc123
touch target/.previous-package.Abc123/keep
ln -s "$work" target/.previous-package.Link12
for step in lint types sdk backend vite; do
  if [[ "$step" == vite ]]; then echo third > "$front/src/component.vue"; fi
  if FAIL="$step" bash package.sh > output.log 2>&1; then echo "Unexpected success: $step"; exit 1; fi
  [[ ! -e "target/$archive" && ! -e "target/$archive.sha256" ]]
  [[ -n "$(find target/.previous-package.* -name "$archive" -print -quit)" ]]
  package_fixture
  [[ -z "$(find target/.previous-package.* -name "$archive" -print -quit)" ]]
done
[[ -f target/.previous-package.Abc123/keep && -L target/.previous-package.Link12 ]]
echo 'Packaging cache, archive and failure recovery checks passed.'
