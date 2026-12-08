package io.dataease.enterprise.security;

import io.dataease.exception.DEException;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.context.support.StaticMessageSource;
import io.dataease.i18n.Translator;
import java.sql.Statement;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChartBatchContextTest {
    @AfterEach void clear() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    @Test void workerUsesOwnRequestIdAndOnlyOwningSessionCanCancel() throws Exception {
        String id = "3123456789abcdef0123456789abcdef";
        var owner = new EnterpriseIdentityContext.Identity(1L, 10L, false, false, "batch-owner", true);
        var snapshot = new QueryPolicyGuard.Snapshot(2, owner, null);
        var user = new V3BaseUser(1L,10L,"u","u",true);
        var started = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var statement = mock(Statement.class);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var future = pool.submit(() -> {
                try (var scope = ChartBatchContext.open(snapshot,"token",id,user,Locale.ENGLISH);
                     var tracked = JdbcQueryCancellation.track(statement)) {
                    started.countDown();
                    assertTrue(cancelled.await(5,TimeUnit.SECONDS));
                    assertThrows(java.sql.SQLException.class,tracked::checkCancelled);
                }
                assertNull(EnterpriseIdentityContext.get());
                assertNull(V3UserUtil.getUid());
                assertNull(ChartBatchContext.current());
                return null;
            });
            try {
                assertTrue(started.await(5,TimeUnit.SECONDS));
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,11L,false,false,"batch-owner",true));
                JdbcQueryCancellation.cancel(id);
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(2L,10L,false,false,"batch-owner",true));
                JdbcQueryCancellation.cancel(id);
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,false,false,"other",true));
                JdbcQueryCancellation.cancel(id);
                verify(statement,never()).cancel();
                EnterpriseIdentityContext.set(owner);
                JdbcQueryCancellation.cancel(id);
                verify(statement).cancel();
            } finally { cancelled.countDown(); }
            future.get(5,TimeUnit.SECONDS);
        }
    }

    @Test void workerRechecksTokenAndGenerationWithoutSharingServletResponse() {
        new Translator().setMessageSource(new StaticMessageSource());
        var actor = new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        var snapshot = new QueryPolicyGuard.Snapshot(7, actor, null, 4, false);
        var revision = mock(DataPolicyRevision.class);
        when(revision.current()).thenReturn(7L);
        var jwt = mock(EnterpriseJwtService.class);
        var claims = new EnterpriseJwtService.Claims(1L,2L,"session",Long.MAX_VALUE,true);
        when(jwt.verify("token")).thenReturn(claims);
        var access = mock(EnterpriseAccessService.class);
        when(access.identity(claims)).thenReturn(actor);
        var guard = new QueryPolicyGuard(revision,jwt,access,mock(LinkTokenVerifier.class));
        try (var scope = ChartBatchContext.open(snapshot,"token","4123456789abcdef0123456789abcdef",
                new V3BaseUser(1L,2L,"u","u",true),Locale.ENGLISH)) {
            assertSame(snapshot,guard.capture());
            guard.requireCurrent(snapshot,42L);
            when(revision.current()).thenReturn(8L);
            assertThrows(DEException.class,()->guard.requireCurrent(snapshot,42L));
            when(revision.current()).thenReturn(7L);
            when(jwt.verify("token")).thenThrow(new SecurityException("revoked"));
            assertThrows(DEException.class,()->guard.requireCurrent(snapshot,42L));
        }
    }
}
