package io.dataease.enterprise.security;

import io.dataease.constant.AuthConstant;
import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.WhitelistUtils;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnterpriseAuthenticationFilterTest {
    @Test
    void missingTokenReturnsStructured401() throws Exception {
        var filter = new EnterpriseAuthenticationFilter(mock(EnterpriseJwtService.class),
                mock(EnterpriseAccessService.class), mock(UserSecurityRepository.class), mock(LinkTokenVerifier.class));
        var request = new MockHttpServletRequest("GET", "/de2api/user/info");
        request.addHeader("X-DE-Error-Contract", "2");
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        try (var whitelist = mockStatic(WhitelistUtils.class)) {
            filter.doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getHeader("X-DE-Error-Reason")).isEqualTo("UNAUTHENTICATED");
            assertThat(response.getContentAsString()).contains("i18n_user_not_logged_in");
            verifyNoInteractions(chain);
        }
    }

    @Test
    void authenticatedCachePolicyDisallowsStorage(){
        var response=new MockHttpServletResponse();
        response.setHeader("Cache-Control","public, max-age=3600");
        EnterpriseAuthenticationFilter.preventSharedCaching(response);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
        assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
    }

    @Test
    void shareAuthorizationHasIdentityAndDownstreamErrorsAreNotReplaced() throws Exception {
        var jwt = mock(EnterpriseJwtService.class);
        var access = mock(EnterpriseAccessService.class);
        var security = mock(UserSecurityRepository.class);
        var verifier = mock(LinkTokenVerifier.class);
        var filter = new EnterpriseAuthenticationFilter(jwt, access, security, verifier);
        var identity = new LinkIdentity(10L, 20L, 30L, 40L);
        var user = new UserEntity();
        user.setId(20L);
        user.setAccount("owner");
        user.setName("owner");
        when(verifier.verify("test-token")).thenReturn(identity);
        when(access.requireUser(20L)).thenReturn(user);
        var request = new MockHttpServletRequest("GET", "/de2api/dataVisualization/findDvType/30");
        request.addHeader(AuthConstant.LINK_TOKEN_KEY, "test-token");
        var response = new MockHttpServletResponse();
        doAnswer(invocation -> {
            assertThat(V3UserUtil.getLink()).isEqualTo(identity);
            return null;
        }).when(verifier).checkRequestPath(request.getRequestURI(), "GET");

        try (var whitelist = mockStatic(WhitelistUtils.class)) {
            assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
                assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
                assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
                throw new IllegalStateException("downstream");
            })).isInstanceOf(IllegalStateException.class).hasMessage("downstream");
            assertThat(response.getStatus()).isNotEqualTo(401);
            assertThat(V3UserUtil.getLink()).isNull();
            verify(verifier).checkRequestPath(request.getRequestURI(), "GET");
        }
    }

    @Test
    void disabledOrLockedCreatorCannotOpenShare() throws Exception {
        var access=mock(EnterpriseAccessService.class);
        var verifier=mock(LinkTokenVerifier.class);
        var filter=new EnterpriseAuthenticationFilter(mock(EnterpriseJwtService.class),access,
                mock(UserSecurityRepository.class),verifier);
        var identity=new LinkIdentity(10L,20L,30L,40L);
        var owner=new UserEntity();
        owner.setId(20L);
        when(verifier.verify("share-token")).thenReturn(identity);
        when(access.requireUser(20L)).thenReturn(owner);
        try(var whitelist=mockStatic(WhitelistUtils.class)){
            for(boolean locked:new boolean[]{false,true}){
                owner.setEnabled(locked);
                owner.setLocked(locked);
                var req=new MockHttpServletRequest("GET","/de2api/community/query-policy/revision");
                req.addHeader(AuthConstant.LINK_TOKEN_KEY,"share-token");
                var response=new MockHttpServletResponse();
                var chain=mock(FilterChain.class);
                filter.doFilter(req,response,chain);
                assertThat(response.getStatus()).isEqualTo(401);
                verifyNoInteractions(chain);
                assertThat(V3UserUtil.getLink()).isNull();
            }
        }
    }
}
