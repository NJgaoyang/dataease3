package io.dataease.enterprise.security;

import io.dataease.enterprise.domain.MembershipEntity;
import io.dataease.enterprise.domain.RoleEntity;
import io.dataease.enterprise.repository.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnterpriseRoleScopeTest {
    @Test void wrongOrganizationAndFakeSystemRoleCannotGrantAdministrator() {
        var assignments = mock(MembershipRepository.class);
        var roles = mock(RoleRepository.class);
        var access = new EnterpriseAccessService(mock(UserRepository.class), mock(OrganizationRepository.class),
                roles, assignments, mock(OrgMemberRepository.class));
        var foreign = role(1L, 20L, EnterpriseRoles.ORG_ADMIN, true);
        var fake = role(2L, 10L, EnterpriseRoles.SYSTEM_ADMIN, true);
        var local = role(3L, 10L, EnterpriseRoles.ORG_ADMIN, false);
        var global = role(4L, null, EnterpriseRoles.SYSTEM_ADMIN, true);
        when(assignments.findByUserId(7L)).thenReturn(List.of(assignment(1L), assignment(2L)));
        when(roles.findAllById(any())).thenReturn(List.of(foreign, fake, local, global));
        assertFalse(access.isSystemAdmin(7L));
        assertFalse(access.isOrganizationAdmin(7L, 10L));
        assertTrue(access.roleIds(7L, 10L).isEmpty());
        when(assignments.findByUserId(7L)).thenReturn(List.of(assignment(3L), assignment(4L)));
        assertTrue(access.isSystemAdmin(7L));
        assertTrue(access.isOrganizationAdmin(7L, 10L));
        assertFalse(access.isOrganizationAdmin(7L, 20L));
        assertEquals(List.of(3L, 4L), access.roleIds(7L, 10L));
    }

    private static MembershipEntity assignment(Long role) {
        var m = new MembershipEntity();
        m.setUserId(7L);
        m.setOrganizationId(10L);
        m.setRoleId(role);
        return m;
    }

    private static RoleEntity role(Long id, Long org, int type, boolean builtIn) {
        var r = new RoleEntity();
        r.setId(id);
        r.setOrganizationId(org);
        r.setTypeCode(type);
        r.setBuiltIn(builtIn);
        return r;
    }
}
