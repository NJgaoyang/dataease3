package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LineageInputIndexTest {
    @Test void invalidationTouchesOnlyRetainedResourceIndexes(){
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var index=new LineageInputIndex(jdbc,new com.fasterxml.jackson.databind.ObjectMapper());
        index.invalidateDataset(null);
        org.mockito.Mockito.verifyNoInteractions(jdbc);
        index.invalidateDataset(42L);
        org.mockito.Mockito.verify(jdbc).update("DELETE FROM core_lineage_input_index WHERE dataset_id=?",42L);
        org.mockito.Mockito.verify(jdbc).update("DELETE FROM core_lineage_graph_index WHERE dataset_id=?",42L);
        org.mockito.Mockito.verifyNoMoreInteractions(jdbc);
    }

    @Test void fingerprintChangesWithSavedSql()throws Exception{
        var a=LineageInputIndex.fingerprint("SELECT * FROM ads_orders");
        assertEquals(64,a.length());
        assertEquals(a,LineageInputIndex.fingerprint("SELECT * FROM ads_orders"));
        assertNotEquals(a,LineageInputIndex.fingerprint("SELECT * FROM ads_refunds"));
    }
}
