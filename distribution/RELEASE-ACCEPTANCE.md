# Standalone release acceptance (local only)

This is a checklist, not evidence of passing tests. Use isolated metadata databases and a
read-only StarRocks test datasource. Never point first-start schema initialization at production.

| Step | Procedure | Required evidence |
| --- | --- | --- |
| Source scope | bash scripts/verify-standalone-source.sh | Exit 0; inspect any missing-input notices |
| Offline lineage smoke | bash scripts/test-standalone-lineage.sh | JDK 21; 8 SQL-template and 15 Excel checks pass; no external dependencies |
| Resolve frontend locks | `package.sh` prepares missing locks automatically; `bash scripts/generate-frontend-locks.sh --check` | Both locks match package manifests; review and commit for reproducibility |
| Check locks | bash scripts/generate-frontend-locks.sh --check | Exit 0 |
| Build and test | `bash package.sh` | SDK/backend test reports, frontend build, production tar and checksum; no metadata database needed during build |
| First startup | Extract into a fresh directory; configure an empty MySQL 8 metadata database; run bin/start.sh and bin/status.sh | RUNNING and READY; generated data/schema/mysql8-baseline.sql |
| Review schema | Review generated DDL as diagnostic/maintenance output | No destructive DDL; no copy or second package build required |
| Built-in JDBC inputs | Maven runtime dependencies in backend POM; `dependency:copy-dependencies` and `VerifyJdbcDrivers.java` during `package.sh` | All 14 driver classes load, dependency graph has no duplicate driver families, vendor redistribution terms reviewed and each supported datasource is tested |
| Build inputs | `bash scripts/verify-standalone-source.sh --release` (also called by package.sh after preparation) | Exit 0; source and frontend lockfiles verified; Maven dependencies checked during build |
| Repeatable initialization | Extract the same production TAR into a clean directory and start against another empty MySQL 8 database; restart | Successful initialization and subsequent validation, no unexpected DDL |
| Community regression | Local login, password rotation, dashboards, screens, datasets, datasource, spreadsheet and sharing | Expected behavior and no browser/backend errors |
| Permission regression | Ordinary user, org admin, system admin, cross-org denial, revoked session, row/column masks, export and share revocation | Allowed requests succeed; forbidden requests fail; no stale data |
| Lineage regression | StarRocks direct table, SQL, recursive CTE, conditional predicate, cross-catalog, shared XLSX formula | Correct verified origins, explicit unsupported states, no data execution |
| Removed features | Plugin management and removed external login endpoints | Not exposed; original community login and built-in drivers still work |
| Dependency review | mvn -f core/core-backend/pom.xml dependency:tree and dependency:analyze | Review reflective, JDBC and Spring dependencies manually before removal |

Archive checksum, reports, startup logs and screenshots should identify the exact source commit.
Record pass/fail for each step; do not treat code changes, a generated script, or a successful
package alone as production acceptance.

For reproducible release debugging, preserve `SOURCE-REVISION` from the extracted archive. If it reports a dirty checkout, the commit hash alone is not sufficient to reproduce the package. The offline smoke checks run before dependency installation during packaging; they are not a substitute for the full regression suite.

The standalone cache regression is Ehcache-only. Do not provide Redis or use the removed Redis regression entry points. The existing AI regression runner now invokes the standalone admission constructor; this does not certify retained AI or chart features until they run in the actual environment.

Before resolving or compiling dependencies, review the source-closeout inventory in `SOURCE-CLOSEOUT.md` and run the whole-checkout source scan. If a retained community compatibility contract still references a removed implementation, correct that reference and repeat the scan. Do not reinstate external authentication or Redis merely to make an obsolete fixture compile.
