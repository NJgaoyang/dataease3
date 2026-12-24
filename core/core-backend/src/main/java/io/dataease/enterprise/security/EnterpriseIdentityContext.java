package io.dataease.enterprise.security;

import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;

public final class EnterpriseIdentityContext {
    private static final ThreadLocal<Identity> CURRENT = new ThreadLocal<>();
    private EnterpriseIdentityContext() {}

    public static Identity get() { return CURRENT.get(); }
    public static Identity require() {
        Identity identity = CURRENT.get();
        if (identity == null) throw DEException.of(ErrorCategory.UNAUTHENTICATED, "i18n_user_not_logged_in");
        return identity;
    }
    /** Resource access is never granted by a share token or an unsupported proxy identity. */
    public static Identity verifiedActor() {
        Identity actor = CURRENT.get();
        if (actor == null || !actor.mfaVerified() || actor.userId() == null || actor.organizationId() == null
                || io.dataease.permission.util.V3UserUtil.getLink() != null
                || io.dataease.permission.util.V3UserUtil.getProxy().isProxy()) return null;
        return actor;
    }
    public static Identity requireVerifiedActor() {
        Identity actor = verifiedActor();
        if (actor == null) throw DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
        return actor;
    }
    public static void set(Identity identity) { CURRENT.set(identity); }
    public static void clear() { CURRENT.remove(); }

    public record Identity(Long userId, Long organizationId, boolean systemAdmin,
                           boolean organizationAdmin, String sessionId, boolean mfaVerified, boolean mobile) {
        public Identity(Long userId, Long organizationId, boolean systemAdmin, boolean organizationAdmin,
                        String sessionId, boolean mfaVerified) {
            this(userId, organizationId, systemAdmin, organizationAdmin, sessionId, mfaVerified, false);
        }
    }
}
