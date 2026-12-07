package io.dataease.enterprise.init;

import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.domain.ResourceGrantEntity;
import io.dataease.enterprise.repository.*;
import io.dataease.menu.dao.auto.entity.CoreMenu;
import io.dataease.menu.dao.auto.mapper.CoreMenuRepository;
import io.dataease.system.dao.auto.mapper.CoreSysSettingRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;

class MenuAuthorizationBootstrapTest {
    @Test
    void startupRemovesOnlyRetiredMenuGrantsAndDoesNotSeedThemAgain() {
        var menus = mock(CoreMenuRepository.class);
        var resources = mock(ResourceRepository.class);
        var grants = mock(ResourceGrantRepository.class);
        var roles = mock(RoleRepository.class);
        var organizations = mock(OrganizationRepository.class);
        var settings = mock(CoreSysSettingRepository.class);
        var plugin = new CoreMenu();
        plugin.setId(EnterpriseMenuBootstrap.REMOVED_PLUGIN_MENU);
        var spreadsheet = new CoreMenu();
        spreadsheet.setId(EnterpriseMenuBootstrap.REMOVED_SPREADSHEET_MENU);
        when(menus.findAll()).thenReturn(List.of(plugin, spreadsheet));
        var oldResource = new ResourceEntity();
        var oldGrant = new ResourceGrantEntity();
        when(resources.findByResourceTypeAndResourceId("menu", plugin.getId())).thenReturn(Optional.of(oldResource));
        when(grants.findByResourceTypeAndResourceId("menu", plugin.getId())).thenReturn(List.of(oldGrant));

        new MenuAuthorizationBootstrap(menus, resources, grants, roles, organizations, settings).run(null);

        verify(resources).delete(oldResource);
        verify(grants).delete(oldGrant);
        verify(resources, never()).save(any());
        verify(grants, never()).save(any());
        verify(resources, never()).findByResourceTypeAndResourceId(eq("dataset"), anyLong());
    }
}
