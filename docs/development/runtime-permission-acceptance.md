# Standalone runtime permission acceptance

Use only on a test installation. This script targets the installed service at
`http://127.0.0.1:8100/de2api/`, independently of the source build.

```bash
cd /root/dataease3
set -o pipefail
python3 scripts/verify-permissions.py --write-tests 2>&1 | tee /tmp/dataease-permissions-acceptance.log
```

Enter a system administrator account and password once at the prompt. No
password, session token, datasource configuration or returned business data is
printed or written to the repository. Test users use server-issued temporary
credentials and rotate them through the normal authentication API.

## Coverage

* Anonymous and invalid-session denial.
* Actual system administrator and independently logged-in custom role.
* Organization administrator when the current organization already has an
  enabled administrator (to respect last-administrator deletion protection).
* A second temporary organization; global system-admin read versus local custom
  and org-admin isolation.
* PANEL, SCREEN, DATASET and DATASOURCE grant matrix: READ, USER, MANAGE, AUTH,
  three independent export bits for supported resource types; grant and revoke on the same session. Datasource and menu grants do not persist independent export bits.
* Real list visibility, published and draft canvas reads, metadata updates,
  copy denial, share-management access, unauthorized deletion and self-grant denial.
* Denial of direct existing dataset metadata/policy reads by the ungranted test
  role. No existing dataset policies are modified.
* A disposable SQL dataset on a usable existing StarRocks connection, using a
  fixed constant SELECT/UNION ALL returning (A,alpha), (B,beta). No table creation
  or data writes in StarRocks. The script compares actual enum values before and
  after row restrictions and column prohibitions, including administrator
  exemption against directly targeted rules.
* Session revocation and cleanup.

The SQL fixture automatically selects a StarRocks connection visible to the
system administrator. If necessary, specify a connection in the active
organization using `--starrocks-id ID`. If the necessary datasource or
removable org-admin fixture is unavailable, the run records SKIP/INCOMPLETE
rather than silently declaring success.

## Interpreting results

Each check records its expected authorization outcome, HTTP status, business
code, and elapsed milliseconds. Resource-level expected denial must be HTTP 403 with a
permission/not-found business code. Explicit menu-gate checks can also accept an empty HTTP 403; object checks cannot. The test role receives dataset/source menu access separately from business-resource grants; a route-not-found 404, validation error,
server failure or version conflict is not credited as an authorization pass.
Failures require investigation, including possible fixture/API contract errors.

Exit codes: 0 all implemented requested checks passed; 1 at least one assertion
failed; 2 incomplete without a failed assertion. `--public-only` runs the
unauthenticated smoke tests without login or writes. A failed setup is not a
successful permission acceptance.

Resources and accounts are randomly prefixed `__DE_RBAC_`. The finally block
deletes only recorded fixture IDs, in dependency order, and closes sessions.
Failed cleanup is explicitly logged as RETAINED FIXTURE; inspect these before
another run. Abnormal termination or a lost response during a write may require
manual cleanup by that unique prefix. The script does not alter pre-existing
grants or business resources.

Actual chart drill/linkage, binary exports and public visitor link restrictions,
browser rendering, simultaneous users under load and long-run stability are not
covered by this script. Source regression tests remain separate from HTTP
acceptance. Do not treat passing authorization checks as proof of complete
business or production security.


## Build isolation

The live Python script does not compile source. For Java regression tests use
the same build lock as the production packaging script:

```bash
bash scripts/with-build-lock.sh mvn -o -f core/core-backend/pom.xml test -Dcheckstyle.skip=true
```

Run production packaging directly with `bash package.sh` (it acquires the
lock itself). Do not wrap it again or run unguarded Maven commands against the
same checkout while packaging is active. Raw Maven commands do not acquire
the lock automatically. Concurrent compilation/cleaning can remove class
files from under Surefire and produce misleading Mockito or class-loading
failures. Do not delete the lock file while builds may be active.

## Extended permission-chain suite (16 scenarios)

The original matrix remains the default. Add `--extended` to execute the
new fixture-based suite after the row and column permission checks:

