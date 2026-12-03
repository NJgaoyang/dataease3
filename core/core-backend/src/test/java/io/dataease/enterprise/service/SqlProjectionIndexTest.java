package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SqlProjectionIndexTest {
    private SqlProjectionIndex.Snapshot snapshot(){
        return new SqlProjectionIndex.Snapshot(Map.of("orders",List.of("id","amount")),
                List.of(new SqlProjectionLineage.Projection("amount",Set.of(new SqlProjectionLineage.Origin("orders","amount")),true)));
    }

    @Test void schemaChangesInvalidateSnapshots()throws Exception{
        assertTrue(SqlProjectionIndex.matches(snapshot(),t->List.of("id","amount")));
        assertFalse(SqlProjectionIndex.matches(snapshot(),t->List.of("id","amount","refund")));
        assertFalse(SqlProjectionIndex.matches(snapshot(),t->List.of("amount","id")));
        assertFalse(SqlProjectionIndex.matches(snapshot(),t->List.of("id")));
    }

    @Test void invalidOriginsCannotBecomeConfirmedDependencies(){
        var bad=new SqlProjectionIndex.Snapshot(Map.of("orders",List.of("id")),
                List.of(new SqlProjectionLineage.Projection("amount",Set.of(new SqlProjectionLineage.Origin("orders","amount")),true)));
        assertFalse(SqlProjectionIndex.valid(bad));
    }

    @Test void snapshotJsonRoundTrip()throws Exception{
        var mapper=new ObjectMapper();
        var decoded=mapper.readValue(mapper.writeValueAsString(snapshot()),SqlProjectionIndex.Snapshot.class);
        assertEquals(snapshot(),decoded);
        assertTrue(SqlProjectionIndex.valid(decoded));
    }

    @Test void sqlDigestChangesWithDefinition()throws Exception{
        assertNotEquals(SqlProjectionIndex.fingerprint("select id from orders"),SqlProjectionIndex.fingerprint("select amount from orders"));
    }

    @Test void controlOriginsAreValidatedAgainstCurrentMetadata(){
        var s=snapshot();
        assertFalse(SqlProjectionIndex.valid(new SqlProjectionIndex.Snapshot(s.columns(),s.projections(),
                List.of(new SqlProjectionLineage.Control("WHERE",Set.of(new SqlProjectionLineage.Origin("orders","secret")),true)))));
    }
}
