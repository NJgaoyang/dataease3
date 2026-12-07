package io.dataease.enterprise.security;

import io.dataease.enterprise.repository.ResourceRepository;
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

    /**
     * An administrator's data-policy exemption belongs to the authenticated
     * request, not a share creator or client-supplied user ID. Organization
     * administrators are exempt only for datasets in their active organization.
     */
    public boolean bypassesDataRestrictions(Long datasetId, ResourceRepository resources) {
        if (V3UserUtil.getLink() != null || V3UserUtil.getProxy().isProxy()) return false;
        var actor = EnterpriseIdentityContext.get();
        if (actor == null || !actor.mfaVerified()
                || !Objects.equals(userId, actor.userId())
                || !Objects.equals(organizationId, actor.organizationId())) return false;
        if (systemAdmin && actor.systemAdmin()) return true;
        if (!actor.organizationAdmin() || datasetId == null || datasetId <= 0 || resources == null) return false;
        return resources.findByResourceTypeAndResourceId("dataset", datasetId)
                .filter(resource -> resource.isLeaf() && organizationId != null
                        && Objects.equals(organizationId, resource.getOrganizationId()))
                .isPresent();
    }

    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
