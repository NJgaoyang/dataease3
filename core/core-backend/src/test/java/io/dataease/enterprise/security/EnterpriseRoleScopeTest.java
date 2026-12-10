package io.dataease.enterprise.security;

import io.dataease.enterprise.domain.MembershipEntity;
import io.dataease.enterprise.domain.RoleEntity;
import io.dataease.enterprise.repository.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnterpriseRoleScopeTest extends io.dataease.testutil.MessageSourceTestSupport {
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

    @Test void authenticationReturnsTheSameVerifiedUserWithoutSecondLookup() {
        var users=mock(UserRepository.class);
        var organizations=mock(OrganizationRepository.class);
        var roles=mock(RoleRepository.class);
        var assignments=mock(MembershipRepository.class);
        var members=mock(OrgMemberRepository.class);
        var access=new EnterpriseAccessService(users,organizations,roles,assignments,members);
        var user=new io.dataease.enterprise.domain.UserEntity();
        user.setId(7L);
        when(users.findById(7L)).thenReturn(java.util.Optional.of(user));
        when(organizations.existsById(10L)).thenReturn(true);
        when(assignments.findByUserId(7L)).thenReturn(List.of(assignment(4L)));
        when(roles.findAllById(any())).thenReturn(List.of(role(4L,null,EnterpriseRoles.SYSTEM_ADMIN,true)));
        var claims=new EnterpriseJwtService.Claims(7L,10L,"s",Long.MAX_VALUE,true);
        var authenticated=access.authenticate(claims);
        assertSame(user,authenticated.user());
        assertTrue(authenticated.identity().systemAdmin());
        verify(users,times(1)).findById(7L);
        user.setLocked(true);
        assertThrows(SecurityException.class,()->access.authenticate(claims));
    }

    @Test void organizationAdministratorCannotWriteChildOrganizationFromParentSession(){
        var organizations=mock(OrganizationRepository.class);
        var members=mock(OrgMemberRepository.class);
        var access=new EnterpriseAccessService(mock(UserRepository.class),organizations,
                mock(RoleRepository.class),mock(MembershipRepository.class),members);
        var child=new io.dataease.enterprise.domain.OrganizationEntity();
        child.setId(20L);child.setParentId(10L);
        when(organizations.findById(20L)).thenReturn(java.util.Optional.of(child));
        when(members.existsByUserIdAndOrganizationId(7L,10L)).thenReturn(true);
        when(members.existsByUserIdAndOrganizationId(7L,20L)).thenReturn(true);
        try {
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L,10L,false,true,"s",true));
            assertDoesNotThrow(()->access.requireOrganizationAccess(10L,true));
            assertThrows(io.dataease.exception.DEException.class,()->access.requireOrganizationAccess(20L,true));
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L,10L,true,false,"s",true));
            assertDoesNotThrow(()->access.requireOrganizationAccess(20L,true));
        } finally {EnterpriseIdentityContext.clear();}
    }

    @Test void restrictedOrPublicIdentityCannotUseAdministrativeRoleFlags() {
        var access = new EnterpriseAccessService(mock(UserRepository.class), mock(OrganizationRepository.class),
                mock(RoleRepository.class), mock(MembershipRepository.class), mock(OrgMemberRepository.class));
        try {
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L, 10L, true, true, "pending", false));
            assertThrows(io.dataease.exception.DEException.class, access::requireSystemAdmin);
            assertThrows(io.dataease.exception.DEException.class, () -> access.requireOrganizationAccess(10L, false));
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L, 10L, true, false, "verified", true));
            assertDoesNotThrow(access::requireSystemAdmin);
            io.dataease.permission.util.V3UserUtil.setLink(new io.dataease.permission.model.LinkIdentity(7L, 10L, 200L, 1L));
            assertThrows(io.dataease.exception.DEException.class, access::requireSystemAdmin);
            assertThrows(io.dataease.exception.DEException.class, () -> access.requireOrganizationAccess(10L, true));
        } finally {
            EnterpriseIdentityContext.clear();
            io.dataease.permission.util.V3UserUtil.clear();
        }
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
