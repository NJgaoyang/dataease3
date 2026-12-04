# Standalone release acceptance (local only)

This is a checklist, not evidence of passing tests. Use isolated metadata databases and a
read-only StarRocks test datasource. Never point first-start schema initialization at production.

| Step | Procedure | Required evidence |
| --- | --- | --- |
| Source scope | bash scripts/verify-standalone-source.sh | Exit 0; inspect any missing-input notices |
| Offline lineage smoke | bash scripts/test-standalone-lineage.sh | JDK 21; 8 SQL-template checks pass; no external dependencies |
| Resolve frontend locks | `package.sh` prepares missing locks automatically; `bash scripts/generate-frontend-locks.sh --check` | Both locks match package manifests; review and commit for reproducibility |
| Check locks | bash scripts/generate-frontend-locks.sh --check | Exit 0 |
| Build and test | `bash package.sh` | SDK/backend test reports, frontend build, production tar and checksum; no metadata database needed during build |
| First startup | Extract into a fresh directory; configure an empty MySQL 8 metadata database; run bin/start.sh and bin/status.sh | RUNNING and READY; generated data/schema/mysql8-baseline.sql |
| Review schema | Review generated DDL as diagnostic/maintenance output | No destructive DDL; no copy or second package build required |
| Built-in JDBC inputs | 11 local vendor JARs in `drivers/`; Maven MySQL/H2/SQLite dependencies; `VerifyJdbcDrivers.java` during `package.sh` | All 14 driver classes load, dependency graph has no duplicate driver families, vendor redistribution terms reviewed and each supported datasource is tested |
| Build inputs | `bash scripts/verify-standalone-source.sh --release` (also called by package.sh after preparation) | Exit 0; source and frontend lockfiles verified; Maven dependencies checked during build |
| Repeatable initialization | Extract the same production TAR into a clean directory and start against another empty MySQL 8 database; restart | Successful initialization and subsequent validation, no unexpected DDL |
| Community regression | Local login, password rotation, dashboards, screens, datasets, datasource, sharing (spreadsheet is removed) | Expected behavior and no browser/backend errors |
| Permission regression | Ordinary user, org admin, system admin, cross-org denial, revoked session, row/column masks, export and share revocation | Allowed requests succeed; forbidden requests fail; no stale data |
| Lineage regression | StarRocks table/view, dataset, chart, dashboard and screen relationships | Correct authorized resource relationships, no field-lineage UI or endpoints, no data execution |
| Removed features | Plugin management and removed external login endpoints | Not exposed; original community login and built-in drivers still work |
| Dependency review | mvn -f core/core-backend/pom.xml dependency:tree and dependency:analyze | Review reflective, JDBC and Spring dependencies manually before removal |

Archive checksum, reports, startup logs and screenshots should identify the exact source commit.
Record pass/fail for each step; do not treat code changes, a generated script, or a successful
package alone as production acceptance.

For reproducible release debugging, preserve `SOURCE-REVISION` from the extracted archive. If it reports a dirty checkout, the commit hash alone is not sufficient to reproduce the package. The offline smoke checks run before dependency installation during packaging; they are not a substitute for the full regression suite.

The standalone cache regression is Ehcache-only. Do not provide Redis or use the removed Redis regression entry points. The existing AI regression runner now invokes the standalone admission constructor; this does not certify retained AI or chart features until they run in the actual environment.

Before resolving or compiling dependencies, review the source-closeout inventory in `SOURCE-CLOSEOUT.md` and run the whole-checkout source scan. If a retained community compatibility contract still references a removed implementation, correct that reference and repeat the scan. Do not reinstate external authentication or Redis merely to make an obsolete fixture compile.

## Multi-user and query acceptance gates

- Edit a dashboard without saving. Wait through multiple permission heartbeats and token refreshes. No silent navigation; a permission change blocks old data and allows identity-bound local draft recovery after revalidation. Check another account cannot restore that draft.
- In two organizations, use the same role name and distinct data sources/datasets. Test direct IDs, folder moves, chart binding, copy, publish, application import/export, permission authoring and download tickets. Administrator writes must use the selected organization; owner/role/whitelist grants cannot cross it.
- Compare ordinary users and admin for identical dashboard filters, drill-down, field enum and detail exports. Masked values cannot be used as unrestricted selector/sort/search keys. Row and column policy authorization does not grant raw unrestricted query access.
- Anonymous links must be created by a restricted non-system-admin user. Existing administrator-created links must be revoked or recreated by a properly scoped account. Test revocation, expiry and unpublish against open viewers and outstanding downloads.
- Compare Datart and DataEase on the same StarRocks FE, SQL, row count, filter and hardware: record cold/warm p50/p95 at 1, 5 and 20 concurrent users, pool wait, execution, read/serialization time, FE query count and heap. Do not certify a speed-up without measurements. Browser cancellation must discard obsolete results; check whether the JDBC driver actually stops the server query. Never share cached results between different permission identities.
- Re-run package.sh and all backend/frontend tests locally, then inspect the above acceptance evidence before production rollout. No tests or benchmark are claimed passed by this checklist.

## Optional StarRocks SQL reuse

In the installed `conf/application.yml`, leave `dataease.query.reuse.enabled: false`
until the local build and permission regression pass. Then benchmark with
`enabled: true`, `ttl-ms: 0` (only in-flight reuse); separately evaluate a short
TTL, at most 3000 ms, if the freshness requirement permits it. Restart after changing
configuration. Only eligible direct SELECT queries in authenticated chart requests
participate. Each caller must still compile its own authorized SQL and recheck the
policy/session before returning the result. Links, proxy sessions, preview deadlines,
Excel exports and multi-source queries do not participate. A coalesced caller falls
back to its own execution if the leader fails, is cancelled, exceeds the result cap
or does not complete within two seconds. Check raw SQL count in StarRocks and never
enable reuse to conceal a correctness or authorization problem.

Additional gates:
- Copy dashboard and screen with nested groups/tabs, multiple filter bindings and literal text that happens to equal a chart ID; validate linkage, jump, filter values and destination permissions.
- During the undo/redo suppression window, edit a dashboard and trigger security recovery; confirm the draft is durable before navigation and a failed write prevents navigation.
- With reuse enabled, compare different users/orgs/sessions/revisions and parameter types; verify the actual SQL and independently returned results. Cancel a leading query with a concurrent follower, cancel before pool acquisition, and ensure the follower either completes independently or observes its own cancellation.

Field-level lineage services, projection cache entity, workbook/formula scanners and their tests have been removed. Fresh schemas do not create the old derived projection table. Existing installations may retain an unused old table; no automatic destructive DDL is executed. Ordinary Excel datasource import/export and SQL field authorization are not removed.

## Scoped policy and structural copy regression

- Keep an unsaved canvas on dataset A open while modifying row/column policies or leaf ACLs on unrelated dataset B. Verify that scoped chart responses and heartbeats keep the editor mounted. Repeat with an actual A policy change, folder/role changes, or a revoked session: old rendered data must be hidden and never accepted again.
- Disconnect the network during a heartbeat and reconnect without a session or scoped policy change. The editor must resume without reload. Repeat while revoking access or rotating the session: no automatic unhide. Verify that pending local draft writes survive recovery.
- Paste multiple charts and filters in a single batch, including nested tabs and screens; verify query binding map keys and cascade query IDs are mapped exactly once, while field/dataset IDs, filter values and labels remain unchanged.
- Import an app/template using overlapping numeric identifiers, quoted calculation literals and Excel tables with the same physical name in two different source data sources. Verify only the intended identity fields and each source's own table name change.
