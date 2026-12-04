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
}
