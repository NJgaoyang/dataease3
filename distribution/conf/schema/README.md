# MySQL 8 schema lifecycle

The production TAR is built with `bash package.sh` without a running database.
When no versioned SQL upgrades are shipped, `conf/schema/baseline.sql` is optional.
Create the empty MySQL 8 database and its restricted account before starting the application.
On first startup the standalone backend creates the JPA schema once (create-only,
never drop-and-create), then initializes application data. After successful startup,
it writes generated DDL to `data/schema/mysql8-baseline.sql` for review and diagnostics.
There is no need to copy this file back into the source or rebuild the TAR.

An existing database is validated; only explicitly implemented additive changes and
reviewed SQL migrations are applied. Hibernate update is never used.

Optional reviewed SQL upgrades must be named V00000001__description.sql,
V00000002__description.sql, etc. Keep every applied script in conf/schema.
They run before JPA validation under the startup lock. Checksums are stored in
de_schema_sql_history. A failed MySQL DDL migration requires manual repair or
restoration from backup; it is not silently retried. If upgrades are supplied,
the release maintainer must also supply the compatible pre-upgrade baseline.sql
so fresh databases can replay the same history. An invalid supplied baseline
is rejected rather than silently replaced.

Application data/seed migrations still use de_standalone_version and the
existing SqlBlock mechanism.

Verify the same production TAR against two isolated empty MySQL 8 databases
and restart them. Review the generated DDL and startup logs; never generate or
test a baseline against a production schema. The fresh-database path explicitly
configures JPA database creation and script creation, and existing database
startup clears inherited schema-generation actions and uses validate.
