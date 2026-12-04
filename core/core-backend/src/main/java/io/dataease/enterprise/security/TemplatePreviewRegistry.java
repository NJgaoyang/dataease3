package io.dataease.enterprise.security;

import com.fasterxml.jackson.core.type.TypeReference;
import io.dataease.enterprise.domain.TemplatePreviewEntity;
import io.dataease.enterprise.repository.TemplatePreviewRepository;
import io.dataease.enterprise.repository.UserSessionRepository;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.template.dao.auto.mapper.VisualizationTemplateExtendDataRepository;
import io.dataease.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Persist preview ownership across restarts; authorization remains scoped to one login lineage. */
@Service
public class TemplatePreviewRegistry {
    private final TemplatePreviewRepository previews;
    private final UserSessionRepository sessions;
    private final VisualizationTemplateExtendDataRepository cache;
    private static final long LIFETIME = 8L * 60 * 60 * 1000;

    public TemplatePreviewRegistry(TemplatePreviewRepository previews, UserSessionRepository sessions,
            VisualizationTemplateExtendDataRepository cache) {
        this.previews = previews; this.sessions = sessions; this.cache = cache;
    }

    private record Owner(Long uid, Long org, String family) {}

    private Owner owner() {
        var actor = EnterpriseIdentityContext.require();
        if (V3UserUtil.getLink() != null || V3UserUtil.getProxy().isProxy()
                || !actor.mfaVerified() || actor.sessionId() == null || actor.organizationId() == null
                || !Objects.equals(actor.userId(), V3UserUtil.getUid())) throw denied();
        var session = sessions.findById(actor.sessionId()).orElseThrow(TemplatePreviewRegistry::denied);
        if (session.getRevokedAt() != null || session.getExpiresAt() <= System.currentTimeMillis()
                || !Objects.equals(session.getUserId(), actor.userId())
                || !Objects.equals(session.getOrganizationId(), actor.organizationId())) throw denied();
        return new Owner(actor.userId(), actor.organizationId(),
                session.getSessionFamily() == null ? session.getId() : session.getSessionFamily());
    }

    @Transactional
    public void register(Long sceneId, Set<Long> chartIds) {
        Owner owner = owner();
        long now = System.currentTimeMillis();
        if (sceneId == null || sceneId <= 0 || chartIds == null || chartIds.size() > 4096
                || chartIds.stream().anyMatch(id -> id == null || id <= 0)
                || previews.existsById(sceneId)
                || previews.countByUserIdAndConsumedFalseAndExpiresAtGreaterThan(owner.uid(), now) >= 128)
            throw denied();
        var row = new TemplatePreviewEntity();
        row.setSceneId(sceneId); row.setUserId(owner.uid()); row.setOrganizationId(owner.org());
        row.setSessionFamily(owner.family()); row.setExpiresAt(now + LIFETIME);
        row.setChartIds(Objects.requireNonNull(JsonUtil.toJSONString(chartIds)).toString()); row.setConsumed(false);
        previews.saveAndFlush(row);
    }

    private void requireOwner(TemplatePreviewEntity row) {
        Owner owner = owner();
        if (row.isConsumed() || row.getExpiresAt() <= System.currentTimeMillis()
                || !Objects.equals(row.getUserId(), owner.uid())
                || !Objects.equals(row.getOrganizationId(), owner.org())
                || !Objects.equals(row.getSessionFamily(), owner.family())) throw denied();
    }

    public void checkSave(Long sceneId) {
        var row = previews.findById(sceneId);
        if (row.isPresent()) requireOwner(row.get());
        else if (cache.existsByDvId(sceneId)) throw denied(); // old unbound cache must not become a new resource
    }

    public void requireChart(Long sceneId, Long chartId) {
        var row = previews.findById(sceneId).orElseThrow(TemplatePreviewRegistry::denied);
        requireOwner(row);
        List<Long> ids = JsonUtil.parseList(row.getChartIds(), new TypeReference<List<Long>>() {});
        if (ids == null || !ids.contains(chartId)) throw denied();
    }

    @Transactional
    public void finish(Long sceneId) {
        previews.findById(sceneId).ifPresent(row -> {
            requireOwner(row);
            // Retain a consumed tombstone so a later deletion cannot resurrect this preview.
            row.setConsumed(true);
            previews.saveAndFlush(row);
        });
    }

    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