```bash
cd /root/dataease3
set -o pipefail
python3 -B scripts/verify-permissions.py --write-tests --extended \
  2>&1 | tee /tmp/dataease-permissions-extended.log
```

All charts and policies belong to the same disposable constant-SQL dataset.
The extended dataset returns A/alpha/G and B/beta/G. The second custom role
has an independent B-only policy. No existing resource grants are changed.
The parent script cleans the fixture reports, users, roles and dataset; the
extended suite additionally cleans its calculated fields, export tasks and
public share. An interrupted write or a lost response can still require
manual cleanup of its prefixed fixtures.

| ID | Automated scenario | Evidence / limitation |
|---|---|---|
| 01 | Chart row/column policy | Published chart, exact table rows, hidden field omitted, client user override |
| 02 | Batch chart isolation | Mixed allowed/denied item, same request as admin and custom |
| 03 | Linkage | Actual linkage-filter A/B/hidden field and same/foreign canvas linkage metadata |
| 04 | Drill | Actual visible hierarchy drill, drill field enumeration, prohibited next axis |
| 05 | Detail | Actual table rows and raw field lookup, foreign chart identity |
| 06 | Calculated fields | Formula validation plus persisted visible/hidden dependencies and actual chart queries |
| 07 | XLSX | Normal asynchronous export task, download ticket, parsed workbook header/rows, revoked ticket |
| 08 | CSV | Source capability check; current export implementation is XLSX-only. N/A, not a passed CSV download |
| 09 | Share visitor | Actual public token for restricted creator, rows/columns, export/edit/foreign report denial |
| 10 | Share expiry/revoke | Absolute past expiry, old token rejection, active removal and reissue rejection |
| 11 | Mobile SSO | Optional real signed token and URL/ticket exchange, replay, identity and chart result comparison |
| 12 | Copy | Copy/save/publish, independent chart IDs and ACL, query after explicit grant |
| 13 | Policy change during delivery | Undelivered progressive batch, other-session handle denial, revoke before poll, no stale rows |
| 14 | Concurrent users | Same chart request with two independently authenticated A/B roles, actual results and p95 |
| 15 | Browser | Optional real UI login, report preview and read-only/manage buttons; Chromium required |
| 16 | Soak | Optional bounded repeated A/B queries with exact results, elapsed duration and latency |

Scenario 13 checks stale delivery after a permission change; the live race
does not guarantee that the JDBC statement was still executing at the exact
moment of revocation. Deterministic ordering remains covered separately by
the Java policy-guard and batch regression tests.

The script prints a separate `COVERAGE 01..16` ledger and
`EXTENDED SUMMARY`. A required fixture failure is not a pass. Optional
scenarios not requested or unavailable remain SKIP and the script returns
incomplete (exit 2 if no failures). Scenario 08 remains N/A on the current
XLSX-only release; if CSV support is detected it becomes incomplete until
a format-specific live test exists.

To include SSO, browser controls and a five-minute sustained workload:

```bash
python3 -B scripts/verify-permissions.py --write-tests --extended \
  --sso --browser --workers 4 --soak-seconds 300 \
  2>&1 | tee /tmp/dataease-permissions-full.log
```

The SSO flag prompts for the configured app ID and secret without echoing
the secret. It never reads configuration secrets or commits credentials.
The browser flag requires `tests/browser/node_modules/@playwright/test`
and a working Playwright Chromium installation. Install these separately
if needed, using `npm ci --prefix tests/browser` and
`(cd tests/browser && npx playwright install chromium)` on an authorized
test host. The browser helper consumes the disposable user's credentials
only via stdin and creates no persistent authentication state or trace.
No browser dependency is silently downloaded by the acceptance script.

Use 2–16 workers and 0–86400 seconds. For example, a 24-hour permission
soak uses `--soak-seconds 86400`; run only on an isolated test server.
A five-minute run is not a 24-hour acceptance. Session expiry, failed
requests or unexpected results fail the workload rather than being ignored.
The soak is a permission/query check, not a heap/GC or infrastructure SLA
certification.

Offline harness verification (does not authenticate or touch the database):

```bash
python3 -B scripts/test-permission-extended.py
node --check tests/browser/permission-live.mjs
```
