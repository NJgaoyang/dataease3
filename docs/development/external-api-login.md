# External API sign-in (SSO)

## Enablement

Standalone distribution defaults to enabled; explicitly set DATAEASE_SSO_ENABLED=false to disable it. No shared secret is shipped: requests remain denied without a valid configured secret. Configure the standalone server's conf/application.yml (merge into the existing dataease section, not a second dataease key):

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

The server issues its ordinary session-backed JWT, so existing expiration/refresh, revocation, audit, RBAC, organization membership and row/column policy apply. The login audit includes the successful user's identity and endpoint. The URL ticket does not create a session until redeemed. Nonces and ticket hashes are persisted in a new metadata table with automatic expiry cleanup. Existing standalone databases acquire the new table through the startup schema lifecycle; fresh databases include it in the generated baseline.

## API

All requests POST JSON under /de2api/tpa/wechat-mini-app. Token and URL calls require X-DE-SSO-App-Id and a signed body:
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
    if result["code"] != 0:
        raise RuntimeError("DataEase sign-in failed")
    return result["data"]

# account must come from the external application's authenticated user.
# login(account) -> token, exp (epoch milliseconds), expiresIn (seconds)
# login(account, "url", "/preview?dvId=123") -> url, expiresIn
```

Token response: {"code":0,"msg":"success","data":{"token":"JWT","exp":1796630400000,"expiresIn":3600}} (example values only; actual TTL uses server settings). Use the raw token in the existing DataEase authentication header (X-DE-TOKEN). Do not append the JWT to a URL.

URL response: {"code":0,"msg":"success","data":{"url":"https://bi.example.com/#/authorization?ticket=ONE_TIME_TICKET","expiresIn":60}}. Open this link in the user's browser/WebView. The SPA removes the ticket from the address bar and POSTs {"ticket":"..."} to /exchange. The server consumes it atomically, revalidates the user and organization, and returns the normal session token and a local redirectUrl. Desktop/mobile routes share the same exchange flow. If the requested route is not supported on mobile, the mobile home page is used. A ticket may be redeemed only once, and its lifetime starts when issued. Request a new signed URL if it expires. A signed request with a rejected account still consumes its nonce.

The browser exchanges only a one-time ticket; the direct token endpoint is for API use. No visual changes to the original login page. This is compatible with the Datart-style workflow, but not its legacy unkeyed signature.

## Validation

SDK common install, standalone backend test suite and focused frontend tests:
```bash
mvn -f sdk/pom.xml -pl common -am install -Dcheckstyle.skip=true
mvn -f core/core-backend/pom.xml -Pstandalone -Dcheckstyle.skip=true test
(cd core/core-frontend && node --test tests/external-login/regression.cjs tests/auth-session-scope/regression.cjs)
```

Production packaging and live browser/real account verification are separate.
