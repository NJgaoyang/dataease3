package io.dataease.enterprise.security;

import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.permission.util.V3UserUtil;
import java.util.Objects;

/** One trusted row/column subject. A public link is never a superuser. */
public record DataPolicySubject(Long userId, Long organizationId, boolean systemAdmin) {
    public static DataPolicySubject resolve(Long requestedUserId) {
        Long uid = V3UserUtil.getUid();
        var actor = EnterpriseIdentityContext.get();
        var link = V3UserUtil.getLink();
        if (uid == null || (requestedUserId != null && !Objects.equals(uid, requestedUserId))
                || V3UserUtil.getProxy().isProxy()) throw denied();
        Long org;
        if (link == null) {
            if (actor == null || !actor.mfaVerified() || !Objects.equals(actor.userId(), uid)
                    || actor.organizationId() == null) throw denied();
            if (actor.systemAdmin()) return new DataPolicySubject(uid, actor.organizationId(), true);
            org = actor.organizationId();
        } else {
            if (actor != null || !Objects.equals(link.creator(), uid)) throw denied();
            org = link.orgId();
        }
        var user = V3UserUtil.getUser(uid);
        if (org == null || user == null || !Objects.equals(user.getOid(), org)) throw denied();
        return new DataPolicySubject(uid, org, false);
    }

    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
