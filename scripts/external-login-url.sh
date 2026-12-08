#!/usr/bin/env bash
set -euo pipefail
if [[ $# != 1 ]]; then echo "Usage: $0 MOBILE" >&2; exit 2; fi
: "${DATAEASE_SSO_SECRET:?Set DATAEASE_SSO_SECRET to the server shared secret}"
export DATAEASE_SSO_SECRET
BASE_URL="${DATAEASE_BASE_URL:-http://127.0.0.1:8100}"
for cmd in python3 curl jq; do
    command -v "$cmd" >/dev/null 2>&1 || { echo "Missing dependency: $cmd" >&2; exit 2; }
done
BODY=$(python3 - "$1" <<'PY'
import hashlib, hmac, json, os, re, sys, time
mobile = sys.argv[1]
if not re.fullmatch(r"\+?[0-9]{7,20}", mobile):
    sys.exit("Invalid mobile account")
timestamp = str(time.time_ns() // 1_000_000)
secret = os.environ["DATAEASE_SSO_SECRET"].encode("utf-8")
if len(secret) < 32:
    sys.exit("SSO secret must contain at least 32 UTF-8 bytes")
sign = hmac.new(secret, (mobile + "\n" + timestamp).encode("utf-8"), hashlib.sha256).hexdigest()
print(json.dumps({"mobile": mobile, "timestamp": timestamp, "sign": sign}))
PY
)
RESPONSE=$(curl --silent --show-error --fail --connect-timeout 5 --max-time 15 \
    -X POST "${BASE_URL%/}/de2api/tpa/wechat-mini-app/url" \
    -H "Content-Type: application/json" -H "X-DE-Error-Contract: 2" \
    --data-binary "$BODY")
if ! URL=$(jq -er 'select(.code == 0 or .code == "0") | .data.url | strings | select(length > 0)' <<< "$RESPONSE"); then
    echo "Failed to obtain SSO URL" >&2
    exit 1
fi
printf '%s\n' "$URL"
