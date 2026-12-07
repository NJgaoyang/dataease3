package io.dataease.websocket.auth;

import io.dataease.enterprise.domain.UserSecurityEntity;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.EnterpriseJwtService;
import io.dataease.utils.LocalModelUtils;
import io.dataease.websocket.WebSocketAuthService;
import org.apache.commons.lang3.StringUtils;

/** Authenticate standalone WebSocket connections against the same live session as HTTP APIs. */
public class CommunityWebSocketAuthService implements WebSocketAuthService {
    private final EnterpriseJwtService jwt;
    private final EnterpriseAccessService access;
    private final UserSecurityRepository security;

    public CommunityWebSocketAuthService(EnterpriseJwtService jwt, EnterpriseAccessService access,
                                         UserSecurityRepository security) {
        this.jwt = jwt;
        this.access = access;
        this.security = security;
    }

    @Override
    public Long authenticate(String token) {
        if (LocalModelUtils.isDesktop()) {
            return 1L;
        }
        if (StringUtils.isBlank(token)) {
            return null;
        }
        try {
            var identity = access.identity(jwt.verify(token));
            if (!identity.mfaVerified() || security.findById(identity.userId())
                    .map(UserSecurityEntity::isMustChangePassword).orElse(false)) {
                return null;
            }
            return identity.userId();
        } catch (RuntimeException e) {
            // Fail closed on invalid or revoked sessions and unavailable identity data.
            return null;
        }
    }
}
