package io.dataease.enterprise.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataPolicyRevisionTest {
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
        org.mockito.Mockito.verifyNoMoreInteractions(jdbc);
    }

    @Test void securityMutationAdvancesBothGenerations(){
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        new DataPolicyRevision(jdbc).bump();
        for(long id:new long[]{0L,1L,2L})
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
        tx.executeWithoutResult(status->{
            policy.lockCurrent();
            policy.bumpPublication(41L);
            policy.bumpPublication(42L);
            status.setRollbackOnly();
        });
        assertEquals(2L,policy.publicationCurrent(41L));
        assertEquals(0L,policy.publicationCurrent(42L));
        assertThrows(IllegalArgumentException.class,()->policy.bumpPublication(0L));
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
