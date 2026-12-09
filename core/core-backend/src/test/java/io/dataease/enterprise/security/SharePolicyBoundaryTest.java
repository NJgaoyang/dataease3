package io.dataease.enterprise.security;

import io.dataease.constant.AuthConstant;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.enterprise.web.EnterpriseRowPermissionsServer;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SharePolicyBoundaryTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test void gatewayAliasCannotBypassAdministrativePathRestriction(){
        var verifier=new EnterpriseLinkTokenVerifier(null,null,null,null);
        for(String path:new String[]{"/user/info","/dataset/rowPermissions/authObjs/1/user",
                "/dataset/columnPermissions/pager/1/1/10"}){
            assertThrows(IllegalArgumentException.class,()->verifier.checkRequestPath(path,"GET"));
            assertThrows(IllegalArgumentException.class,()->verifier.checkRequestPath(AuthConstant.DE_API_PREFIX+path,"GET"));
        }
        assertDoesNotThrow(()->verifier.checkRequestPath(AuthConstant.DE_API_PREFIX+"/community/query-policy/revision","GET"));
    }
    @Test void policyControllerIsNotAvailableToShareVisitors()throws Exception{
        var auth=mock(ResourceAuthorizationService.class);
        var interceptor=new EnterpriseApiAuthorizationInterceptor(auth);
        var controller=new EnterpriseRowPermissionsServer(null,null,null,null,auth);
        var handler=new HandlerMethod(controller,EnterpriseRowPermissionsServer.class.getMethod("authObjs",Long.class,String.class));
        V3UserUtil.setLink(new LinkIdentity(1L,2L,3L,4L));
        try{
            var response=new MockHttpServletResponse();
            assertFalse(interceptor.preHandle(new MockHttpServletRequest(),response,handler));
            assertEquals(403,response.getStatus());
            verifyNoInteractions(auth);
        }finally{V3UserUtil.clear();}
    }
    @Test void listingRowPermissionSubjectsRequiresDatasetAuthorization(){
        var auth=mock(ResourceAuthorizationService.class);
        var controller=new EnterpriseRowPermissionsServer(null,null,null,null,auth);
        doThrow(new SecurityException("denied")).when(auth).require(any());
        assertThrows(SecurityException.class,()->controller.authObjs(1L,"user"));
        verify(auth).require(any());
    }

    @Test void managementAndLineageControllersAreExcludedFromShareScope(){
        assertTrue(EnterpriseApiAuthorizationInterceptor.shareForbiddenController(io.dataease.enterprise.web.EnterpriseSysVariableServer.class));
        assertTrue(EnterpriseApiAuthorizationInterceptor.shareForbiddenController(io.dataease.enterprise.web.ResourceOwnershipServer.class));
        assertTrue(EnterpriseApiAuthorizationInterceptor.shareForbiddenController(io.dataease.enterprise.web.LineageServer.class));
        assertTrue(EnterpriseApiAuthorizationInterceptor.shareForbiddenController(io.dataease.enterprise.web.EnterpriseSessionServer.class));
        assertFalse(EnterpriseApiAuthorizationInterceptor.shareForbiddenController(io.dataease.enterprise.web.QueryPolicyServer.class));
        assertFalse(EnterpriseApiAuthorizationInterceptor.shareForbiddenController(io.dataease.enterprise.web.EnterpriseCapabilityServer.class));
    }

    @Test void subjectTreeCannotBeReadWithoutDatasetAuthorization(){
        var auth=mock(ResourceAuthorizationService.class);
        var controller=new EnterpriseRowPermissionsServer(null,null,null,null,auth);
        var request=new io.dataease.api.permissions.auth.dto.PermissionSubjectRequest();
        assertThrows(io.dataease.exception.DEException.class,()->controller.subjectTree(request));
        request.setDatasetId(1L);
        doThrow(new SecurityException("denied")).when(auth).require(any());
        assertThrows(SecurityException.class,()->controller.subjectTree(request));
        verify(auth).require(any());
    }
}
