package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommunitySpreadsheetServiceTest {
    @Test void draftSaveNeverPublishesAndKeepsPreviousPublication(){
        assertEquals(0,CommunitySpreadsheetService.afterDraftSave(0));
        assertEquals(2,CommunitySpreadsheetService.afterDraftSave(1));
        assertEquals(2,CommunitySpreadsheetService.afterDraftSave(2));
    }
}
