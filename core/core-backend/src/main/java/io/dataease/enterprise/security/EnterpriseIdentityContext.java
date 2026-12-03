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
    public static void set(Identity identity) { CURRENT.set(identity); }
    public static void clear() { CURRENT.remove(); }

    public record Identity(Long userId, Long organizationId, boolean systemAdmin,
                           boolean organizationAdmin, String sessionId, boolean mfaVerified) { }
}
