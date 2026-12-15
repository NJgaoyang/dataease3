package io.dataease.enterprise.security;

import com.zaxxer.hikari.HikariDataSource;
import io.dataease.constant.AuthConstant;
import io.dataease.exception.DEException;
import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueryPolicyGuardTest extends io.dataease.testutil.MessageSourceTestSupport {
    private static <T> T transactional(Class<T> type, T target, DataSourceTransactionManager transactions) {
        var factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(transactions);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        factory.addAdvice(interceptor);
        return type.cast(factory.getProxy());
    }

    @Test
    void guardDoesNotReserveASecondConnectionAndStillRejectsChangesDuringVerification() {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL");
            pool.setMaximumPoolSize(1);
            pool.setConnectionTimeout(1000);
            var jdbc = new JdbcTemplate(pool);
            jdbc.execute("CREATE TABLE core_data_policy_revision(id BIGINT PRIMARY KEY, revision BIGINT NOT NULL)");
            jdbc.update("INSERT INTO core_data_policy_revision VALUES (1, 7), (2, 3)");
            var tx = new DataSourceTransactionManager(pool);
            var revision = transactional(DataPolicyRevision.class, new DataPolicyRevision(jdbc), tx);
            var jwt = mock(EnterpriseJwtService.class);
            var access = mock(EnterpriseAccessService.class);
            var guard = transactional(QueryPolicyGuard.class,
                    new QueryPolicyGuard(revision, jwt, access, mock(LinkTokenVerifier.class)), tx);
            var actor = new EnterpriseIdentityContext.Identity(1L, 2L, false, false, "session", true);
            EnterpriseIdentityContext.set(actor);
            var request = new MockHttpServletRequest();
            request.addHeader(AuthConstant.TOKEN_KEY, "test-token");
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            var claims = new EnterpriseJwtService.Claims(1L, 2L, "session", Long.MAX_VALUE, true);
            when(jwt.verify("test-token")).thenReturn(claims);
            when(access.identity(claims)).thenReturn(actor);

            var snapshot = guard.capture();
            guard.requireCurrent(snapshot, 42L);
            guard.requireCurrent(guard.capturePermissions());
            guard.requireStreamCurrent(snapshot, java.util.List.of(42L));
            when(access.identity(claims)).thenAnswer(invocation -> {
                jdbc.update("UPDATE core_data_policy_revision SET revision=revision+1 WHERE id=1");
                return actor;
            });
            assertThrows(DEException.class, () -> guard.requireCurrentScoped(snapshot, java.util.List.of(42L)));
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
        }
    }

    @AfterEach void cleanup(){
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
        RequestContextHolder.resetRequestAttributes();
    }
    @Test void changedRevisionRejectsCompletedQuery(){
        var revision=mock(DataPolicyRevision.class);
        when(revision.current()).thenReturn(2L);
        var guard=new QueryPolicyGuard(revision,mock(EnterpriseJwtService.class),mock(EnterpriseAccessService.class),mock(LinkTokenVerifier.class));
        var snapshot=new QueryPolicyGuard.Snapshot(1L,null,null);
        assertThrows(DEException.class,()->guard.requireCurrent(snapshot));
        assertThrows(DEException.class,()->guard.requireCurrent(snapshot,7L));
        assertThrows(DEException.class,()->guard.requireCurrentScoped(snapshot,java.util.Set.of(7L,8L)));
        assertThrows(DEException.class,()->guard.requireCurrentScoped(snapshot,java.util.Set.of()));
    }
    @Test void revokedSessionRejectsResultEvenWithoutPolicyRevisionChange(){
        var revision=mock(DataPolicyRevision.class);
        var jwt=mock(EnterpriseJwtService.class);
        var access=mock(EnterpriseAccessService.class);
        var guard=new QueryPolicyGuard(revision,jwt,access,mock(LinkTokenVerifier.class));
        var identity=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        EnterpriseIdentityContext.set(identity);
        var request=new MockHttpServletRequest();
        request.addHeader(io.dataease.constant.AuthConstant.TOKEN_KEY,"test-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var claims=new EnterpriseJwtService.Claims(1L,2L,"session",Long.MAX_VALUE,true);
        when(jwt.verify("test-token")).thenReturn(claims);
        when(access.identity(claims)).thenReturn(identity);
        when(revision.queryVersions()).thenReturn(new DataPolicyRevision.QueryVersions(0, 0, 0, 0));
        var snapshot=guard.capture();
        assertDoesNotThrow(()->guard.requireCurrent(snapshot));
        when(jwt.verify("test-token")).thenThrow(new SecurityException("revoked"));
        assertThrows(DEException.class,()->guard.requireCurrent(snapshot));
        assertThrows(DEException.class,()->guard.requireCurrent(snapshot,7L));
        assertThrows(DEException.class,()->guard.requireCurrentScoped(snapshot,java.util.Set.of(7L,8L)));
    }

    @Test void scopedPublicationCombinesFinalGenerationReadAndStillChecksLiveSession() {
        var revision=mock(DataPolicyRevision.class);
        var jwt=mock(EnterpriseJwtService.class);
        var access=mock(EnterpriseAccessService.class);
        var guard=new QueryPolicyGuard(revision,jwt,access,mock(LinkTokenVerifier.class));
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        EnterpriseIdentityContext.set(actor);
        var request=new MockHttpServletRequest();
        var response=new org.springframework.mock.web.MockHttpServletResponse();
        request.addHeader(io.dataease.constant.AuthConstant.TOKEN_KEY,"test-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request,response));
        var claims=new EnterpriseJwtService.Claims(1L,2L,"session",Long.MAX_VALUE,true);
        when(jwt.verify("test-token")).thenReturn(claims);
        when(access.identity(claims)).thenReturn(actor);
        when(revision.current()).thenReturn(7L);
        var ids=java.util.List.of(42L);
        when(revision.versions(ids)).thenReturn(new DataPolicyRevision.Versions(7L,3L,5L,java.util.Map.of(42L,9L)));
        var snapshot=new QueryPolicyGuard.Snapshot(7L,actor,null,5L,false);
        guard.requireCurrentScoped(snapshot,ids);
        verify(revision,times(1)).current();
        verify(revision,times(1)).versions(ids);
        verify(jwt,times(1)).verify("test-token");
        assertEquals("3;42:9",response.getHeader("X-DE-Data-Policy-Scope"));
        when(revision.versions(ids)).thenReturn(new DataPolicyRevision.Versions(8L,3L,5L,java.util.Map.of(42L,9L)));
        assertThrows(DEException.class,()->guard.requireCurrentScoped(snapshot,ids));
        when(jwt.verify("test-token")).thenThrow(new SecurityException("revoked"));
        assertThrows(DEException.class,()->guard.requireCurrentScoped(snapshot,ids));
    }

    @Test void shareCreatorLockedDuringQueryCannotReleaseResult(){
        var revision=mock(DataPolicyRevision.class);
        var access=mock(EnterpriseAccessService.class);
        var links=mock(LinkTokenVerifier.class);
        var guard=new QueryPolicyGuard(revision,mock(EnterpriseJwtService.class),access,links);
        var identity=new io.dataease.permission.model.LinkIdentity(10L,20L,30L,40L);
        var owner=new io.dataease.enterprise.domain.UserEntity();
        owner.setId(20L);
        when(links.verify("share-token")).thenReturn(identity);
        when(access.requireUser(20L)).thenReturn(owner);
        V3UserUtil.setLink(identity);
        var request=new MockHttpServletRequest();
        request.addHeader(io.dataease.constant.AuthConstant.LINK_TOKEN_KEY,"share-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(revision.queryVersions()).thenReturn(new DataPolicyRevision.QueryVersions(0, 0, 0, 0));
        var snapshot=guard.capture();
        assertDoesNotThrow(()->guard.requireCurrent(snapshot));
        owner.setLocked(true);
        assertThrows(DEException.class,()->guard.requireCurrent(snapshot));
        owner.setLocked(false);
        owner.setEnabled(false);
        assertThrows(DEException.class,()->guard.requireCurrent(snapshot));
    }
    @Test void draftChangeInvalidatesDataButNotPermissionHeartbeat(){
        var revision=mock(DataPolicyRevision.class);
        when(revision.current()).thenReturn(10L);
        when(revision.securityCurrent()).thenReturn(4L);
        var jwt=mock(EnterpriseJwtService.class);
        var access=mock(EnterpriseAccessService.class);
        var guard=new QueryPolicyGuard(revision,jwt,access,mock(LinkTokenVerifier.class));
        var identity=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        EnterpriseIdentityContext.set(identity);
        var request=new MockHttpServletRequest();
        var response=new org.springframework.mock.web.MockHttpServletResponse();
        request.addHeader(io.dataease.constant.AuthConstant.TOKEN_KEY,"test-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request,response));
        var claims=new EnterpriseJwtService.Claims(1L,2L,"session",Long.MAX_VALUE,true);
        when(jwt.verify("test-token")).thenReturn(claims);
        when(access.identity(claims)).thenReturn(identity);
        when(revision.queryVersions()).thenReturn(new DataPolicyRevision.QueryVersions(10, 4, 8, 0));
        var data=guard.capture();
        assertEquals(8, data.metadataRevision());
        verify(revision).queryVersions();
        verify(revision, never()).sharedMetadataCurrent();
        verify(revision, never()).securityCurrent();
        verify(revision, never()).deletionCurrent();
        var permissions=guard.capturePermissions();
        when(revision.current()).thenReturn(11L);
        assertThrows(DEException.class,()->guard.requireCurrent(data));
        assertDoesNotThrow(()->guard.requireCurrent(permissions));
        assertEquals("4",response.getHeader("X-DE-Data-Policy-Revision"));
        when(revision.deletionCurrent()).thenReturn(1L);
        assertThrows(DEException.class,()->guard.requireCurrent(permissions));
        when(revision.deletionCurrent()).thenReturn(0L);
        when(revision.securityCurrent()).thenReturn(5L);
        assertThrows(DEException.class,()->guard.requireCurrent(permissions));
    }
}
