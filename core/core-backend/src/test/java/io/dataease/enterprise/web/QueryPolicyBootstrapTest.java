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

    @AfterEach void clear() { EnterpriseIdentityContext.clear(); }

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
