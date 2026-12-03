package io.dataease.enterprise.service;

import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.init.MenuAuthorizationBootstrap;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrganizationMembershipSecurityTest {
    private OrganizationService service;
    private EnterpriseAccessService access;
    private MembershipService membership;
    private ResourceRepository resources;
    private ResourceGrantRepository grants;
    private EnterpriseJwtService sessions;
    private UserEntity user;

    @BeforeEach void setup(){
        access=mock(EnterpriseAccessService.class);
        membership=mock(MembershipService.class);
        resources=mock(ResourceRepository.class);
        grants=mock(ResourceGrantRepository.class);
        sessions=mock(EnterpriseJwtService.class);
        service=new OrganizationService(mock(OrganizationRepository.class),mock(MembershipRepository.class),
                mock(OrgMemberRepository.class),mock(RoleRepository.class),mock(UserRepository.class),
                access,membership,grants,mock(RowPolicyRepository.class),mock(ColumnPolicyRepository.class),
                mock(MenuAuthorizationBootstrap.class),resources,sessions);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"dataPolicyRevision",mock(io.dataease.enterprise.security.DataPolicyRevision.class));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,false,true,"s",true));
        user=new UserEntity();user.setId(200L);user.setDefaultOrgId(11L);
        when(access.requireUser(200L)).thenReturn(user);
        when(resources.findByOwnerId(200L)).thenReturn(List.of());
    }
    @AfterEach void cleanup(){EnterpriseIdentityContext.clear();}
    @Test void removeRevokesOnlyCurrentOrganization(){
        service.removeMember(200L,10L);
        verify(membership).removeUserFromOrg(200L,10L);
        verify(grants).deleteBySubjectTypeAndSubjectIdAndOrganizationId("USER",200L,10L);
        verify(sessions).revokeOrganization(200L,10L);
        verify(sessions,never()).revokeUser(any());
    }
    @Test void revokedActorCannotRemoveMember(){
        doThrow(new SecurityException("revoked")).when(access).requireFreshActor(any());
        assertThrows(SecurityException.class,()->service.removeMember(200L,10L));
        verifyNoInteractions(membership,grants,sessions);
    }
    @Test void cannotRemoveDefaultOrganization(){
        user.setDefaultOrgId(10L);
        assertThrows(IllegalStateException.class,()->service.removeMember(200L,10L));
        verifyNoInteractions(membership,grants,sessions);
    }
    @Test void cannotOrphanOwnedResource(){
        ResourceEntity resource=new ResourceEntity();resource.setOrganizationId(10L);
        when(resources.findByOwnerId(200L)).thenReturn(List.of(resource));
        assertThrows(IllegalStateException.class,()->service.removeMember(200L,10L));
        verifyNoInteractions(membership,grants,sessions);
    }
}
