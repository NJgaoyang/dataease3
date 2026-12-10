package io.dataease.ai.security.identity;

import io.dataease.ai.support.AiErrors;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.function.Supplier;

/** Independent runtime: AI authorization is provided exclusively by community RBAC. */
@Component
public class AiDeploymentMode {
    // Historical task JSON can still be parsed. Legacy states cannot authorize execution.
    public enum Mode { COMMUNITY, LICENSED, COMMUNITY_RBAC }
    public record State(Mode mode, String revision) {
        public State { Objects.requireNonNull(mode); Objects.requireNonNull(revision); }
        public boolean organizations() { return mode == Mode.LICENSED || mode == Mode.COMMUNITY_RBAC; }
    }
    private static final State COMMUNITY_RBAC = new State(Mode.COMMUNITY_RBAC, "community-rbac-v1");
    private final ApplicationContext beans;
    public AiDeploymentMode(ApplicationContext beans) { this.beans = beans; }

    CommunityAiIdentity communityIdentity() {
        return beans == null ? null : beans.getBeanProvider(CommunityAiIdentity.class).getIfAvailable();
    }

    public boolean substitute() { return false; }

    public State current() {
        if (communityIdentity() == null) throw AiErrors.error("configuration_unavailable");
        return COMMUNITY_RBAC;
    }

    public <T> T inScope(State expected, Supplier<T> operation) {
        if (!Objects.equals(current(), expected)) throw AiErrors.error("conflict");
        return operation.get();
    }
}
