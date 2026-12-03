package io.dataease.enterprise.security;

import io.dataease.enterprise.web.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommunityScopeTest {
    @Test void removedExternalProtocolImplementationsAreNotOnClasspath(){
        for(String name:new String[]{"EnterpriseCasServer","EnterpriseOauth2Server","EnterpriseOidcServer","EnterpriseSaml2Server"})
            assertThrows(ClassNotFoundException.class,()->Class.forName("io.dataease.enterprise.web."+name));
        for(String name:new String[]{"ExternalAuthorizationService","ExternalAuthConfigService","ExternalIdentityService","Saml2AuthorizationService","IdentityBindingService"})
            assertThrows(ClassNotFoundException.class,()->Class.forName("io.dataease.enterprise.service."+name));
    }
    @Test void localLoginAndEmptyStatusRemainAvailable(){
        assertTrue(EnterpriseApiAuthorizationInterceptor.disabledCommunityEndpoint(EnterpriseLoginServer.class,"platformLogin"));
        assertFalse(EnterpriseApiAuthorizationInterceptor.disabledCommunityEndpoint(EnterpriseLoginServer.class,"localLogin"));
        assertTrue(EnterpriseApiAuthorizationInterceptor.disabledCommunityEndpoint(EnterpriseUserServer.class,"createPlatform"));
        assertFalse(EnterpriseApiAuthorizationInterceptor.disabledCommunityEndpoint(EnterpriseUserServer.class,"create"));
        assertFalse(EnterpriseApiAuthorizationInterceptor.disabledCommunityEndpoint(EnterpriseAuthenticationSettingServer.class,"status"));
        assertTrue(new EnterpriseAuthenticationSettingServer().status().isEmpty());
    }
}
