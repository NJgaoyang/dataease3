package io.dataease.enterprise.service;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import org.junit.jupiter.api.*;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResourceOwnershipServiceTest extends MessageSourceTestSupport {
    private ResourceRepository resources;
    private UserRepository users;
    private EnterpriseAccessService access;
    private ResourceOwnershipService service;
    private ResourceEntity resource;
    private UserEntity target;
    @BeforeEach void setup(){
        resources=mock(ResourceRepository.class);users=mock(UserRepository.class);access=mock(EnterpriseAccessService.class);
        service=new ResourceOwnershipService(resources,users,mock(ResourceAuthorizationService.class),access);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"dataPolicyRevision",mock(io.dataease.enterprise.security.DataPolicyRevision.class));
        resource=new ResourceEntity();resource.setResourceId(20L);resource.setOwnerId(1L);resource.setOrganizationId(10L);
        target=new UserEntity();target.setId(2L);
        when(resources.findForUpdate("dataset",20L)).thenReturn(Optional.of(resource));
        when(users.findByIdForUpdate(2L)).thenReturn(Optional.of(target));
        when(access.hasOrganization(2L,10L)).thenReturn(true);
        when(access.forbidden()).thenReturn(io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden"));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,false,false,"s",true));
    }
    @AfterEach void cleanup(){EnterpriseIdentityContext.clear();}
    @Test void transferWithinSameOrganization(){
        service.transfer(new ResourceOwnershipService.Transfer("dataset",20L,1L,2L));
        assertEquals(2L,resource.getOwnerId());verify(resources).saveAndFlush(resource);
    }
    @Test void rejectsStaleOwner(){
        assertThrows(io.dataease.exception.DEException.class,()->service.transfer(new ResourceOwnershipService.Transfer("dataset",20L,3L,2L)));
        verify(resources,never()).saveAndFlush(any());
    }
    @Test void rejectsNonmember(){
        when(access.hasOrganization(2L,10L)).thenReturn(false);
        assertThrows(io.dataease.exception.DEException.class,()->service.transfer(new ResourceOwnershipService.Transfer("dataset",20L,1L,2L)));
        verify(resources,never()).saveAndFlush(any());
    }
}
