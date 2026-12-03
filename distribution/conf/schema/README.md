# MySQL 8 schema lifecycle

On an empty metadata database the standalone backend creates the JPA schema once
without dropping tables. After successful startup it writes the generated DDL
to data/schema/mysql8-baseline.sql. Review that file before promoting it to
conf/schema/baseline.sql in a future distribution. An existing database is
validated, not automatically altered.

Optional reviewed upgrades must be named V00000001__description.sql,
V00000002__description.sql, etc. Keep every applied script in conf/schema.
They run before JPA validation under the startup lock. Checksums are stored in
de_schema_sql_history. A failed MySQL DDL migration requires manual repair or
restoration from backup; it is not silently retried. If upgrades are supplied
for a fresh database, supply the compatible pre-upgrade baseline.sql too.

Application data/seed migrations still use de_standalone_version and the
existing SqlBlock mechanism. Never use Hibernate update against production.

For a candidate release, verify the two npm locks and reviewed baseline with `bash scripts/verify-standalone-source.sh --release` in the source checkout. This only checks tracked inputs; it does not establish schema validity. Build the isolated schema candidate using `bash package.sh --schema-candidate` (output under `target/schema-candidate/`). Start the first package with an isolated, empty MySQL 8 metadata database, verify readiness, inspect `data/schema/mysql8-baseline.sql`, and review it before copying it to `distribution/conf/schema/baseline.sql`. Rebuild and start against a second empty test database, then restart without schema changes. Do not generate or test a baseline against a production schema.

The fresh-database path explicitly configures both JPA database creation and script creation, because enabling script generation alone can suppress fallback to the legacy hbm2ddl database action. Existing database startup clears inherited JPA schema-generation actions and uses validate. The generated DDL uses semicolon delimiters; publication requires a nonempty metadata schema and a nonempty script. This does not replace replay verification against a second isolated MySQL 8 database.
