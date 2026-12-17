# External API sign-in (SSO)

## Enablement

Standalone distribution defaults to enabled; explicitly set DATAEASE_SSO_ENABLED=false to disable it. Requests remain denied without a valid configured secret. Override any packaged development/default secret with a fresh deployment-specific secret before exposing SSO through Nginx. Configure the standalone server's conf/application.yml (merge into the existing dataease section, not a second dataease key):

```yaml
dataease:
  sso:
    enabled: true
    app-id: external-system
    secret: ${DATAEASE_SSO_SECRET:}
    web-base-url: https://bi.example.com
    timestamp-tolerance-seconds: 300
    ticket-expire-seconds: 60
```

Set DATAEASE_SSO_SECRET in the server process environment to a securely generated random secret of at least 32 UTF-8 bytes (for example openssl rand -hex 32). Use the same secret only in the trusted external server. Never distribute it to a browser or mini-app. The external server must verify its own user's identity and derive the account from that authenticated identity, not a caller-supplied arbitrary mobile. Use HTTPS and restrict/rate-limit the token and URL endpoints at the reverse proxy. This version supports one configured application ID. The web base URL is mandatory for the URL endpoint and must be the trusted deployment URL, including any context path. It is never derived from forwarded headers.

All accounts are matched against the existing DataEase login account (core_user.account), not the phone column. The request account is a 7–20 digit mobile number, optionally prefixed with +, and must exactly match the stored account. No user is created automatically. Disabled/locked users, missing default organizations/memberships, system administrators, forced-password-change users and users subject to local MFA are denied. Local login remains unchanged. Newly created users with an initial password must first complete normal password setup. System-wide MFA must not be disabled simply to enable SSO; those users must use the normal authentication process.

The server issues its ordinary session-backed JWT, so existing expiration/refresh, revocation, audit, RBAC, organization membership and row/column policy apply. The login audit includes the successful user's identity and endpoint. The URL ticket does not create a session until redeemed. Nonces, simple signature replay hashes and ticket hashes are persisted in the existing external login metadata table with automatic expiry cleanup. Existing standalone databases acquire the new table through the startup schema lifecycle; fresh databases include it in the generated baseline.

## API — simple report-list URL (recommended for single trusted partner)

POST /de2api/tpa/wechat-mini-app/url with Content-Type: application/json and only these three string fields:

```json
{"mobile":"13800138001","timestamp":"1796630400000","sign":"<64 lowercase hex characters>"}
```

Generate the timestamp at request time. The exact UTF-8 signature input is mobile + LF + timestamp, with no final newline. Compute lowercase hex HMAC-SHA256 using the configured SSO secret as UTF-8 text (do not hex-decode it). No app ID header, nonce or redirectUrl is sent. This mode is accepted only by /url, never /token; it always redirects to /index?miniProgram=1. Partial/mixed full-protocol parameters are not a fallback to the simple mode. The timestamp must be within 60 seconds of server time in either direction. The verified signature is reserved atomically and persistently in a separate replay namespace, irrespective of hex case, before account lookup. Reservation lasts until the signed timestamp plus 60 seconds (inclusive), so even a future-dated accepted request cannot replay after cleanup. Each new request must have a new timestamp for the same account; after a failed or expired request generate a fresh timestamp and signature.

Both signing modes use the same `/url` response. A trusted backend can call the helper with the authenticated account.

```bash
export DATAEASE_BASE_URL=https://bi.example.com
# Set DATAEASE_SSO_SECRET securely to the deployment's shared secret first.
bash scripts/external-login-url.sh 13800138001
```

The script prints only the returned URL on success. Never expose the signing secret to the mini program. The trusted caller must authenticate its user and enforce account access before signing. A single shared key grants the ability to request SSO for any eligible account; restrict the endpoint to trusted servers, rate-limit it and rotate the default secret before external use.

## Response from POST /de2api/tpa/wechat-mini-app/url

Both the simple and full signed requests now return exactly three fields. Callers must check HTTP status and the boolean `success`, then use the string in `data` directly. Migrate callers that read `code`, `data.url` or `data.expiresIn` before deploying. The ticket still expires according to the server configuration.

HTTP 200

```json
{"success":true,"data":"https://bi.example.com/#/authorization?ticket=ONE_TIME_TICKET","message":""}
```

