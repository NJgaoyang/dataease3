package io.dataease.enterprise.security;

import io.dataease.enterprise.repository.ResourceRepository;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.permission.util.V3UserUtil;
import java.util.Objects;

/** One trusted row/column subject. A public link is never a superuser. */
public record DataPolicySubject(Long userId, Long organizationId, boolean systemAdmin) {
    public static DataPolicySubject resolve(Long requestedUserId) {
        var link = V3UserUtil.getLink();
        if (V3UserUtil.getProxy().isProxy()) throw denied();
        if (link == null) {
            var actor = EnterpriseIdentityContext.requireVerifiedActor();
            if (requestedUserId != null && !Objects.equals(actor.userId(), requestedUserId)) throw denied();
            Long legacyUid = V3UserUtil.getUid();
            if (legacyUid != null && !Objects.equals(actor.userId(), legacyUid)) throw denied();
            return new DataPolicySubject(actor.userId(), actor.organizationId(), actor.systemAdmin());
        }
        if (EnterpriseIdentityContext.get() != null || link.creator() == null || link.orgId() == null
                || (requestedUserId != null && !Objects.equals(link.creator(), requestedUserId))
                || !Objects.equals(link.creator(), V3UserUtil.getUid())) throw denied();
        var sharedUser = V3UserUtil.getUser(link.creator());
        if (sharedUser == null || !Objects.equals(sharedUser.getOid(), link.orgId())) throw denied();
        return new DataPolicySubject(link.creator(), link.orgId(), false);
    }

    /**
     * An administrator's data-policy exemption belongs to the authenticated
     * request, not a share creator or client-supplied user ID. Organization
     * administrators are exempt only for datasets in their active organization.
     */
    public boolean bypassesDataRestrictions(Long datasetId, ResourceRepository resources) {
        if (datasetId == null || datasetId <= 0) return false;
        var actor = EnterpriseIdentityContext.verifiedActor();
        if (actor == null
                || !Objects.equals(userId, actor.userId())
                || !Objects.equals(organizationId, actor.organizationId())) return false;
        if (resources == null || (!actor.systemAdmin() && !actor.organizationAdmin())) return false;
        return resources.findByResourceTypeAndResourceId("dataset", datasetId)
                .filter(resource -> resource.isLeaf() && resource.getOrganizationId() != null
                        && ((systemAdmin && actor.systemAdmin())
                        || (actor.organizationAdmin() && Objects.equals(organizationId, resource.getOrganizationId()))))
                .isPresent();
    }

    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
