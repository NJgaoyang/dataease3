package io.dataease.share.manage;

import io.dataease.share.dao.auto.entity.XpackShare;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShareVisitorPermissionManageTest extends io.dataease.testutil.MessageSourceTestSupport {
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

    @Test void deniedVisitorOperationReturnsForbiddenNotInternalError() {
        var manage=org.mockito.Mockito.spy(new ShareVisitorPermissionManage());
        org.mockito.Mockito.doReturn(0).when(manage).currentPermissions();
        var error=assertThrows(io.dataease.exception.DEException.class,
                ()->manage.require(ShareVisitorPermissionManage.EXPORT_DATA));
        assertEquals(io.dataease.exception.ErrorCategory.FORBIDDEN,error.getCategory());
        org.mockito.Mockito.doReturn(ShareVisitorPermissionManage.EXPORT_DATA).when(manage).currentPermissions();
        assertDoesNotThrow(()->manage.require(ShareVisitorPermissionManage.EXPORT_DATA));
    }
}
