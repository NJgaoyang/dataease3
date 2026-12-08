package io.dataease.enterprise.security;

import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.Locale;
import java.util.Objects;

/** Explicit, server-created worker context. Never share a mutable servlet request/response. */
public final class ChartBatchContext {
    private static final ThreadLocal<ChartBatchContext> CURRENT = new ThreadLocal<>();
    private final QueryPolicyGuard.Snapshot snapshot;
    private final String token;
    private final String requestId;

    private ChartBatchContext(QueryPolicyGuard.Snapshot snapshot, String token, String requestId) {
        this.snapshot = snapshot;
        this.token = token;
        this.requestId = requestId;
    }

    static ChartBatchContext current() { return CURRENT.get(); }
    QueryPolicyGuard.Snapshot snapshot() { return snapshot; }
    String token() { return token; }
    String requestId() { return requestId; }

    public interface Scope extends AutoCloseable {
        @Override void close();
    }

    public static Scope open(QueryPolicyGuard.Snapshot snapshot, String token, String requestId,
                             V3BaseUser user, Locale locale) {
        if (CURRENT.get() != null || EnterpriseIdentityContext.get() != null
                || RequestContextHolder.getRequestAttributes() != null
                || snapshot == null || snapshot.link() != null || snapshot.permissionsOnly()
                || snapshot.identity() == null || !snapshot.identity().mfaVerified()
                || snapshot.identity().sessionId() == null || token == null || token.isBlank()
                || requestId == null || !requestId.matches("[0-9a-f]{32}")
                || user == null || !Objects.equals(user.getId(), snapshot.identity().userId())
                || !Objects.equals(user.getOid(), snapshot.identity().organizationId())) {
            throw new SecurityException("Invalid chart batch worker context");
        }
        V3UserUtil.clear();
        var previousLocale = LocaleContextHolder.getLocaleContext();
        CURRENT.set(new ChartBatchContext(snapshot, token, requestId));
        EnterpriseIdentityContext.set(snapshot.identity());
        V3UserUtil.setUid(snapshot.identity().userId());
        V3UserUtil.setUser(new V3BaseUser(user.getId(), user.getOid(), user.getAccount(), user.getName(), user.getEnable()));
        V3UserUtil.setSystemAdmin(snapshot.identity().systemAdmin());
        LocaleContextHolder.setLocale(locale);
        return () -> {
            try {
                CURRENT.remove();
                EnterpriseIdentityContext.clear();
                V3UserUtil.clear();
            } finally {
                LocaleContextHolder.setLocaleContext(previousLocale);
            }
        };
    }
}
