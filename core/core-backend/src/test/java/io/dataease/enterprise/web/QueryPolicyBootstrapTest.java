package io.dataease.enterprise.web;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.api.permissions.user.vo.CurUserVO;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.service.UserService;
import io.dataease.exception.DEException;
import io.dataease.menu.manage.MenuManage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueryPolicyBootstrapTest extends MessageSourceTestSupport {
    private final QueryPolicyGuard guard = mock(QueryPolicyGuard.class);
    private final MenuManage menus = mock(MenuManage.class);
    private final UserService users = mock(UserService.class);
    private final QueryPolicyServer server = new QueryPolicyServer(guard);
    private final EnterpriseIdentityContext.Identity actor =
            new EnterpriseIdentityContext.Identity(7L, 10L, false, true, "session", true);
    private final QueryPolicyGuard.Snapshot snapshot = new QueryPolicyGuard.Snapshot(3L, actor, null, 3L, true);

    @BeforeEach void setup() {
        EnterpriseIdentityContext.set(actor);
        ReflectionTestUtils.setField(server, "menuManage", menus);
        ReflectionTestUtils.setField(server, "users", users);
        when(guard.capturePermissions()).thenReturn(snapshot);
        when(guard.versions(snapshot, List.of())).thenReturn(new DataPolicyRevision.Versions(3L, 2L, 3L, Map.of()));
        when(menus.coreMenus()).thenReturn(List.of());
        when(menus.query(anyList())).thenReturn(List.of());
    }

    @AfterEach void clear() {
        EnterpriseIdentityContext.clear();
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    @Test void publicationHeartbeatRechecksEveryRequestedReportWithoutChangingSecurityGeneration() {
        var resources = mock(io.dataease.enterprise.security.VisualizationResourceGuard.class);
        var revisions = mock(DataPolicyRevision.class);
        ReflectionTestUtils.setField(server, "resources", resources);
        ReflectionTestUtils.setField(server, "publicationRevisions", revisions);
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-DE-Canvas-Policy-Protocol", "2");
        request.addHeader("X-DE-Canvas-Publication-Scope", "41,42,41");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        when(revisions.publicationCurrent(41L)).thenReturn(5L);
        when(revisions.publicationCurrent(42L)).thenReturn(2L);
        var result = server.revision();
        assertEquals("3", result.get("revision"));
        assertEquals("41:5,42:2", result.get("publications"));
        var ordered = inOrder(resources, revisions, guard);
        ordered.verify(resources).canvas(41L, io.dataease.constant.AuthEnum.READ);
        ordered.verify(revisions).publicationCurrent(41L);
        ordered.verify(resources).canvas(42L, io.dataease.constant.AuthEnum.READ);
        ordered.verify(revisions).publicationCurrent(42L);
        ordered.verify(guard).requireCurrent(snapshot);
    }

    @Test void unauthorizedPublicationScopeNeverReadsOrReturnsItsVersion() {
        var resources = mock(io.dataease.enterprise.security.VisualizationResourceGuard.class);
        var revisions = mock(DataPolicyRevision.class);
        ReflectionTestUtils.setField(server, "resources", resources);
        ReflectionTestUtils.setField(server, "publicationRevisions", revisions);
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-DE-Canvas-Policy-Protocol", "2");
        request.addHeader("X-DE-Canvas-Publication-Scope", "42");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        when(resources.canvas(42L, io.dataease.constant.AuthEnum.READ)).thenThrow(
                DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden"));
        assertThrows(DEException.class, server::revision);
        verifyNoInteractions(revisions);
    }

    @Test void preUpgradeBrowserUsesConservativeHeartbeatButNewBrowserKeepsGlobalBaseline() {
        var revisions=mock(DataPolicyRevision.class);
        ReflectionTestUtils.setField(server,"publicationRevisions",revisions);
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        when(revisions.legacyPublicationCurrent()).thenReturn(4L);
        var legacy=server.revision();
        assertEquals("7",legacy.get("revision"));
        assertEquals("6",legacy.get("broad"));
        request.addHeader("X-DE-Canvas-Policy-Protocol","2");
        var modern=server.revision();
        assertEquals("3",modern.get("revision"));
        assertEquals("2",modern.get("broad"));
        verify(revisions,times(1)).legacyPublicationCurrent();
    }

    @Test void menuProbeMatchesBootstrapAfterPublicationEvenForLegacyBrowser() {
        var revisions=mock(DataPolicyRevision.class);
        ReflectionTestUtils.setField(server,"publicationRevisions",revisions);
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        when(revisions.legacyPublicationCurrent()).thenReturn(4L);
        when(users.current()).thenReturn(profile(10L));
        when(guard.versions(snapshot, new java.util.LinkedHashSet<Long>())).thenReturn(new DataPolicyRevision.Versions(3L, 2L, 3L, Map.of()));
        var bootstrap=server.bootstrap();
        var menuProbe=server.scopedRevision(List.of());
        assertEquals(bootstrap.get("broad"),menuProbe.get("broad"));
        assertEquals("3",menuProbe.get("revision"));
        verifyNoInteractions(revisions);
        request.addHeader("X-DE-Canvas-Policy-Protocol","2");
        assertEquals(bootstrap.get("broad"),server.scopedRevision(List.of()).get("broad"));
    }

    @Test void isolatedDeletionUsesCatalogGenerationAndRetainsLegacyNotification() {
        var revisions=mock(DataPolicyRevision.class);
        ReflectionTestUtils.setField(server,"publicationRevisions",revisions);
        var changed=new QueryPolicyGuard.Snapshot(3L,actor,null,3L,true,0L,2L);
        when(guard.capturePermissions()).thenReturn(changed);
        when(guard.versions(changed, List.of())).thenReturn(new DataPolicyRevision.Versions(5L,2L,3L,Map.of()));
        when(guard.versions(changed, new java.util.LinkedHashSet<Long>())).thenReturn(new DataPolicyRevision.Versions(5L,2L,3L,Map.of()));
        when(users.current()).thenReturn(profile(10L));
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        request.addHeader("X-DE-Canvas-Policy-Protocol","2");
        assertEquals("5",server.revision().get("revision"));
        assertEquals("4",server.bootstrap().get("broad"));
        assertEquals("4",server.scopedRevision(List.of()).get("broad"));
        request.removeHeader("X-DE-Canvas-Policy-Protocol");
        request.addHeader("X-DE-Canvas-Policy-Protocol","3");
        var modern=server.revision();
        assertEquals("3",modern.get("revision"));
        assertEquals("2",modern.get("broad"));
        assertEquals("2",modern.get("deletions"));
        assertEquals("4",modern.get("catalog"));
    }

    private CurUserVO profile(long org) {
        var user = new CurUserVO();
        user.setId(7L);
        user.setOid(org);
        user.setName("User");
        user.setLanguage("zh-CN");
        user.setSystemAdmin(false);
        user.setOrgAdmin(true);
        return user;
    }

    @Test void returnsProfileAndMenusUnderOneRecheckedPermissionSnapshot() {
        var user = profile(10L);
        when(users.current()).thenReturn(user);
        var result = server.bootstrap();
        assertSame(user, result.get("user"));
        assertEquals("2", result.get("broad"));
        assertEquals(List.of(), result.get("menus"));
        verify(guard).requireCurrent(snapshot);
    }

    @Test void mismatchedProfileNeverPublishesMenusOrRoleFlags() {
        when(users.current()).thenReturn(profile(11L));
        assertThrows(DEException.class, server::bootstrap);
        verifyNoInteractions(menus);
    }
}
