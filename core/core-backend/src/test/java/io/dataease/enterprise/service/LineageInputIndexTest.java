package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LineageInputIndexTest {
    @Test void fingerprintChangesWithSavedSql()throws Exception{
        var a=LineageInputIndex.fingerprint("SELECT * FROM ads_orders");
        assertEquals(64,a.length());
        assertEquals(a,LineageInputIndex.fingerprint("SELECT * FROM ads_orders"));
        assertNotEquals(a,LineageInputIndex.fingerprint("SELECT * FROM ads_refunds"));
    }
}
