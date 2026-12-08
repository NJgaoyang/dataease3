package io.dataease.enterprise.service;

import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.menu.dao.auto.entity.CoreMenu;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RetiredMenuVisibilityTest {
    @AfterEach void clear() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    @Test void staleRetiredComponentsDoNotAppearEvenForSystemAdmin() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(
                1L, 10L, true, false, "test", true));
        var service = new MenuPermissionService(mock(ResourceAuthorizationService.class));
        var active = menu(910001L, "menu/system/sysuser");
        var retired = menu(910002L, "/menu/system/report/index");
        var sync = menu(910003L, "menu/system/sync");
        var plugin = menu(910004L, "menu/setting/plugin/index");
        var filling = menu(910005L, "menu/data/data-filling");
        assertEquals(List.of(active), service.filterVisible(List.of(active, retired, sync, plugin, filling)));
        assertFalse(MenuPermissionService.isRetiredMenuComponent("menu/system/reporting"));
        assertFalse(MenuPermissionService.isRetiredMenuComponent(null));
    }

    private CoreMenu menu(long id, String component) {
        var menu = new CoreMenu();
        menu.setId(id);
        menu.setComponent(component);
        menu.setPid(0L);
        return menu;
    }
}
