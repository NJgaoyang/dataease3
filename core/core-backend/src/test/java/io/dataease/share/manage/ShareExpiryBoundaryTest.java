package io.dataease.share.manage;

import io.dataease.share.dao.auto.entity.XpackShare;
import io.dataease.share.util.LinkTokenUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShareExpiryBoundaryTest {
    @Test void onlyNullAndZeroAreUnlimitedAndExactExpiryIsDenied() {
        long now = 1000L;
        assertFalse(LinkTokenUtil.isExpired(null, now));
        assertFalse(LinkTokenUtil.isExpired(0L, now));
        assertFalse(LinkTokenUtil.isExpired(1001L, now));
        assertTrue(LinkTokenUtil.isExpired(1000L, now));
        assertTrue(LinkTokenUtil.isExpired(999L, now));
        assertTrue(LinkTokenUtil.isExpired(-1L, now));
    }

    @Test void expiredShareCannotIssueTokenEvenWhenLegacyStateIsNegative() {
        var share = new XpackShare();
        for (long expiration : new long[]{-1L, 1L}) {
            share.setExp(expiration);
            assertThrows(IllegalArgumentException.class,
                    () -> LinkTokenUtil.generate(share, "synthetic-test-secret", null, null));
        }
    }

    @Test void negativeExpiryMutationIsRejectedBeforeAnyDependencyIsInvoked() {
        var manage = new XpackShareManage();
        var failure = assertThrows(io.dataease.exception.DEException.class,
                () -> manage.editExp(1L, -1L));
        assertEquals(io.dataease.exception.ErrorCategory.VALIDATION, failure.getCategory());
    }
}
