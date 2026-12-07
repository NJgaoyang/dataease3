package io.dataease.dataset.manage;

import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.exception.DEException;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RowPolicyIdentityTest {
    private final PermissionManage permissions = new PermissionManage();
    @org.junit.jupiter.api.BeforeEach void initCatalog() {
        var repository = org.mockito.Mockito.mock(io.dataease.enterprise.repository.ResourceRepository.class);
        var dataset = new io.dataease.enterprise.domain.ResourceEntity();
        dataset.setLeaf(true);
        dataset.setOrganizationId(1L);
        org.mockito.Mockito.when(repository.findByResourceTypeAndResourceId("dataset",7L))
                .thenReturn(java.util.Optional.of(dataset));
        org.springframework.test.util.ReflectionTestUtils.setField(permissions,"resourceCatalog",repository);
    }


    @AfterEach void cleanup() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    @Test void authenticatedSystemAdminIsExemptEvenWithoutLegacyFlag() {
        V3UserUtil.setUid(1L);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 1L, true, true, "session", true));
        assertTrue(permissions.getRowPermissionsTree(7L, 1L).isEmpty());
    }

    @Test void columnsUseSameAdministratorIdentityAndFailClosedWithoutIdentity() {
        var field = new io.dataease.extensions.datasource.dto.DatasetTableFieldDTO();
        field.setId(9L);
        field.setDataeaseName("f9");
        var fields = java.util.List.of(field);
        assertThrows(DEException.class, () -> permissions.filterColumnPermissions(fields, new java.util.HashMap<>(), 7L, null));
        V3UserUtil.setUid(1L);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 1L, true, true, "session", true));
        assertEquals(fields, permissions.filterColumnPermissions(fields, new java.util.HashMap<>(), 7L, 1L));
        assertThrows(DEException.class, () -> permissions.filterColumnPermissions(fields, new java.util.HashMap<>(), 7L, 2L));
    }

    @Test void userCannotSelectAnotherIdentity() {
        V3UserUtil.setUid(2L);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(2L, 1L, false, false, "session", true));
        assertThrows(DEException.class, () -> permissions.getRowPermissionsTree(7L, 1L));
    }

    @Test void missingIdentityCannotBecomeUnrestrictedQuery() {
        assertThrows(DEException.class, () -> permissions.getRowPermissionsTree(7L, null));
        V3UserUtil.setUid(1L);
        V3UserUtil.setSystemAdmin(true);
        assertThrows(DEException.class, () -> permissions.getRowPermissionsTree(7L, 1L));
    }

    @Test void shareCannotInheritSystemAdministratorExemption() {
        V3UserUtil.setUid(1L);
        V3UserUtil.setSystemAdmin(true);
        V3UserUtil.setLink(new LinkIdentity(5L, 1L, 6L, 1L));
        assertThrows(DEException.class, () -> permissions.getRowPermissionsTree(7L, 1L));
    }

    @Test void shareRequiresMatchingOrganizationIdentity() {
        V3UserUtil.setUid(1L);
        V3UserUtil.setLink(new LinkIdentity(5L, 1L, 6L, 1L));
        V3UserUtil.setUser(new io.dataease.permission.model.V3BaseUser(1L, 2L, "user", "User", true));
        assertThrows(DEException.class, () -> permissions.getRowPermissionsTree(7L, 1L));
    }
}
