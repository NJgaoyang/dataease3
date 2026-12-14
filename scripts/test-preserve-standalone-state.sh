#!/usr/bin/env bash
set -euo pipefail
helper="$(dirname "$0")/preserve-standalone-state.sh"
tmp="$(mktemp -d)"
trap 'rm -rf -- "$tmp"' EXIT
unset DATAEASE_SECURITY_JWT_SECRET DATAEASE_SECURITY_ENCRYPTION_SECRET
old="$tmp/old instance"
new="$tmp/new instance"
mkdir -p "$old"/{conf,data/upload,logs} "$new"/{conf,data,logs}
printf 'sso: {enabled: true}\n' > "$old/conf/application.yml"
printf 'template\n' > "$new/conf/application.yml"
printf 'document\n' > "$old/data/upload/example"

expect_rejection() {
  if bash "$helper" "$old" "$new" 2>/dev/null; then
    echo "Unexpected success: $1" >&2
    exit 1
  fi
  grep -qx template "$new/conf/application.yml"
}

expect_rejection "missing signing key"
printf 'fixture-a\n' > "$old/conf/jwt-secret"
printf 'fixture-b\n' > "$old/conf/encryption-secret"
printf '{}\n' > "$old/conf/share-secret.json"
touch "$old/logs/dataease.pid"
expect_rejection "running instance"
rm "$old/logs/dataease.pid"
ln -s "$old/conf/encryption-secret" "$new/conf/encryption-secret"
expect_rejection "linked destination"
rm "$new/conf/encryption-secret"
touch "$new/conf/jwt-secret"
expect_rejection "existing key"
rm "$new/conf/jwt-secret"
touch "$new/data/existing"
expect_rejection "existing data"
rm "$new/data/existing"

bash "$helper" "$old" "$new"
for file in application.yml jwt-secret encryption-secret share-secret.json; do
  cmp "$old/conf/$file" "$new/conf/$file"
  [[ "$(stat -c %a "$new/conf/$file")" == 600 ]]
done
cmp "$old/data/upload/example" "$new/data/upload/example"
[[ ! "$old/data/upload/example" -ef "$new/data/upload/example" ]]
echo "PASS: standalone upgrade preserves configuration, secrets and data."
