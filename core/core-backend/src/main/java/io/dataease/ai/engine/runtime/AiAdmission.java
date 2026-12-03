package io.dataease.ai.engine.runtime;

import io.dataease.ai.dao.entity.CoreAiSetting;
import io.dataease.ai.dao.repository.CoreAiSettingRepository;
import io.dataease.ai.support.AiErrors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * AI admission controller for the standalone runtime.
 *
 * <p>The standalone distribution intentionally has no Redis dependency. If a
 * distributed/Redis profile is selected with this artifact, admission fails
 * closed instead of silently falling back to process-local counters.</p>
 */
@org.springframework.stereotype.Component
public class AiAdmission {

    public record State(long revision, String name) {
    }

    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }

    private final boolean distributedRequested;
    private final CoreAiSettingRepository settings;
    private final Map<String, Long> interactive = new HashMap<>();
    private final Map<String, Long> background = new HashMap<>();
    private final TransactionTemplate transactions;

    private String updating;
    private long appliedRevision = -1;

    @org.springframework.beans.factory.annotation.Autowired
    public AiAdmission(@Value("${spring.cache.type:ehcache}") String cache,
                       @Value("${spring.profiles.active:standalone}") String profiles,
                       CoreAiSettingRepository settings,
                       PlatformTransactionManager manager) {
        this.distributedRequested = "redis".equalsIgnoreCase(cache)
                || Arrays.asList(profiles.split(",")).contains("distributed");
        this.settings = settings;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setTimeout(30);
    }

    /**
     * Source-compatible constructor retained for standalone regression harnesses.
     * The third and fifth arguments used to carry Redis infrastructure and are
     * intentionally ignored by the standalone runtime.
     */
    public AiAdmission(String cache,
                       String profiles,
                       Object ignoredRedisProvider,
                       CoreAiSettingRepository settings,
                       String ignoredNamespace,
                       PlatformTransactionManager manager) {
        this.distributedRequested = "redis".equalsIgnoreCase(cache)
                || Arrays.asList(profiles.split(",")).contains("distributed");
        this.settings = settings;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setTimeout(30);
    }

    public State state(CoreAiSetting setting) {
        if (distributedRequested) {
            return new State(0, "BLOCKED");
        }
        synchronized (this) {
            if (appliedRevision < 0) {
                appliedRevision = setting.getRevision();
            }
            return new State(appliedRevision, updating == null ? "ACTIVE" : "UPDATING");
        }
    }

    public String beginUpdate(CoreAiSetting setting) {
        ensureStandalone();
        String owner = UUID.randomUUID().toString();
        synchronized (this) {
            if (updating != null) {
                throw AiErrors.error("conflict");
            }
            updating = owner;
        }
        return owner;
    }

    /** Must be called while the configuration transaction owns the DB row lock. */
    public void assertUpdateOwner(String owner, CoreAiSetting setting) {
        ensureStandalone();
        synchronized (this) {
            if (!Objects.equals(owner, updating)) {
                throw AiErrors.error("conflict");
            }
        }
    }

    public void finishUpdate(String owner, CoreAiSetting current, boolean committed) {
        ensureStandalone();
        synchronized (this) {
            if (Objects.equals(owner, updating)) {
                appliedRevision = current.getRevision();
                updating = null;
            }
        }
    }

    /** Execution policy is frozen, but every new HTTP request consumes current global capacity. */
    public Permit acquireCurrent(boolean task, long deadline) {
        return acquire(
                settings.findById(1L).orElseThrow(() -> AiErrors.error("policy_blocked")),
                task,
                deadline
        );
    }

    public Permit acquire(CoreAiSetting setting, boolean task, long deadline) {
        ensureStandalone();
        if (deadline <= System.currentTimeMillis()) {
            throw AiErrors.error("timeout");
        }

        String owner = UUID.randomUUID().toString();
        try {
            return transactions.execute(tx -> {
                CoreAiSetting current = settings.admissionPolicy()
                        .orElseThrow(() -> AiErrors.error("policy_blocked"));
                synchronized (this) {
                    if (updating != null
                            || appliedRevision > current.getRevision()
                            || !Objects.equals(setting.getRevision(), current.getRevision())
                            || !Objects.equals(setting.getInteractiveConcurrency(), current.getInteractiveConcurrency())
                            || !Objects.equals(setting.getBackgroundConcurrency(), current.getBackgroundConcurrency())) {
                        throw AiErrors.error("policy_blocked");
                    }

                    appliedRevision = current.getRevision();
                    Map<String, Long> pool = task ? background : interactive;
                    long now = System.currentTimeMillis();
                    pool.values().removeIf(expiry -> expiry <= now);

                    int currentLimit = task
                            ? current.getBackgroundConcurrency()
                            : current.getInteractiveConcurrency();
                    if (pool.size() >= currentLimit) {
                        throw AiErrors.error("concurrency");
                    }

                    pool.put(owner, deadline + 10_000);
                    return (Permit) () -> {
                        synchronized (AiAdmission.this) {
                            pool.remove(owner);
                        }
                    };
                }
            });
        } catch (AiErrors.Failure failure) {
            throw failure;
        } catch (RuntimeException unavailable) {
            synchronized (this) {
                interactive.remove(owner);
                background.remove(owner);
            }
            throw AiErrors.error("policy_blocked");
        }
    }

    /**
     * Kept as a compatibility hook. Distributed recovery belongs to a
     * distributed runtime module, which is not part of the standalone package.
     */
    public void recover() {
        // Standalone state is process-local and requires no external recovery.
    }

    private void ensureStandalone() {
        if (distributedRequested) {
            throw AiErrors.error("policy_blocked");
        }
    }
}
