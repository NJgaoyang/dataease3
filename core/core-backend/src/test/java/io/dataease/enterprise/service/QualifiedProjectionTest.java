package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class QualifiedProjectionTest {
    @Test void resolvesShortQualifierOnUnaliasedQualifiedTable()throws Exception{
        var projections=SqlProjectionLineage.parse("select orders.amount from ods.orders",table->{
            assertEquals("ods.orders",table);
            return List.of("amount");
        });
        assertEquals(Set.of(new SqlProjectionLineage.Origin("ods.orders","amount")),projections.getFirst().origins());
    }
    @Test void shortQualifierCannotDisambiguateTablesWithSameName()throws Exception{
        var projections=SqlProjectionLineage.parse("select orders.amount from a.orders join b.orders on 1=1",table->List.of("amount"));
        assertFalse(projections.getFirst().complete());
    }
    @Test void changingCurrentDatabaseInvalidatesProjectionIndex()throws Exception{
        assertNotEquals(SqlProjectionIndex.fingerprint("select amount from orders","default_catalog.ads"),
                SqlProjectionIndex.fingerprint("select amount from orders","default_catalog.ods"));
    }
}
