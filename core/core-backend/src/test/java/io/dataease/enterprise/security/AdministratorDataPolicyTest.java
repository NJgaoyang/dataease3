package io.dataease.enterprise.security;

import io.dataease.dataset.manage.PermissionManage;
import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.repository.ResourceRepository;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ColumnPermissionItem;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdministratorDataPolicyTest extends io.dataease.testutil.MessageSourceTestSupport {
    private final ResourceRepository resources = mock(ResourceRepository.class);

    private void login(boolean system, boolean organization) {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, system, organization, "s", true));
        V3UserUtil.setUid(100L);
        V3UserUtil.setUser(new V3BaseUser(100L, 10L, "user", "User", true));
        V3UserUtil.setSystemAdmin(system);
    }

    private ResourceEntity dataset(long org) {
        var row = new ResourceEntity();
        row.setOrganizationId(org);
        row.setLeaf(true);
        return row;
    }

    @AfterEach
    void clear() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    @Test
    void organizationAdminBypassesRowsAndColumnsForOwnDatasetOnly() {
        login(false, true);
        when(resources.findByResourceTypeAndResourceId("dataset", 200L)).thenReturn(Optional.of(dataset(10L)));
        when(resources.findByResourceTypeAndResourceId("dataset", 201L)).thenReturn(Optional.of(dataset(11L)));
        var subject = DataPolicySubject.resolve(null);
        assertTrue(subject.bypassesDataRestrictions(200L, resources));
        assertFalse(subject.bypassesDataRestrictions(201L, resources));
        assertFalse(subject.bypassesDataRestrictions(999L, resources));
        var permissions = new PermissionManage();
        ReflectionTestUtils.setField(permissions, "resourceCatalog", resources);
        var field = new DatasetTableFieldDTO();
        field.setId(300L);
        var masks = new HashMap<String, ColumnPermissionItem>();
        assertEquals(List.of(field), permissions.filterColumnPermissions(List.of(field), masks, 200L, null));
        assertTrue(masks.isEmpty());
        assertTrue(permissions.getRowPermissionsTree(200L, null).isEmpty());
        // No policy service is installed: an out-of-scope request must fail closed.
        assertThrows(io.dataease.exception.DEException.class,
                () -> permissions.getRowPermissionsTree(201L, null));
    }

    @Test
    void systemAdminExemptionRemainsGlobalAndOrdinaryUserIsNotExempt() {
        login(true, false);
        when(resources.findByResourceTypeAndResourceId("dataset", 201L)).thenReturn(Optional.of(dataset(11L)));
        assertTrue(DataPolicySubject.resolve(null).bypassesDataRestrictions(201L, resources));
        assertFalse(DataPolicySubject.resolve(null).bypassesDataRestrictions(999L, resources));
        login(false, false);
        assertFalse(DataPolicySubject.resolve(null).bypassesDataRestrictions(201L, resources));
        assertThrows(io.dataease.exception.DEException.class, () -> DataPolicySubject.resolve(999L));
    }

    @Test
    void linkVisitorNeverInheritsAdministratorDataExemption() {
        login(true, true);
        EnterpriseIdentityContext.clear();
        V3UserUtil.setLink(new LinkIdentity(100L, 10L, 200L, 1L));
        // Resolve against the actual link creator/org rather than a stale admin identity.
        var link = V3UserUtil.getLink();
        V3UserUtil.setUid(link.creator());
        V3UserUtil.setUser(new V3BaseUser(link.creator(), link.orgId(), "share", "Share", true));
        assertFalse(DataPolicySubject.resolve(null).bypassesDataRestrictions(200L, resources));
    }
}
