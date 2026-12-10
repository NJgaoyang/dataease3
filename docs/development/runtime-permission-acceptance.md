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
  three independent export bits; grant and revoke on the same session.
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
code, and elapsed milliseconds. Expected denial must be HTTP 403 with a
permission/not-found business code; a route-not-found 404, validation error,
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