HTTP 401 or 403 with the default Simplified Chinese message

```json
{"success":false,"data":null,"message":"获取报表数据失败, 权限不足"}
```

Errors retain their HTTP status. A missing default organization can return 404 under error contract 2 with the same denial message. A malformed JSON request returns 400 and an unexpected server failure returns 500. Both return `success: false`, `data: null` and a localized message. A successful URL response confirms ticket issuance only. The report list still applies the user's access permissions after sign-in.

## API — full signed protocol

All requests POST JSON under /de2api/tpa/wechat-mini-app. The full token and URL calls require X-DE-SSO-App-Id and a signed body:
- mobile: login account
- timestamp: current Unix epoch milliseconds as a 13-digit string
- nonce: cryptographically random 16–128 URL-safe ASCII characters; use a new value for every request
- sign: 64-character hexadecimal HMAC-SHA256
- redirectUrl: optional local SPA path for /url; omit or empty for /token

Signature input is UTF-8, seven newline-separated fields with no trailing newline *except* that an empty last field naturally follows the final separator:
v1, app ID, action (token or url), mobile, timestamp, nonce, redirectUrl (empty if omitted).
Never use an unkeyed hash or reuse a nonce. Valid timestamp skew is limited to 30–300 seconds; ticket expiry is limited to 10–120 seconds.

Example Python integration, executed on the trusted external backend:

```python
import hashlib, hmac, os, secrets, time, requests

def login(account, action="token", redirect=""):
    app_id = "external-system"
    secret = os.environ["DATAEASE_SSO_SECRET"]
    timestamp = str(int(time.time() * 1000))
    nonce = secrets.token_urlsafe(24)
    canonical = "\n".join(["v1", app_id, action, account, timestamp, nonce, redirect])
    signature = hmac.new(secret.encode("utf-8"), canonical.encode("utf-8"), hashlib.sha256).hexdigest()
    response = requests.post(
        "https://bi.example.com/de2api/tpa/wechat-mini-app/" + action,
        headers={"X-DE-SSO-App-Id": app_id, "X-DE-Error-Contract": "2"},
        json={"mobile": account, "timestamp": timestamp, "nonce": nonce,
              "sign": signature, "redirectUrl": redirect},
        timeout=10,
    )
    response.raise_for_status()
    result = response.json()
    if action == "url":
        url = result.get("data")
        if result.get("success") is not True or not isinstance(url, str) or not url:
            raise RuntimeError("DataEase sign-in URL unavailable")
        return url
    if result["code"] != 0:
        raise RuntimeError("DataEase sign-in failed")
    return result["data"]

# account must come from the external application's authenticated user.
# login(account) -> token, exp (epoch milliseconds), expiresIn (seconds)
# login(account, "url", "/preview?dvId=123") -> one-time URL string
```

Token response: {"code":0,"msg":"success","data":{"token":"JWT","exp":1796630400000,"expiresIn":3600}} (example values only; actual TTL uses server settings). Use the raw token in the existing DataEase authentication header (X-DE-TOKEN). Do not append the JWT to a URL.

Open the URL from `data` in the user's browser or WebView. The SPA removes the ticket from the address bar and POSTs {"ticket":"..."} to /exchange. The server consumes it atomically, revalidates the user and organization, and returns the normal session token and a local redirectUrl. Desktop/mobile routes share the same exchange flow. If the requested route is not supported on mobile, the mobile home page is used. A ticket may be redeemed only once, and its lifetime starts when issued. Request a new signed URL if it expires. A signed request with a rejected account still consumes its nonce or simple signature reservation. Both `/token` and `/exchange` keep the standard `code/msg/data` response.

The browser exchanges only a one-time ticket; the direct token endpoint is for API use. No visual changes to the original login page. This is compatible with the Datart-style workflow, but not its legacy unkeyed signature.

## Validation

SDK common install, standalone backend test suite and focused frontend tests:
```bash
mvn -f sdk/pom.xml -pl common -am install -Dcheckstyle.skip=true
mvn -f core/core-backend/pom.xml -Pstandalone -Dcheckstyle.skip=true test
(cd core/core-frontend && node --test tests/external-login/regression.cjs tests/auth-session-scope/regression.cjs)
```

Production packaging and live browser/real account verification are separate.
