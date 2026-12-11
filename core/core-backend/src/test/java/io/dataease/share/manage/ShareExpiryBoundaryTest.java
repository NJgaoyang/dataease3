package io.dataease.share.manage;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.share.dao.auto.entity.XpackShare;
import io.dataease.share.util.LinkTokenUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShareExpiryBoundaryTest extends MessageSourceTestSupport {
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

    @Test void shareSwitcherLockStorageIsBoundedAndStable() {
        var manage = new XpackShareManage();
        var locks = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Object, Boolean>());
        Object original = manage.switcherLock(1L, 2L);
        for (long i = 0; i < 10000; i++) locks.add(manage.switcherLock(i, i + 1));
        assertTrue(locks.size() <= 256);
        assertSame(original, manage.switcherLock(1L, 2L));
    }

    @Test void revokedActorCannotChangeShareBeforeRevisionOrRepositoryAccess() {
        var manage = new XpackShareManage();
        var auth = org.mockito.Mockito.mock(ShareAuthorizationManage.class);
        var policy = org.mockito.Mockito.mock(io.dataease.enterprise.security.DataPolicyRevision.class);
        org.springframework.test.util.ReflectionTestUtils.setField(manage, "shareAuthorizationManage", auth);
        org.springframework.test.util.ReflectionTestUtils.setField(manage, "dataPolicyRevision", policy);
        org.mockito.Mockito.doThrow(new SecurityException("revoked")).when(auth).lockMutation();
        assertThrows(SecurityException.class, () -> manage.editExp(1L, 1L));
        org.mockito.Mockito.verifyNoInteractions(policy);
        org.mockito.Mockito.verify(auth, org.mockito.Mockito.never()).requireManage(1L);
    }

    @Test void negativeExpiryMutationIsRejectedBeforeAnyDependencyIsInvoked() {
        var manage = new XpackShareManage();
        var failure = assertThrows(io.dataease.exception.DEException.class,
                () -> manage.editExp(1L, -1L));
        assertEquals(io.dataease.exception.ErrorCategory.VALIDATION, failure.getCategory());
    }
}
