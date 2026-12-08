package io.dataease.ai.security.identity;

import io.dataease.ai.support.AiErrors;
import io.dataease.enterprise.repository.UserSessionRepository;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.EnterpriseJwtService;
import io.dataease.permission.util.V3UserUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/** Identity bridge for independently implemented community RBAC, not a commercial license. */
@Service
public class CommunityAiIdentity {
    private final EnterpriseAccessService access;
    private final UserSessionRepository sessions;
    private final UserSecurityRepository security;

    public CommunityAiIdentity(EnterpriseAccessService access, UserSessionRepository sessions, UserSecurityRepository security) {
        this.access = access;
        this.sessions = sessions;
        this.security = security;
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public AiAccess.Identity capture(AiDeploymentMode.State deployment) {
        var actor = EnterpriseIdentityContext.verifiedActor();
        if (actor == null || actor.sessionId() == null || !Objects.equals(actor.userId(), V3UserUtil.getUid()))
            throw AiErrors.error("forbidden");
        access.requireFreshActor(actor);
        var session = sessions.findById(actor.sessionId()).orElseThrow(() -> AiErrors.error("forbidden"));
        String family = session.getSessionFamily() == null ? session.getId() : session.getSessionFamily();
        return new AiAccess.Identity(actor.userId(), actor.organizationId(), null, deployment, family);
    }

    /**
     * Resolve only an internally captured owner. A session family survives token rotation
     * but not logout, expiration or organization switching. Never mint a token or invent a
     * live HTTP session for a worker. Normal resource checks remain mandatory.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public EnterpriseAccessService.AuthenticatedActor resolve(AiAccess.Identity owner) {
        if (owner == null || owner.actor() == null || owner.organization() == null || owner.proxy() != null
                || owner.sessionFamily() == null || owner.sessionFamily().isBlank()
                || owner.deployment() == null || owner.deployment().mode() != AiDeploymentMode.Mode.COMMUNITY_RBAC)
            throw AiErrors.error("forbidden");
        if (sessions.countActiveFamily(owner.actor(), owner.organization(), owner.sessionFamily(), System.currentTimeMillis()) == 0
                || security.findById(owner.actor()).map(state -> state.isMustChangePassword()).orElse(false))
            throw AiErrors.error("forbidden");
        try {
            return access.authenticate(new EnterpriseJwtService.Claims(owner.actor(), owner.organization(), null, Long.MAX_VALUE, true));
        } catch (RuntimeException denied) {
            throw AiErrors.error("forbidden");
        }
    }
}
