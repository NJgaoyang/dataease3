package io.dataease.enterprise.service;

import io.dataease.api.permissions.role.dto.RoleCreator;
import io.dataease.api.permissions.role.dto.RoleEditor;
import io.dataease.enterprise.domain.RoleEntity;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.utils.IDUtils;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomRoleLifecycleTest {
    private RoleRepository roles;
    private EnterpriseAccessService access;
    private ResourceGrantRepository grants;
    private RoleService service;
    @BeforeEach void setup(){
        roles=mock(RoleRepository.class);
        access=mock(EnterpriseAccessService.class);
        grants=mock(ResourceGrantRepository.class);
        service=new RoleService(roles,mock(MembershipRepository.class),access,mock(MembershipService.class),grants,
                mock(RowPolicyRepository.class),mock(ColumnPolicyRepository.class));
        ReflectionTestUtils.setField(service,"dataPolicyRevision",mock(DataPolicyRevision.class));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,true,true,"s",true));
    }
    @AfterEach void cleanup(){EnterpriseIdentityContext.clear();}
    @Test void legacyAnalystRequestCreatesEmptyCustomRole(){
        var req=new RoleCreator();req.setName("财务");req.setTypeCode(7);
        when(roles.save(any())).thenAnswer(invocation->invocation.getArgument(0));
        try(var ids=mockStatic(IDUtils.class)){
            ids.when(IDUtils::snowID).thenReturn(123L);
            assertEquals(123L,service.create(req));
        }
        verify(roles).save(argThat(r->r.getTypeCode()==0 && !r.isBuiltIn() && r.getOrganizationId()==10L));
        verifyNoInteractions(grants);
    }
    @Test void noClientCanCreateAdministratorThroughCustomRoleApi(){
        for(int type:new int[]{9,10,99}){
            var req=new RoleCreator();req.setName("forged");req.setTypeCode(type);
            assertThrows(IllegalArgumentException.class,()->service.create(req));
        }
        verify(roles,never()).save(any());
    }
    @Test void oldTemplatesExposeSameTypeAndKeepTheirIds(){
        var ordinary=role(11L,0);var analyst=role(12L,7);var admin=role(13L,9);
        when(roles.findByOrganizationIdOrderByBuiltInDescNameAsc(10L)).thenReturn(List.of(ordinary,analyst,admin));
        var response=service.query(10L);
        assertEquals(List.of(11L,12L,13L),response.stream().map(r->r.getId()).toList());
        assertEquals(List.of(0,0,9),response.stream().map(r->r.getTypeCode()).toList());
        verifyNoInteractions(grants);
    }
    @Test void builtInBusinessTemplateCanBeRenamedWithoutChangingTypeOrIdentity(){
        var role=role(12L,7);
        when(access.requireRole(12L)).thenReturn(role);
        var edit=new RoleEditor();edit.setId(12L);edit.setName("运营");edit.setDesc("template");
        service.edit(edit);
        assertEquals("运营",role.getName());
        assertEquals(7,role.getTypeCode());
        assertEquals(12L,role.getId());
        verify(roles).save(role);
        verifyNoInteractions(grants);
    }
    private static RoleEntity role(long id,int type){
        var role=new RoleEntity();role.setId(id);role.setOrganizationId(10L);
        role.setTypeCode(type);role.setBuiltIn(true);role.setName("role"+id);return role;
    }
}
