#!/usr/bin/env bash
# Sourced by package.sh while holding the checkout's build lock.

# Only remove the exact archive/checksum pairs produced by the old mktemp layout.
# Never traverse links or recursively delete a directory with unexpected contents.
prune_package_history() (
  local target="$1" dir archive name checksum count=0 LC_ALL=C
  local -a entries
  shopt -s nullglob dotglob
  for dir in "$target"/.previous-package.??????; do
    [[ -d "$dir" && ! -L "$dir" && "${dir##*/}" =~ ^\.previous-package\.[a-zA-Z0-9]{6}$ ]] || continue
    entries=("$dir"/*)
    [[ ${#entries[@]} == 2 ]] || continue
    archive="${entries[0]}"
    name="${archive##*/}"
    [[ "$name" =~ ^dataease-[A-Za-z0-9][A-Za-z0-9._-]*-bin\.tar\.gz$ ]] || continue
    [[ -f "$archive" && ! -L "$archive" && -f "$archive.sha256" && ! -L "$archive.sha256" ]] || continue
    IFS= read -r checksum < "$archive.sha256" || continue
    [[ "${checksum:0:64}" =~ ^[[:xdigit:]]{64}$ && "${checksum:64}" == "  $name" ]] || continue
    rm -- "$archive" "$archive.sha256" && rmdir -- "$dir" || {
      echo "Could not clean previous package in $dir" >&2
      continue
    }
    count=$((count + 1))
  done
  echo "Removed $count previous package(s)."
)

# Hash actual inputs, including untracked files, mode bits and symlink destinations.
# Normalize timestamps so a fresh checkout of identical files can reuse the cache.
package_digest() {
  LC_ALL=C tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner \
    --anchored -cf - "$@" | sha256sum | cut -d' ' -f1
}

frontend_inputs() {
  package_digest --exclude=./node_modules --exclude=./dist --exclude=./flushbonading/node_modules \
    --exclude=./flushbonading/demo.html --exclude=./.build-quality-report.json --exclude=./tests \
    --exclude=./components.d.ts --exclude=./.eslintcache --exclude=./.stylelintcache .
}

module_digest() {
  package_digest --exclude=node_modules/.vite --exclude=node_modules/.cache node_modules
}

prepare_frontend() {
  local mode="$1" cache="$2" deps tree inputs output start node_id npm_id
  start=$SECONDS
  local -a install_inputs=(package.json package-lock.json patches)
  local config
  for config in .npmrc .eslintrc.js .eslintignore .editorconfig prettier.config.js stylelint.config.js; do
    [[ ! -f "$config" ]] || install_inputs+=("$config")
  done
  [[ ! -L "$cache" && ! -L node_modules && ! -L dist ]] ||
    { echo "Refusing symlinked build directories" >&2; exit 1; }
  mkdir -p "$cache"
  node_id="$(node -p '[process.version,process.platform,process.arch,process.versions.modules].join(":")')"
  npm_id="$(npm --version)"
  deps="$(package_digest "${install_inputs[@]}")"
  deps="$(printf '%s\n' "$node_id" "$npm_id" "$deps" | sha256sum | cut -d' ' -f1)"
  tree=""
  if [[ "$mode" != --full && -f "$cache/deps" && -d node_modules &&
        -x node_modules/.bin/vite && -x node_modules/.bin/vue-tsc && -x node_modules/.bin/eslint &&
        "$(<"$cache/deps")" == "$deps "* ]]; then
    tree="$(module_digest)"
  fi
  if [[ -n "$tree" && "$(<"$cache/deps")" == "$deps $tree" ]]; then
    echo "Frontend dependencies: verified cache hit"
  else
    echo "Frontend dependencies: clean install"
    rm -f -- "$cache/deps" "$cache/web" "$cache/types.tsbuildinfo"
    npm ci --include=dev --no-audit --no-fund --prefer-offline
    [[ -x node_modules/.bin/vite && -x node_modules/.bin/vue-tsc && -x node_modules/.bin/eslint ]] ||
      { echo "Incomplete frontend toolchain" >&2; exit 1; }
    tree="$(module_digest)"
    printf '%s %s\n' "$deps" "$tree" > "$cache/deps"
  fi
  echo "Dependencies: $((SECONDS - start))s"

  echo "[2/6] check and build frontend"
  inputs="$(frontend_inputs)"
  start=$SECONDS
  npm run lint:check
  echo "ESLint: $((SECONDS - start))s"
  start=$SECONDS
  NODE_OPTIONS=--max_old_space_size=8192 npm run ts:check -- --incremental --tsBuildInfoFile "$cache/types.tsbuildinfo"
  echo "TypeScript: $((SECONDS - start))s"

  start=$SECONDS
  local env_hash
  env_hash="$(node -e '
    const keys = Object.keys(process.env).filter(k => /^(VITE_|NODE_ENV$|BROWSERSLIST|DATAEASE_BUILD_REPORT$)/.test(k)).sort()
    console.log(require("node:crypto").createHash("sha256").update(JSON.stringify(keys.map(k => [k, process.env[k]]))).digest("hex"))
  ')"
  local key="$deps $tree $inputs $env_hash"
  [[ "$inputs" == "$(frontend_inputs)" ]] || {
    echo "Frontend changed during checks. Run packaging again." >&2
    exit 1
  }
  if [[ -n "$(find src public config -type l -print -quit)" ]]; then
    # The content of external symlink targets is not represented in the tar digest.
    rm -f -- "$cache/web"
  fi
  if [[ "$mode" != --full && "${DATAEASE_BUILD_REPORT:-}" != 1 && -f "$cache/web" &&
        "$(<"$cache/web")" == "$key "* && -d dist && ! -L dist &&
        -s dist/index.html && -s dist/mobile.html && -s dist/panel.html &&
        -s dist/js/div_import_0.0.0-dataease.js && -z "$(find dist -type l -print -quit)" ]]; then
    output="$(package_digest dist)"
    if [[ "$(<"$cache/web")" == "$key $output" ]]; then
      echo "Vite: verified cache hit ($((SECONDS - start))s)"
      return
    fi
  fi
  rm -f -- "$cache/web"
  npm run build:base
  [[ -s dist/index.html && -s dist/mobile.html && -s dist/panel.html &&
     -s dist/js/div_import_0.0.0-dataease.js ]] || { echo "Incomplete frontend output" >&2; exit 1; }
  output="$(package_digest dist)"
  [[ "$inputs" == "$(frontend_inputs)" ]] || {
    echo "Frontend changed during build. Run packaging again." >&2
    exit 1
  }
  printf '%s %s\n' "$key" "$output" > "$cache/web"
  echo "Vite and flush: $((SECONDS - start))s"
}
