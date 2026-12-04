package io.dataease.share.manage;

import io.dataease.share.dao.auto.entity.XpackShare;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShareVisitorPermissionManageTest {
    @Test void absentOrInvalidVisitorBitsDoNotGrantOptionalOperations() {
        var share = new XpackShare();
        assertEquals(0, ShareVisitorPermissionManage.permissions(share));
        for (int invalid : new int[]{-1,8,255}) {
            share.setVisitorPermissions(invalid);
            assertEquals(0, ShareVisitorPermissionManage.permissions(share));
        }
        for (int allowed=0; allowed<=7; allowed++) {
            share.setVisitorPermissions(allowed);
            assertEquals(allowed, ShareVisitorPermissionManage.permissions(share));
        }
    }
}
