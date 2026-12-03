package io.dataease.websocket.auth;

import io.dataease.enterprise.domain.UserSecurityEntity;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.EnterpriseJwtService;
import io.dataease.utils.LocalModelUtils;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CommunityWebSocketAuthServiceTest {
    @Test
    void usesLiveMultiUserSessionAndRejectsRevocationAndIncompleteLogin() {
        var jwt = mock(EnterpriseJwtService.class);
        var access = mock(EnterpriseAccessService.class);
        var security = mock(UserSecurityRepository.class);
        var auth = new CommunityWebSocketAuthService(jwt, access, security);
        var claims = new EnterpriseJwtService.Claims(42L, 7L, "session", Long.MAX_VALUE, true);
        var verified = new EnterpriseIdentityContext.Identity(42L, 7L, false, false, "session", true);
        when(jwt.verify("token")).thenReturn(claims);
        when(access.identity(claims)).thenReturn(verified);
        when(security.findById(42L)).thenReturn(Optional.empty());
        try (var model = mockStatic(LocalModelUtils.class)) {
            model.when(LocalModelUtils::isDesktop).thenReturn(false);
            assertThat(auth.authenticate(null)).isNull();
            assertThat(auth.authenticate("token")).isEqualTo(42L);

            var password = mock(UserSecurityEntity.class);
            when(password.isMustChangePassword()).thenReturn(true);
            when(security.findById(42L)).thenReturn(Optional.of(password));
            assertThat(auth.authenticate("token")).isNull();

            when(security.findById(42L)).thenReturn(Optional.empty());
            when(access.identity(claims)).thenReturn(
                    new EnterpriseIdentityContext.Identity(42L, 7L, false, false, "session", false));
            assertThat(auth.authenticate("token")).isNull();

            when(jwt.verify("token")).thenThrow(new SecurityException("revoked"));
            assertThat(auth.authenticate("token")).isNull();
        }
    }
}
