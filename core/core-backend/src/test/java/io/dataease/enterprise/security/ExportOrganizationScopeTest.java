package io.dataease.enterprise.security;

import io.dataease.exportCenter.manage.ExportCenterManage;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExportOrganizationScopeTest {
    @Test void legacyOrOtherOrganizationTasksCannotBeClaimed(){
        assertTrue(ExportCenterManage.sameOrganization(10L,10L));
        assertFalse(ExportCenterManage.sameOrganization(10L,11L));
        assertFalse(ExportCenterManage.sameOrganization(null,10L));
        assertFalse(ExportCenterManage.sameOrganization(null,null));
    }
}
