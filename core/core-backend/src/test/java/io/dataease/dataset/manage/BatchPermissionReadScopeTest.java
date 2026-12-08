package io.dataease.dataset.manage;

import io.dataease.enterprise.security.DataPolicySubject;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.service.MembershipService;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BatchPermissionReadScopeTest {
    @AfterEach void clear(){ EnterpriseIdentityContext.clear(); V3UserUtil.clear(); }

    private List<Long> roles(PermissionManage permissions, PermissionManage.BatchReadState batch,
                             long uid, long org, String session) {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(uid,org,false,false,session,true));
        V3UserUtil.setUid(uid);
        try (var shared=permissions.openBatchReadScope(batch); var local=permissions.openQueryReadScope()) {
            var subject=DataPolicySubject.resolve(uid);
            return ReflectionTestUtils.invokeMethod(permissions,"policyRoles",subject);
        } finally { EnterpriseIdentityContext.clear(); V3UserUtil.clear(); }
    }

    @Test void membershipCacheIsBatchLocalAndKeyedByUserOrganizationAndSession() {
        var permissions=new PermissionManage();
        var membership=mock(MembershipService.class);
        ReflectionTestUtils.setField(permissions,"membershipService",membership);
        when(membership.roleIds(1L,10L)).thenReturn(List.of(101L));
        when(membership.roleIds(1L,20L)).thenReturn(List.of(202L));
        when(membership.roleIds(2L,10L)).thenReturn(List.of(303L));
        var batch=new PermissionManage.BatchReadState();
        assertEquals(List.of(101L),roles(permissions,batch,1,10,"a"));
        assertEquals(List.of(101L),roles(permissions,batch,1,10,"a"));
        verify(membership,times(1)).roleIds(1L,10L);
        assertEquals(List.of(202L),roles(permissions,batch,1,20,"b"));
        assertEquals(List.of(303L),roles(permissions,batch,2,10,"c"));
        assertEquals(List.of(101L),roles(permissions,batch,1,10,"d"));
        verify(membership,times(2)).roleIds(1L,10L);
        assertEquals(List.of(101L),roles(permissions,new PermissionManage.BatchReadState(),1,10,"a"));
        verify(membership,times(3)).roleIds(1L,10L);
        assertTrue(PermissionManage.matchesSubject("role",101L,1L,List.of(101L),List.of(10L),true));
        assertFalse(PermissionManage.matchesSubject("role",101L,2L,List.of(303L),List.of(10L),true));
        assertFalse(PermissionManage.matchesSubject("org",10L,1L,List.of(202L),List.of(20L),true));
    }
}
