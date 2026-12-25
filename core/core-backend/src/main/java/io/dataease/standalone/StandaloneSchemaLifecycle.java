package io.dataease.standalone;

import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * Standalone metadata schema lifecycle. A genuinely empty database may be
 * created once; ordinary starts validate rather than silently alter tables.
 * Pre-JPA SQL upgrades are serialized under the same startup advisory lock.
 */
@Component
@Profile("standalone")
public class StandaloneSchemaLifecycle implements HibernatePropertiesCustomizer {
    private static final String LOCK_PREFIX = "dataease:migration:";
    private final DataSource dataSource;
    private Connection lockConnection;
    private String lockName;
    private Path generatedBaseline;

    public StandaloneSchemaLifecycle(DataSource dataSource) { this.dataSource = dataSource; }

    @Override
    public synchronized void customize(Map<String, Object> properties) {
        if (lockConnection != null) throw new IllegalStateException("Metadata schema startup already initialized");
        try {
            lockConnection = dataSource.getConnection();
            try (Statement statement = lockConnection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT SHA2(CONCAT('" + LOCK_PREFIX + "', DATABASE()), 256)")) {
                if (!result.next() || result.getString(1) == null) throw new IllegalStateException("No MySQL metadata database selected");
                lockName = result.getString(1);
            }
            try (PreparedStatement statement = lockConnection.prepareStatement("SELECT GET_LOCK(?,60)")) {
                statement.setString(1, lockName);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next() || result.getInt(1) != 1 || result.wasNull())
                        throw new IllegalStateException("Another instance is initializing the metadata database");
                }
            }
            Path root = StandalonePaths.home().resolve("conf/schema");
            Path baseline = root.resolve("baseline.sql");
            List<Path> migrations = migrationFiles(root);
            boolean empty = emptyDatabase(lockConnection);
            if (empty && Files.exists(baseline,LinkOption.NOFOLLOW_LINKS)) {
                // Do not interpret an empty, inaccessible or linked baseline as a
                // request to silently generate a different database layout.
                if(!Files.isRegularFile(baseline,LinkOption.NOFOLLOW_LINKS)
                        ||!Files.isReadable(baseline)||Files.size(baseline)==0)
                    throw new IllegalStateException("Invalid conf/schema/baseline.sql");
                // The baseline is an administrator-provided, reviewed DDL artifact.
                ScriptUtils.executeSqlScript(lockConnection, new FileSystemResource(baseline));
                if(emptyDatabase(lockConnection))
                    throw new IllegalStateException("Baseline did not create metadata tables");
                empty = false;
            }
            if (empty) {
                if (!migrations.isEmpty()) throw new IllegalStateException("A fresh database with SQL upgrades requires conf/schema/baseline.sql");
                // Hibernate CREATE_ONLY never drops tables. It is used only for an empty database.
                // A partial failed bootstrap is deliberately not silently repaired.
                Path target = StandalonePaths.home().resolve("data/schema");
                Files.createDirectories(target);
                generatedBaseline = Files.createTempFile(target, ".mysql8-baseline-", ".sql");
                configureActions(properties,generatedBaseline);
            } else {
                if (!migrations.isEmpty() || hasMigrationHistory(lockConnection)) applyMigrations(lockConnection, migrations);
                ensureResourceOrganizationColumn(lockConnection);
                ensureVariableScopeColumn(lockConnection);
                ensureLineageInputIndex(lockConnection);
                ensureLineageGraphIndex(lockConnection);
                ensureDataPolicyRevision(lockConnection);
                ensureColumn(lockConnection,"core_mfa_challenge","failed_attempts","INT NOT NULL DEFAULT 0");
                ensureColumn(lockConnection,"core_user_security","mfa_failed_attempts","INT NOT NULL DEFAULT 0");
                ensureColumn(lockConnection,"core_user_security","mfa_failure_window","BIGINT NOT NULL DEFAULT 0");
                ensureColumn(lockConnection,"core_user_security","temporary_expires_at","BIGINT NOT NULL DEFAULT 0");
                ensureColumn(lockConnection,"core_user_security","temporary_session","VARCHAR(64) NOT NULL DEFAULT ''");
                ensureColumn(lockConnection,"core_user_session","session_family","VARCHAR(64) NULL");
                ensureColumn(lockConnection,"core_export_task","session_family","VARCHAR(64) NULL");
                ensureTemplatePreviewTable(lockConnection);
                ensureExternalLoginTable(lockConnection);
                ensureAiReportHistoryTable(lockConnection);
                ensureAiReportExtensions(lockConnection);
                ensureMetricAlerts(lockConnection);
                configureActions(properties,null);
            }
        } catch (Exception e) {
            release();
            throw new IllegalStateException("Standalone metadata schema initialization failed", e);
        }
    }

    /**
     * JPA script generation is an independent action. Selecting a script action
     * can disable fallback to the legacy hbm2ddl.auto database action.
     * Explicit JPA CREATE means create-only, unlike legacy hbm2ddl.auto=create.
     */
    static void configureActions(Map<String,Object> properties,Path baseline){
        // Ignore inherited schema actions, including obsolete javax aliases.
        properties.keySet().removeIf(key->key.startsWith("jakarta.persistence.schema-generation.")
                ||key.startsWith("javax.persistence.schema-generation."));
        properties.put("hibernate.hbm2ddl.halt_on_error",true);
        if(baseline==null){
            properties.put("hibernate.hbm2ddl.auto","validate");
            return;
        }
        properties.put("hibernate.hbm2ddl.auto","create-only");
        properties.put("jakarta.persistence.schema-generation.database.action","create");
        properties.put("jakarta.persistence.schema-generation.scripts.action","create");
        properties.put("jakarta.persistence.schema-generation.create-source","metadata");
        properties.put("jakarta.persistence.schema-generation.scripts.create-target",baseline.toUri().toString());
        properties.put("hibernate.hbm2ddl.delimiter",";");
        properties.put("hibernate.hbm2ddl.schema-generation.script.append",false);
    }

    // Only fixed internal identifiers and DDL literals are passed by the startup lifecycle.
    private static void ensureColumn(Connection connection,String table,String column,String definition) throws SQLException {
        try (PreparedStatement statement=connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?")) {
            statement.setString(1,table);
            statement.setString(2,column);
            try (ResultSet result=statement.executeQuery()) {
                if(!result.next())throw new SQLException("Cannot inspect metadata column: "+table+"."+column);
                if(result.getInt(1)!=0)return;
            }
        }
        try (Statement statement=connection.createStatement()) {
            statement.executeUpdate("ALTER TABLE "+table+" ADD COLUMN "+column+" "+definition);
        }
    }

    // The history entity is validated by Hibernate before CoreSqlBlock 2.62
    // can run. Existing metadata databases must acquire this additive table
    // under the startup advisory lock, before JPA validation.
    static void ensureAiReportHistoryTable(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS core_ai_report_history (
                        id VARCHAR(36) NOT NULL PRIMARY KEY,
                        owner_id BIGINT NOT NULL,
                        org_id BIGINT NOT NULL,
                        created_at BIGINT NOT NULL,
                        expires_at BIGINT NOT NULL,
                        payload LONGTEXT NOT NULL,
                        INDEX idx_ai_report_history_owner (owner_id, org_id, created_at),
                        INDEX idx_ai_report_history_expiry (expires_at)
                    )
                    """);
        }
    }

    // Existing installations validate mapped tables before the versioned index migration.
    static void ensureMetricAlerts(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS de_metric_alert_channel (
                        id BIGINT NOT NULL PRIMARY KEY,
                        owner_id BIGINT NOT NULL,
                        org_id BIGINT NOT NULL,
                        channel_name VARCHAR(80) NOT NULL,
                        protected_token VARCHAR(1024) NOT NULL,
                        protected_secret VARCHAR(1024) NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS de_metric_alert_rule (
                        id BIGINT NOT NULL PRIMARY KEY,
                        owner_id BIGINT NOT NULL,
                        org_id BIGINT NOT NULL,
                        chart_id BIGINT NOT NULL,
                        channel_id BIGINT NOT NULL,
                        spec_json VARCHAR(3000) NOT NULL,
                        enabled BIT(1) NOT NULL,
                        firing BIT(1) NOT NULL,
                        next_at BIGINT NOT NULL,
                        lease_until BIGINT NOT NULL,
                        generation BIGINT NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS de_metric_alert_run (
                        id BIGINT NOT NULL PRIMARY KEY,
                        owner_id BIGINT NOT NULL,
                        org_id BIGINT NOT NULL,
                        rule_id BIGINT NOT NULL,
                        rule_name VARCHAR(80) NOT NULL,
                        executed_at BIGINT NOT NULL,
                        outcome VARCHAR(32) NOT NULL,
                        detail VARCHAR(1600) NOT NULL
                    )
                    """);
        }
    }

    // CoreSqlBlock 2.63–2.65 run after Hibernate validates these mappings.
    // The startup lock serializes the additive DDL, including retries after partial upgrades.
    static void ensureAiReportExtensions(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS core_ai_knowledge_profile (
                        owner_key VARCHAR(64) NOT NULL PRIMARY KEY,
                        row_version BIGINT NOT NULL,
                        updated_at BIGINT NOT NULL,
                        payload LONGTEXT NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS core_ai_join_plan (
                        id VARCHAR(36) NOT NULL PRIMARY KEY,
                        owner_id BIGINT NOT NULL,
                        org_id BIGINT NOT NULL,
                        created_at BIGINT NOT NULL,
                        plan_name VARCHAR(80) NOT NULL,
                        payload VARCHAR(8192) NOT NULL,
                        INDEX idx_ai_join_owner (owner_id, org_id, created_at)
                    )
                    """);
        }
        ensureColumn(connection, "core_ai_model", "fallback_identifier", "VARCHAR(256) NULL");
        ensureColumn(connection, "core_ai_model", "fallback_vision", "BIT(1) NULL");
    }

    private static void ensureExternalLoginTable(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS core_external_login_credential (
                        id VARCHAR(66) NOT NULL PRIMARY KEY, user_id BIGINT NULL, org_id BIGINT NULL,
                        account VARCHAR(128) NULL, redirect_path VARCHAR(2048) NULL,
                        expires_at BIGINT NOT NULL, INDEX idx_external_login_expiry (expires_at)
                    )
                    """);
        }
    }

    private static void ensureTemplatePreviewTable(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS core_template_preview (
                        scene_id BIGINT NOT NULL PRIMARY KEY, user_id BIGINT NOT NULL, org_id BIGINT NOT NULL,
                        session_family VARCHAR(64) NOT NULL, chart_ids LONGTEXT NOT NULL,
                        expires_at BIGINT NOT NULL, consumed BIT NOT NULL,
                        KEY idx_template_preview_expiry(expires_at)
                    )
                    """);
        }
    }

    private static void ensureResourceOrganizationColumn(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='core_resource' AND column_name='org_id'");
             ResultSet result = statement.executeQuery()) {
            if (!result.next()) throw new SQLException("Cannot inspect resource organization schema");
            if (result.getInt(1) != 0) return;
        }
        // Only the additive nullable column is introduced; unknown legacy ownership remains unassigned.
        // The startup advisory lock serializes this operation with other schema changes.
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("ALTER TABLE core_resource ADD COLUMN org_id BIGINT NULL");
        }
    }

    private static void ensureVariableScopeColumn(Connection connection) throws SQLException {
        try (PreparedStatement statement=connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='core_sys_variable' AND column_name='scope_config'");
             ResultSet result=statement.executeQuery()) {
            if(!result.next())throw new SQLException("Cannot inspect variable scope schema");
            if(result.getInt(1)!=0)return;
        }
        try(Statement statement=connection.createStatement()){
            statement.executeUpdate("ALTER TABLE core_sys_variable ADD COLUMN scope_config TEXT NULL");
        }
    }

    private static void ensureLineageInputIndex(Connection connection)throws SQLException{
        try(Statement statement=connection.createStatement()){
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS core_lineage_input_index (
                      input_id BIGINT NOT NULL PRIMARY KEY,
                      dataset_id BIGINT NOT NULL,
                      metadata_digest VARCHAR(64) NOT NULL,
                      references_json LONGTEXT NOT NULL,
                      updated_at BIGINT NOT NULL,
                      INDEX idx_lineage_input_dataset(dataset_id)
                    )
                    """);
        }
    }

    private static void ensureLineageGraphIndex(Connection connection)throws SQLException{
        try(Statement statement=connection.createStatement()){
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS core_lineage_graph_index (
                      dataset_id BIGINT NOT NULL PRIMARY KEY,
                      metadata_digest VARCHAR(64) NOT NULL,
                      graph_json LONGTEXT NOT NULL,
                      updated_at BIGINT NOT NULL,
                      INDEX idx_lineage_graph_updated(updated_at)
                    )
                    """);
        }
    }

    private static void ensureDataPolicyRevision(Connection connection)throws SQLException{
        try(Statement statement=connection.createStatement()){
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS core_data_policy_revision (id BIGINT NOT NULL PRIMARY KEY, revision BIGINT NOT NULL)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS core_canvas_publication_revision (canvas_id BIGINT NOT NULL PRIMARY KEY, revision BIGINT NOT NULL)");
        }
        try(PreparedStatement statement=connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='core_export_task' AND column_name='security_revision'");
             ResultSet result=statement.executeQuery()){
            if(!result.next())throw new SQLException("Cannot inspect export security revision schema");
            if(result.getInt(1)!=0)return;
        }
        try(Statement statement=connection.createStatement()){
            statement.executeUpdate("ALTER TABLE core_export_task ADD COLUMN security_revision BIGINT NULL");
        }
    }

    static boolean emptyDatabase(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()");
             ResultSet result = statement.executeQuery()) {
            if(!result.next())throw new SQLException("Cannot determine metadata schema state");
            long count=result.getLong(1);
            if(result.wasNull()||count<0)throw new SQLException("Invalid metadata schema table count");
            return count==0;
        }
    }

    private static boolean hasMigrationHistory(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='de_schema_sql_history'");
             ResultSet result = statement.executeQuery()) {
            if(!result.next())throw new SQLException("Cannot inspect schema migration history");
            long count=result.getLong(1);
            if(result.wasNull()||count<0)throw new SQLException("Invalid schema migration history count");
            return count>0;
        }
    }

    static List<Path> migrationFiles(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return List.of();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(root))
            throw new IllegalStateException("Invalid schema migration directory: " + root);
        try (Stream<Path> stream = Files.list(root)) {
            List<Path> files = stream.filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .filter(p -> !p.getFileName().toString().equals("baseline.sql"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
            Set<String> versions = new HashSet<>();
            for (Path path : files) {
                String name = path.getFileName().toString();
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(path) || Files.size(path)==0)
                    throw new IllegalStateException("Invalid schema migration file: " + name);
                if (!name.matches("V[0-9]{8}__[A-Za-z0-9_-]+\\.sql") || !versions.add(name.substring(1,9)))
                    throw new IllegalStateException("Invalid or duplicate schema migration version: " + name);
            }
            return files;
        }
    }

    private void applyMigrations(Connection connection, List<Path> files) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                CREATE TABLE IF NOT EXISTS de_schema_sql_history (
                    version VARCHAR(8) PRIMARY KEY, script VARCHAR(255) NOT NULL,
                    checksum CHAR(64) NOT NULL, success BOOLEAN NOT NULL,
                    installed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                ) ENGINE=InnoDB
                """);
        }
        Map<String, String> present = new LinkedHashMap<>();
        for (Path file : files) present.put(file.getFileName().toString().substring(1,9), file.getFileName().toString());
        String highest = "";
        Set<String> applied = new HashSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT version,script,checksum,success FROM de_schema_sql_history ORDER BY version")) {
            while (result.next()) {
                String version = result.getString("version");
                String script = result.getString("script");
                if (!result.getBoolean("success")) throw new IllegalStateException("Incomplete SQL migration: " + script + "; restore/repair before restart");
                if (!Objects.equals(present.get(version), script)) throw new IllegalStateException("Previously applied SQL migration is missing: " + script);
                Path file = files.stream().filter(p -> p.getFileName().toString().equals(script)).findFirst().orElseThrow();
                if (!checksum(file).equals(result.getString("checksum"))) throw new IllegalStateException("Applied SQL migration changed: " + script);
                highest = version;
                applied.add(version);
            }
        }
        // Validate the complete migration order before applying any new DDL.
        for (Path file : files) {
            String script=file.getFileName().toString(), version=script.substring(1,9);
            if(!applied.contains(version)&&version.compareTo(highest)<=0)
                throw new IllegalStateException("Out-of-order SQL migration: " + script);
        }
        for (Path file : files) {
            String script = file.getFileName().toString(), version = script.substring(1,9);
            if (applied.contains(version)) continue;
            try (PreparedStatement statement=connection.prepareStatement("INSERT INTO de_schema_sql_history(version,script,checksum,success) VALUES(?,?,?,false)")) {
                statement.setString(1,version); statement.setString(2,script); statement.setString(3,checksum(file)); statement.executeUpdate();
            }
            // MySQL DDL implicitly commits. Persist the failed state before executing and
            // do not retry an unknown partial migration automatically.
            if (!connection.getAutoCommit()) connection.commit();
            ScriptUtils.executeSqlScript(connection,new FileSystemResource(file));
            try (PreparedStatement statement=connection.prepareStatement("UPDATE de_schema_sql_history SET success=true WHERE version=?")) {
                statement.setString(1,version); statement.executeUpdate();
            }
            if (!connection.getAutoCommit()) connection.commit();
        }
    }

    private static String checksum(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    /** Startup migration runner reuses this held lock; it must not acquire it again on another connection. */
    public synchronized boolean holdsStartupLock() { return lockConnection != null; }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public synchronized void complete() throws IOException {
        try {
            if (generatedBaseline != null) {
                if (!Files.isRegularFile(generatedBaseline) || Files.size(generatedBaseline) == 0)
                    throw new IllegalStateException("Hibernate did not emit the schema baseline");
                // Do not promote a script if database creation was silently skipped.
                // The advisory-lock connection uses the actual metadata database.
                try {
                    if(emptyDatabase(lockConnection))throw new IllegalStateException("Metadata schema was not created");
                }catch(SQLException e){throw new IllegalStateException("Cannot verify created metadata schema",e);}
                Files.move(generatedBaseline, generatedBaseline.getParent().resolve("mysql8-baseline.sql"),
                        StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                generatedBaseline = null;
            }
        } finally { release(); }
    }

    @PreDestroy
    public synchronized void release() {
        if (lockConnection != null) {
            try {
                if (lockName != null) {
                    try (PreparedStatement statement=lockConnection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                        statement.setString(1,lockName);
                        statement.executeQuery().close();
                    }
                }
            } catch (SQLException e) {
                try { lockConnection.abort(Runnable::run); } catch (SQLException ignored) { }
            } finally {
                try { lockConnection.close(); } catch (SQLException ignored) { }
                lockConnection=null;
                lockName=null;
            }
        }
        if (generatedBaseline!=null) {
            try { Files.deleteIfExists(generatedBaseline); } catch(IOException ignored) { }
            generatedBaseline=null;
        }
    }
}
