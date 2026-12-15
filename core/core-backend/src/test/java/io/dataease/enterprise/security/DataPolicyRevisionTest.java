package io.dataease.enterprise.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataPolicyRevisionTest {
    @Test
    void freshJpaSchemaSupportsTheFirstPublicationWithoutRestart() {
        String url = "jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL";
        var config = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(io.dataease.enterprise.domain.DataPolicyRevisionEntity.class)
                .addAnnotatedClass(io.dataease.enterprise.domain.CanvasPublicationRevisionEntity.class)
                .setProperty("hibernate.connection.url", url)
                .setProperty("hibernate.hbm2ddl.auto", "create-drop");
        try (var factory = config.buildSessionFactory()) {
            var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(url);
            var policy = new DataPolicyRevision(new org.springframework.jdbc.core.JdbcTemplate(dataSource));
            assertEquals(new DataPolicyRevision.QueryVersions(0, 0, 0, 0), policy.queryVersions());
            policy.bumpDataset(42L);
            policy.bumpBusiness();
            policy.bumpIsolatedDeletion(42L, null);
            policy.bumpLocalPublicationBusiness();
            assertEquals(new DataPolicyRevision.QueryVersions(4, 1, 3, 1), policy.queryVersions());
            assertEquals(0L, policy.publicationCurrent(41L));
            policy.bumpPublication(41L);
            assertEquals(1L, policy.publicationCurrent(41L));
            assertEquals(0L, policy.publicationCurrent(42L));
        }
    }

    @Test void legacyArtifactsAndChangedPolicyAreNotReusable(){
        assertFalse(DataPolicyRevision.matches(null,0));
        assertTrue(DataPolicyRevision.matches(0L,0));
        assertFalse(DataPolicyRevision.matches(4L,5));
    }

    @Test void sessionRotationLockDoesNotIncrementGeneration(){
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        new DataPolicyRevision(jdbc).lockCurrent();
        org.mockito.Mockito.verify(jdbc).update(org.mockito.ArgumentMatchers.argThat(
                (String sql)->sql.contains("VALUES(1,0)")&&sql.contains("revision=revision")&&!sql.contains("revision+1")));
    }
    @Test void datasetChangeDoesNotAdvanceBroadGeneration(){
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        new DataPolicyRevision(jdbc).bumpDataset(42L);
        org.mockito.Mockito.verify(jdbc).update(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(1L));
        org.mockito.Mockito.verify(jdbc).update(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(-42L));
        org.mockito.Mockito.verify(jdbc,org.mockito.Mockito.never()).update(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(0L));
    }
    @Test void draftSaveChangesOnlyBusinessGeneration(){
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        new DataPolicyRevision(jdbc).bumpBusiness();
        org.mockito.Mockito.verify(jdbc).update(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(1L));
        org.mockito.Mockito.verify(jdbc).update(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(3L));
        org.mockito.Mockito.verifyNoMoreInteractions(jdbc);
    }

    @Test void securityMutationAdvancesBothGenerations(){
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        new DataPolicyRevision(jdbc).bump();
        for(long id:new long[]{0L,1L,2L,3L})
            org.mockito.Mockito.verify(jdbc).update(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(id));
    }
    @Test void independentPublicationGenerationRollsBackAndNeverAdvancesOtherReportsOrSecurity(){
        var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:scoped_publication;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE core_data_policy_revision(id BIGINT PRIMARY KEY,revision BIGINT NOT NULL)");
        jdbc.execute("CREATE TABLE core_canvas_publication_revision(canvas_id BIGINT PRIMARY KEY,revision BIGINT NOT NULL)");
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds));
        var policy=new DataPolicyRevision(jdbc);
        tx.executeWithoutResult(status->{
            policy.lockCurrent();
            policy.bumpBusiness();
            policy.bumpPublication(41L);
            policy.bumpPublication(41L);
        });
        assertEquals(2L,policy.publicationCurrent(41L));
        assertEquals(0L,policy.publicationCurrent(42L));
        assertEquals(0L,policy.securityCurrent());
        assertEquals(1L,policy.sharedMetadataCurrent());
        tx.executeWithoutResult(status->{
            policy.lockCurrent();
            policy.bumpLocalPublicationBusiness();
            policy.bumpPublication(41L);
        });
        assertEquals(3L,policy.legacyPublicationCurrent());
        assertEquals(new DataPolicyRevision.CacheVersions(2L,1L,3L),policy.cacheVersions(41L));
        assertEquals(new DataPolicyRevision.CacheVersions(2L,1L,0L),policy.cacheVersions(42L));
        tx.executeWithoutResult(status->{
            policy.lockCurrent();
            policy.bumpPublication(41L);
            policy.bumpPublication(42L);
            status.setRollbackOnly();
        });
        assertEquals(3L,policy.publicationCurrent(41L));
        assertEquals(0L,policy.publicationCurrent(42L));
        assertThrows(IllegalArgumentException.class,()->policy.bumpPublication(0L));
    }

    @Test void isolatedDeletionAdvancesOnlyTheAffectedScopesAndGlobalDataGuard() {
        var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:isolated_delete;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE core_data_policy_revision(id BIGINT PRIMARY KEY,revision BIGINT NOT NULL)");
        jdbc.execute("CREATE TABLE core_canvas_publication_revision(canvas_id BIGINT PRIMARY KEY,revision BIGINT NOT NULL)");
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds));
        var policy=new DataPolicyRevision(jdbc);
        tx.executeWithoutResult(status->{
            policy.lockCurrent();
            policy.bumpIsolatedDeletion(21L,null);
            policy.bumpIsolatedDeletion(null,41L);
        });
        assertEquals(2L,policy.current());
        assertEquals(2L,policy.sharedMetadataCurrent());
        assertEquals(2L,policy.deletionCurrent());
        assertEquals(2L,policy.legacyPublicationCurrent());
        assertEquals(0L,policy.securityCurrent());
        assertEquals(0L,policy.versions(java.util.List.of()).broad());
        assertEquals(1L,policy.versions(java.util.List.of(21L,22L)).datasets().get(21L));
        assertEquals(0L,policy.versions(java.util.List.of(21L,22L)).datasets().get(22L));
        assertEquals(1L,policy.publicationCurrent(41L));
        assertEquals(0L,policy.publicationCurrent(42L));
        tx.executeWithoutResult(status->{
            policy.lockCurrent();policy.bumpIsolatedDeletion(null,42L);status.setRollbackOnly();
        });
        assertEquals(2L,policy.deletionCurrent());
        assertEquals(0L,policy.publicationCurrent(42L));
    }

    @Test void concurrentPublicationsKeepEachCanvasGenerationAndSecurityConsistent() throws Exception {
        var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:concurrent_publication;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE core_data_policy_revision(id BIGINT PRIMARY KEY,revision BIGINT NOT NULL)");
        jdbc.execute("CREATE TABLE core_canvas_publication_revision(canvas_id BIGINT PRIMARY KEY,revision BIGINT NOT NULL)");
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds));
        var policy=new DataPolicyRevision(jdbc);
        tx.executeWithoutResult(s->policy.lockCurrent());
        var pool=java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            var work=new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for(int thread=0;thread<4;thread++){
                long canvas=41L+thread%2;
                work.add(pool.submit(()->{
                    for(int i=0;i<10;i++)tx.executeWithoutResult(s->{
                        policy.lockCurrent();
                        policy.bumpLocalPublicationBusiness();
                        policy.bumpPublication(canvas);
                    });
                }));
            }
            for(var task:work)task.get(20,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(20L,policy.publicationCurrent(41L));
            assertEquals(20L,policy.publicationCurrent(42L));
            assertEquals(0L,policy.publicationCurrent(43L));
            assertEquals(0L,policy.securityCurrent());
            assertEquals(0L,policy.sharedMetadataCurrent());
            assertEquals(40L,policy.current());
            assertEquals(40L,policy.legacyPublicationCurrent());
        } finally {pool.shutdownNow();}
    }

    @Test void publicationImpactReadsOwnTransactionalGeneration(){
        var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:publication_generation;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE core_data_policy_revision(id BIGINT PRIMARY KEY,revision BIGINT NOT NULL)");
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds));
        var policy=new DataPolicyRevision(jdbc);
        tx.executeWithoutResult(status->{
            policy.lockCurrent();
            long security=policy.securityCurrentInMutation();
            policy.bumpBusiness();
            assertEquals(security,policy.securityCurrentInMutation());
            policy.bump();
            assertEquals(security+1,policy.securityCurrentInMutation());
        });
        assertEquals(1L,policy.securityCurrent());
    }
}
