package io.dataease.ai.security.identity;

import io.dataease.ai.support.AiErrors;

import io.dataease.api.permissions.auth.api.InteractiveAuthApi;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.utils.CommunityUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import java.util.Objects;
import java.util.function.Supplier;

@Component
public class AiAccess {
    public record Identity(Long actor, Long organization, Long proxy, AiDeploymentMode.State deployment, String sessionFamily) {
        public Identity(Long actor, Long organization, Long proxy, AiDeploymentMode.State deployment) {
            this(actor, organization, proxy, deployment, null);
        }
    }
    private final ObjectProvider<InteractiveAuthApi> authorization;
    private final AiDeploymentMode deployment;
    private final ThreadLocal<Identity> verifiedUsage = new ThreadLocal<>();
    private final ThreadLocal<Identity> communityOwner = new ThreadLocal<>();
    public AiAccess(ObjectProvider<InteractiveAuthApi> authorization, AiDeploymentMode deployment) { this.authorization = authorization; this.deployment = deployment; }
    public AiDeploymentMode.State mode() { return deployment.current(); }
    public <T> T inDeploymentScope(Identity owner, Supplier<T> operation) {
        return deployment.inScope(owner.deployment(), operation);
    }
    /** Server-only proof of an accepted foreground use; cannot be constructed from request data. */
    public final class AcceptedUsage {
        private final Identity owner;
        private AcceptedUsage(Identity owner) { this.owner = owner; }
        private AiAccess issuer() { return AiAccess.this; }
    }
    public AcceptedUsage acceptUsage(Identity owner) {
        Identity previous = verifiedUsage.get(); verifiedUsage.remove();
        try {
            // A new question must recheck even when invoked inside an older accepted operation.
            verify(owner, false);
            return new AcceptedUsage(owner);
        } finally {
            if (previous == null) verifiedUsage.remove(); else verifiedUsage.set(previous);
        }
    }
    public <T> T withAcceptedUsage(AcceptedUsage accepted, Supplier<T> operation) {
        if (accepted == null || accepted.issuer() != this) throw AiErrors.error("forbidden");
        Identity previous = verifiedUsage.get(); verifiedUsage.set(accepted.owner);
        try {
            // verify still checks deployment; only the exact accepted usage identity skips storage.
            verify(accepted.owner, false);
            T result = operation.get();
            verify(accepted.owner, false);
            return result;
        } finally {
            if (previous == null) verifiedUsage.remove(); else verifiedUsage.set(previous);
        }
    }
    public Identity capture() {
        if (V3UserUtil.getUid() == null || V3UserUtil.getLink() != null) throw AiErrors.error("forbidden");
        AiDeploymentMode.State state = mode();
        if (state.mode() == AiDeploymentMode.Mode.COMMUNITY_RBAC) {
            var scoped = communityOwner.get();
            if (scoped == null) return deployment.communityIdentity().capture(state);
            var actor = EnterpriseIdentityContext.verifiedActor();
            if (actor == null || !Objects.equals(actor.userId(), scoped.actor())
                    || !Objects.equals(actor.organizationId(), scoped.organization())) throw AiErrors.error("forbidden");
            verify(scoped, false);
            return scoped;
        }
        Long proxy = V3UserUtil.getProxy().isProxy() ? V3UserUtil.getProxy().getProxyOid() : null;
        if (!state.organizations() && proxy != null) throw AiErrors.error("forbidden");
        Long org = !state.organizations() ? null : proxy != null ? proxy : V3UserUtil.isSysAdmin() ? null : V3UserUtil.getUser().getOid();
        return new Identity(V3UserUtil.getUid(), org, proxy, state);
    }
    public void verify(Identity identity, boolean configuration) {
        if (identity == null || !Objects.equals(identity.deployment(), mode())) throw AiErrors.error("conflict");
        if (identity.deployment().mode() == AiDeploymentMode.Mode.COMMUNITY_RBAC) {
            var actor = deployment.communityIdentity().resolve(identity).identity();
            var scoped = communityOwner.get();
            if (scoped != null || EnterpriseIdentityContext.get() != null
                    || V3UserUtil.getUid() != null || V3UserUtil.getLink() != null
                    || V3UserUtil.getProxy().isProxy()) {
                var installed = EnterpriseIdentityContext.verifiedActor();
                if (installed == null || !Objects.equals(V3UserUtil.getUid(), installed.userId())
                        || !Objects.equals(installed.userId(), actor.userId())
                        || !Objects.equals(installed.organizationId(), actor.organizationId())
                        || installed.systemAdmin() != actor.systemAdmin()
                        || installed.organizationAdmin() != actor.organizationAdmin())
                    throw AiErrors.error("forbidden");
                // A foreground request cannot borrow another live session family.
                // Workers have no request identity until inCommunityIdentity installs one.
                var bound = scoped == null ? deployment.communityIdentity().capture(identity.deployment()) : scoped;
                if (!identity.equals(bound)) throw AiErrors.error("forbidden");
            }
            // Model credentials and global AI settings are system administrator operations.
            if (configuration && !actor.systemAdmin()) throw AiErrors.error("forbidden");
            return;
        }
        if (!configuration && identity.equals(verifiedUsage.get())) return;
        InteractiveAuthApi api = authorization.getIfAvailable();
        if (!identity.deployment().organizations()) {
            if (identity.organization() != null || identity.proxy() != null) throw AiErrors.error("forbidden");
            if (api != null) {
                try { if (!Boolean.TRUE.equals(api.checkAiCommunityAllowed(identity.actor()))) throw AiErrors.error("forbidden"); }
                catch (RuntimeException failure) { throw AiErrors.error("forbidden"); }
            } else if (!deployment.substitute() || !Objects.equals(identity.actor(), 1L)) throw AiErrors.error("forbidden");
            return;
        }
        if (api != null) {
            try { if (!Boolean.TRUE.equals(api.checkAiAllowed(identity.actor(), identity.organization(), identity.proxy(), configuration))) throw AiErrors.error("forbidden"); }
            catch (RuntimeException e) { throw AiErrors.error("forbidden"); }
            return;
        }
        throw AiErrors.error("forbidden");
    }
    public void audit(Identity identity, Long targetOrganization) {
        verify(identity, false);
        if (identity.deployment().mode() == AiDeploymentMode.Mode.COMMUNITY_RBAC) {
            var actor = deployment.communityIdentity().resolve(identity).identity();
            if (!actor.systemAdmin() && (!actor.organizationAdmin()
                    || !Objects.equals(actor.organizationId(), targetOrganization))) throw AiErrors.error("forbidden");
            return;
        }
        if (!identity.deployment().organizations()) {
            if (!Objects.equals(identity.actor(), 1L) || identity.organization() != null || identity.proxy() != null || targetOrganization != null)
                throw AiErrors.error("forbidden");
            return;
        }
        InteractiveAuthApi api = authorization.getIfAvailable();
        try {
            if (api == null || !Boolean.TRUE.equals(api.checkAiAuditAccess(identity.actor(), identity.organization(), identity.proxy(), targetOrganization)))
                throw AiErrors.error("forbidden");
        } catch (RuntimeException unavailable) { throw AiErrors.error("forbidden"); }
        verify(identity, false);
    }
    <T> T inCommunityIdentity(Identity owner, Supplier<T> operation) {
        if (owner == null || !Objects.equals(owner.deployment(), mode())) throw AiErrors.error("conflict");
        var authenticated = deployment.communityIdentity().resolve(owner);
        var previous = EnterpriseIdentityContext.get();
        var previousOwner = communityOwner.get();
        if (V3UserUtil.getLink() != null || V3UserUtil.getProxy().isProxy()) throw AiErrors.error("forbidden");
        // A nested/foreground scope may only operate for the current authenticated owner.
        if (previous != null) {
            var captured = previousOwner == null ? capture() : previousOwner;
            if (!owner.equals(captured) || previous.systemAdmin() != authenticated.identity().systemAdmin()
                    || previous.organizationAdmin() != authenticated.identity().organizationAdmin())
                throw AiErrors.error("forbidden");
        } else if (V3UserUtil.getUid() != null || previousOwner != null) {
            throw AiErrors.error("forbidden");
        }
        var uid = V3UserUtil.getUid();
        var user = V3UserUtil.getUser();
        boolean admin = V3UserUtil.isSysAdmin();
        boolean community = CommunityUtils.isCommunityMode();
        var current = authenticated.identity();
        var installed = new EnterpriseIdentityContext.Identity(current.userId(), current.organizationId(),
                current.systemAdmin(), current.organizationAdmin(), previous == null ? null : previous.sessionId(), true);
        try {
            communityOwner.set(owner);
            EnterpriseIdentityContext.set(installed);
            V3UserUtil.clear();
            V3UserUtil.setUid(current.userId());
            V3UserUtil.setUser(new V3BaseUser(current.userId(), current.organizationId(),
                    authenticated.user().getAccount(), authenticated.user().getName(), authenticated.user().isEnabled()));
            V3UserUtil.setSystemAdmin(current.systemAdmin());
            CommunityUtils.setCommunityMode(true);
            T result = operation.get();
            var latest = deployment.communityIdentity().resolve(owner).identity();
            if (latest.systemAdmin() != current.systemAdmin() || latest.organizationAdmin() != current.organizationAdmin())
                throw AiErrors.error("forbidden");
            return result;
        } finally {
            EnterpriseIdentityContext.clear();
            V3UserUtil.clear();
            CommunityUtils.clear();
            if (previousOwner == null) communityOwner.remove(); else communityOwner.set(previousOwner);
            if (previous != null) {
                EnterpriseIdentityContext.set(previous);
                V3UserUtil.setUid(uid);
                V3UserUtil.setUser(user);
                V3UserUtil.setSystemAdmin(admin);
                CommunityUtils.setCommunityMode(community);
            }
        }
    }

    public String identity() { return binding(configurationIdentity()); }
    public Identity configurationIdentity() { Identity identity = capture(); verify(identity, true); return identity; }
    public java.util.List<InteractiveAuthApi.AiOrganization> organizations() {
        Identity identity = capture(); verify(identity, true);
        if (!identity.deployment().organizations()) return null;
        InteractiveAuthApi api = authorization.getIfAvailable();
        if (api == null) throw AiErrors.error("forbidden");
        try { var result = api.aiOrganizations(identity.actor(), identity.organization(), identity.proxy()); verify(identity, true); return result; }
        catch (RuntimeException e) { throw AiErrors.error("forbidden"); }
    }
    public static String binding(Identity identity) { return identity.actor() + ":" + identity.organization() + ":" + identity.proxy() + ":" + identity.deployment().mode() + ":" + identity.deployment().revision()
            + (identity.sessionFamily() == null ? "" : ":" + familyFingerprint(identity.sessionFamily())); }

    private static String familyFingerprint(String family) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(family.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
    public void configuration() { configurationIdentity(); }
}
