package io.dataease.standalone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class StandaloneSchemaLifecycleTest {
    @TempDir Path dir;

    @Test void orderedSqlMigrationFilesAndBaselineExcluded() throws Exception {
        Files.writeString(dir.resolve("baseline.sql"), "select 1;");
        Path first=Files.writeString(dir.resolve("V00000001__first.sql"),"select 1;");
        Path second=Files.writeString(dir.resolve("V00000002__second.sql"),"select 2;");
        assertEquals(List.of(first,second),StandaloneSchemaLifecycle.migrationFiles(dir));
    }

    @Test void duplicateOrUnversionedMigrationRejected() throws Exception {
        Files.writeString(dir.resolve("V00000001__first.sql"),"select 1;");
        Files.writeString(dir.resolve("V00000001__duplicate.sql"),"select 1;");
        assertThrows(IllegalStateException.class,()->StandaloneSchemaLifecycle.migrationFiles(dir));
    }

    @Test void emptyOrLinkedMigrationIsRejected() throws Exception {
        Path empty=Files.createFile(dir.resolve("V00000001__empty.sql"));
        assertThrows(IllegalStateException.class,()->StandaloneSchemaLifecycle.migrationFiles(dir));
        Files.delete(empty);
        Path target=Files.writeString(dir.resolve("external.txt"), "select 1;");
        Path linked=dir.resolve("V00000002__linked.sql");
        try {
            Files.createSymbolicLink(linked,target);
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException e) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,"Symbolic links unavailable");
        }
        assertThrows(IllegalStateException.class,()->StandaloneSchemaLifecycle.migrationFiles(dir));
    }

    @Test void freshSchemaExplicitlyCreatesDatabaseAndScriptWithoutDropping(){
        java.util.Map<String,Object> properties=new java.util.HashMap<>();
        properties.put("javax.persistence.schema-generation.database.action","drop-and-create");
        properties.put("jakarta.persistence.schema-generation.drop-source","script");
        StandaloneSchemaLifecycle.configureActions(properties,dir.resolve("baseline.sql"));
        assertEquals("create-only",properties.get("hibernate.hbm2ddl.auto"));
        assertEquals("create",properties.get("jakarta.persistence.schema-generation.database.action"));
        assertEquals("create",properties.get("jakarta.persistence.schema-generation.scripts.action"));
        assertEquals("metadata",properties.get("jakarta.persistence.schema-generation.create-source"));
        assertEquals(";",properties.get("hibernate.hbm2ddl.delimiter"));
        assertFalse(properties.containsKey("javax.persistence.schema-generation.database.action"));
        assertFalse(properties.containsKey("jakarta.persistence.schema-generation.drop-source"));
        StandaloneSchemaLifecycle.configureActions(properties,null);
        assertEquals("validate",properties.get("hibernate.hbm2ddl.auto"));
        assertTrue(properties.keySet().stream().noneMatch(k->k.startsWith("jakarta.persistence.schema-generation.")));
    }

    @Test void unavailableDatabaseTableCountFailsClosed()throws Exception{
        var connection=org.mockito.Mockito.mock(java.sql.Connection.class);
        var statement=org.mockito.Mockito.mock(java.sql.PreparedStatement.class);
        var rows=org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(connection.prepareStatement(org.mockito.ArgumentMatchers.anyString())).thenReturn(statement);
        org.mockito.Mockito.when(statement.executeQuery()).thenReturn(rows);
        org.mockito.Mockito.when(rows.next()).thenReturn(false);
        assertThrows(java.sql.SQLException.class,()->StandaloneSchemaLifecycle.emptyDatabase(connection));
        org.mockito.Mockito.when(rows.next()).thenReturn(true);
        org.mockito.Mockito.when(rows.wasNull()).thenReturn(true);
        assertThrows(java.sql.SQLException.class,()->StandaloneSchemaLifecycle.emptyDatabase(connection));
        org.mockito.Mockito.when(rows.wasNull()).thenReturn(false);
        org.mockito.Mockito.when(rows.getLong(1)).thenReturn(0L,1L);
        assertTrue(StandaloneSchemaLifecycle.emptyDatabase(connection));
        assertFalse(StandaloneSchemaLifecycle.emptyDatabase(connection));
    }
    @Test void existingMetadataUpgradeCreatesHistoryBeforeValidationAndPreservesRows() throws Exception {
        try(var connection=java.sql.DriverManager.getConnection(
                "jdbc:h2:mem:history_upgrade_"+java.util.UUID.randomUUID()+";MODE=MySQL");
            var statement=connection.createStatement()){
            statement.execute("CREATE TABLE core_resource(id BIGINT PRIMARY KEY)");
            statement.execute("INSERT INTO core_resource VALUES (123)");
            StandaloneSchemaLifecycle.ensureAiReportHistoryTable(connection);
            statement.execute("INSERT INTO core_ai_report_history VALUES ('h1',7,10,100,200,'saved-plan')");
            StandaloneSchemaLifecycle.ensureAiReportHistoryTable(connection);
            try(var rows=statement.executeQuery("SELECT payload,owner_id,org_id FROM core_ai_report_history")){
                assertTrue(rows.next());
                assertEquals("saved-plan",rows.getString(1));
                assertEquals(7L,rows.getLong(2));assertEquals(10L,rows.getLong(3));
                assertFalse(rows.next());
            }
            try(var rows=statement.executeQuery("SELECT id FROM core_resource")){
                assertTrue(rows.next());assertEquals(123L,rows.getLong(1));
            }
            var indexes=new java.util.HashSet<String>();
            try(var rows=connection.getMetaData().getIndexInfo(null,null,"CORE_AI_REPORT_HISTORY",false,false)){
                while(rows.next())if(rows.getString("INDEX_NAME")!=null)
                    indexes.add(rows.getString("INDEX_NAME").toLowerCase(java.util.Locale.ROOT));
            }
            assertTrue(indexes.contains("idx_ai_report_history_owner"));
            assertTrue(indexes.contains("idx_ai_report_history_expiry"));
            var properties=new java.util.HashMap<String,Object>();
            StandaloneSchemaLifecycle.configureActions(properties,null);
            assertEquals("validate",properties.get("hibernate.hbm2ddl.auto"));
        }
    }

    @Test void existingDatabaseLifecycleInvokesHistoryMigrationUnderStartupLock() throws Exception {
        var datasource=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var connection=org.mockito.Mockito.mock(java.sql.Connection.class);
        var stmt=org.mockito.Mockito.mock(java.sql.Statement.class);
        var prepared=org.mockito.Mockito.mock(java.sql.PreparedStatement.class);
        var rows=org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(datasource.getConnection()).thenReturn(connection);
        org.mockito.Mockito.when(connection.createStatement()).thenReturn(stmt);
        org.mockito.Mockito.when(connection.prepareStatement(org.mockito.ArgumentMatchers.anyString())).thenReturn(prepared);
        org.mockito.Mockito.when(stmt.executeQuery(org.mockito.ArgumentMatchers.anyString())).thenReturn(rows);
        org.mockito.Mockito.when(prepared.executeQuery()).thenReturn(rows);
        org.mockito.Mockito.when(rows.next()).thenReturn(true);
        org.mockito.Mockito.when(rows.getString(1)).thenReturn("test-lock");
        org.mockito.Mockito.when(rows.getInt(1)).thenReturn(1);
        // Existing database, no recorded SQL migration history.
        org.mockito.Mockito.when(rows.getLong(1)).thenReturn(1L,0L);
        String oldHome=System.getProperty("dataease.home");
        System.setProperty("dataease.home",dir.toString());
        var lifecycle=new StandaloneSchemaLifecycle(datasource);
        try{
            var properties=new java.util.HashMap<String,Object>();
            lifecycle.customize(properties);
            assertTrue(lifecycle.holdsStartupLock());
            assertEquals("validate",properties.get("hibernate.hbm2ddl.auto"));
            var order=org.mockito.Mockito.inOrder(connection,prepared,stmt);
            order.verify(connection).prepareStatement("SELECT GET_LOCK(?,60)");
            order.verify(prepared).executeQuery();
            order.verify(stmt).executeUpdate(org.mockito.ArgumentMatchers.contains("CREATE TABLE IF NOT EXISTS core_ai_report_history"));
            order.verify(stmt).executeUpdate(org.mockito.ArgumentMatchers.contains("CREATE TABLE IF NOT EXISTS core_ai_knowledge_profile"));
            order.verify(stmt).executeUpdate(org.mockito.ArgumentMatchers.contains("CREATE TABLE IF NOT EXISTS core_ai_join_plan"));
        }finally{
            lifecycle.release();
            if(oldHome==null)System.clearProperty("dataease.home");else System.setProperty("dataease.home",oldHome);
        }
    }
    @Test void aiUpgradeRetriesPartialSchemaAndPreservesExistingValues() throws Exception {
        String database = "upgrade_" + java.util.UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + database + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try (var connection = java.sql.DriverManager.getConnection(url);
             var statement = connection.createStatement()) {
            // Match MySQL's DATABASE() = table_schema for the column existence checks.
            statement.execute("CREATE SCHEMA " + database);
            statement.execute("SET SCHEMA " + database);
            statement.execute("CREATE TABLE core_ai_model (id BIGINT PRIMARY KEY)");
            statement.execute("INSERT INTO core_ai_model VALUES (1)");
            StandaloneSchemaLifecycle.ensureAiReportExtensions(connection);
            try (var rows = statement.executeQuery("SELECT fallback_identifier,fallback_vision FROM core_ai_model WHERE id=1")) {
                assertTrue(rows.next());
                assertNull(rows.getString(1));
                assertNull(rows.getObject(2));
            }
            statement.execute("INSERT INTO core_ai_join_plan VALUES ('p1',7,10,100,'example','saved-plan')");
            statement.execute("INSERT INTO core_ai_knowledge_profile VALUES ('k1',1,100,'saved-profile')");
            statement.execute("UPDATE core_ai_model SET fallback_identifier='saved-model' WHERE id=1");
            statement.execute("ALTER TABLE core_ai_model DROP COLUMN fallback_vision");
            StandaloneSchemaLifecycle.ensureAiReportExtensions(connection);
            statement.execute("UPDATE core_ai_model SET fallback_vision=TRUE WHERE id=1");
            StandaloneSchemaLifecycle.ensureAiReportExtensions(connection);
            try (var rows = statement.executeQuery("""
                    SELECT m.fallback_identifier,m.fallback_vision,j.payload,k.payload
                    FROM core_ai_model m,core_ai_join_plan j,core_ai_knowledge_profile k
                    WHERE m.id=1 AND j.id='p1' AND k.owner_key='k1'
                    """)) {
                assertTrue(rows.next());
                assertEquals("saved-model", rows.getString(1));
                assertTrue(rows.getBoolean(2));
                assertEquals("saved-plan", rows.getString(3));
                assertEquals("saved-profile", rows.getString(4));
            }
            try (var indexes = connection.getMetaData().getIndexInfo(null, database, "core_ai_join_plan", false, false)) {
                var columns = new java.util.ArrayList<String>();
                while (indexes.next()) {
                    if ("idx_ai_join_owner".equalsIgnoreCase(indexes.getString("INDEX_NAME"))) {
                        columns.add(indexes.getString("COLUMN_NAME"));
                    }
                }
                assertEquals(List.of("owner_id", "org_id", "created_at"), columns);
            }
            var registry = new org.hibernate.boot.registry.StandardServiceRegistryBuilder()
                    .applySetting("hibernate.connection.url", url + ";SCHEMA=" + database)
                    .applySetting("hibernate.connection.driver_class", "org.h2.Driver")
                    .applySetting("hibernate.dialect", "org.hibernate.dialect.MySQLDialect")
                    .applySetting("hibernate.hbm2ddl.auto", "validate").build();
            try {
                var metadata = new org.hibernate.boot.MetadataSources(registry)
                        .addAnnotatedClass(io.dataease.ai.dao.entity.CoreAiJoinPlan.class)
                        .addAnnotatedClass(io.dataease.ai.dao.entity.CoreAiKnowledgeProfile.class)
                        .buildMetadata();
                try (var factory = metadata.buildSessionFactory()) {
                    assertTrue(factory.isOpen());
                }
            } finally {
                org.hibernate.boot.registry.StandardServiceRegistryBuilder.destroy(registry);
            }
        }
    }

    @Test void historyMappingMatchesMySqlLongtextAndRoundTripsLargePayload() throws Exception {
        String url="jdbc:h2:mem:history_mapping_"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1";
        try(var connection=java.sql.DriverManager.getConnection(url)){
            StandaloneSchemaLifecycle.ensureAiReportHistoryTable(connection);
        }
        var registry=new org.hibernate.boot.registry.StandardServiceRegistryBuilder()
                .applySetting("hibernate.connection.url",url)
                .applySetting("hibernate.connection.driver_class","org.h2.Driver")
                .applySetting("hibernate.dialect","org.hibernate.dialect.MySQLDialect")
                .applySetting("hibernate.hbm2ddl.auto","validate").build();
        try{
            var metadata=new org.hibernate.boot.MetadataSources(registry)
                    .addAnnotatedClass(io.dataease.ai.dao.entity.CoreAiReportHistory.class).buildMetadata();
            var mapping=metadata.getEntityBinding(io.dataease.ai.dao.entity.CoreAiReportHistory.class.getName());
            var column=(org.hibernate.mapping.Column)mapping.getProperty("payload").getValue().getSelectables().getFirst();
            assertEquals("LONGTEXT",column.getSqlType(metadata).toUpperCase(java.util.Locale.ROOT));
            assertEquals(java.sql.Types.LONGVARCHAR,column.getSqlTypeCode(metadata));
            try(var factory=metadata.buildSessionFactory()){
                String payload="历史报表方案".repeat(30000);
                factory.inTransaction(session->{
                    var entry=new io.dataease.ai.dao.entity.CoreAiReportHistory();
                    entry.setId("fixture");entry.setOwnerId(7L);entry.setOrgId(10L);
                    entry.setCreatedAt(100L);entry.setExpiresAt(200L);entry.setPayload(payload);
                    session.persist(entry);
                });
                factory.inSession(session->assertEquals(payload,session.find(io.dataease.ai.dao.entity.CoreAiReportHistory.class,"fixture").getPayload()));
            }
        }finally{org.hibernate.boot.registry.StandardServiceRegistryBuilder.destroy(registry);}
    }
}
