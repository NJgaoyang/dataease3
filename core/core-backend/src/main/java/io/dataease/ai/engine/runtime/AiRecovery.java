package io.dataease.ai.engine.runtime;

import io.dataease.ai.dao.entity.CoreAiSetting;
import io.dataease.ai.dao.entity.CoreAiModel;
import io.dataease.ai.support.AiErrors;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Attempt-scoped recovery: counters/deadline never reset between model or tool steps. */
public final class AiRecovery {
    public record Progress(String stepId, String stepKind, int technicalRetries, int corrections, String reason) { }
    private final AiModelUsage usage = new AiModelUsage();
    public AiModelUsage usage() { return usage; }
    private int stepLimit, attemptLimit, delay;
    private boolean frozen;
    private int retries, corrections, modelSends, toolSends;
    private String standby;
    private boolean switched, standbyVision;

    /** Called only for a detached foreground snapshot. Retain no credentials or mutable model entity. */
    synchronized void enableStandby(CoreAiModel model, boolean image) {
        if (progress.stepId() != null || standby != null) throw AiErrors.error("conflict");
        String identifier = model.getFallbackIdentifier();
        if (identifier == null || identifier.isBlank() || identifier.equalsIgnoreCase(model.getModelIdentifier())
                || identifier.length() > 256 || identifier.chars().anyMatch(Character::isISOControl)
                || image && !Boolean.TRUE.equals(model.getFallbackVision())) return;
        standby = identifier;
        standbyVision = Boolean.TRUE.equals(model.getFallbackVision());
    }

    synchronized void verifyRoutedImage() {
        if (switched && !standbyVision) throw AiErrors.error("unsupported");
    }

    /** Same policy ID, revision, endpoint and key. Only the tested request-body identifier changes. */
    public synchronized String routedIdentifier(String primary) {
        return switched ? standby : primary;
    }
    private io.dataease.api.ai.runtime.AiExecutionLink link;
    public synchronized void link(io.dataease.api.ai.runtime.AiExecutionLink link) {
        if (modelSends != 0 || this.link != null) throw AiErrors.error("conflict"); this.link = java.util.Objects.requireNonNull(link);
    }
    public synchronized io.dataease.api.ai.runtime.AiExecutionLink link() { return link; }
    public io.dataease.api.ai.config.AiConfigDtos.Recovery policy() { return new io.dataease.api.ai.config.AiConfigDtos.Recovery(stepLimit, attemptLimit, delay); }
    private Progress progress = new Progress(null, null, 0, 0, null);
    private java.util.function.Consumer<Progress> observer = ignored -> { };
    private final AiToolProtocol.StepLimit limit;
    public AiRecovery(CoreAiSetting settings) { this(settings, AiToolProtocol.StepLimit.DEFAULT); }
    AiRecovery(CoreAiSetting settings, AiToolProtocol.StepLimit limit) {
        this.limit = limit;
        stepLimit = settings.getRecoveryStepRetries(); attemptLimit = settings.getRecoveryAttemptRetries(); delay = settings.getRecoveryInitialDelayMillis();
    }
    /** A trusted lifecycle may install the policy captured at acceptance, before any step is published. */
    public synchronized void freeze(io.dataease.api.ai.config.AiConfigDtos.Recovery policy) {
        if (frozen || progress.stepId() != null) throw AiErrors.error("conflict");
        if (policy == null || policy.stepRetries() < 0 || policy.stepRetries() > 5 || policy.attemptRetries() < 0 || policy.attemptRetries() > 5
                || policy.initialDelayMillis() < 100 || policy.initialDelayMillis() > 10000) throw AiErrors.error("configuration_unavailable");
        stepLimit = policy.stepRetries(); attemptLimit = policy.attemptRetries(); delay = policy.initialDelayMillis(); frozen = true;
    }
    private io.dataease.ai.audit.AiAuditManage.Session audit;
    public synchronized void audit(io.dataease.ai.audit.AiAuditManage.Session audit) { this.audit = audit; }
    public synchronized io.dataease.ai.audit.AiAuditManage.Session audit() { return audit; }
    public <T> T tool(String callId, String name, java.util.Map<String, String> arguments, Supplier<T> work) {
        return tool(callId,name,arguments,null,work);
    }
    public <T> T tool(String callId,String name,java.util.Map<String,String> arguments,
                      String skillVersion,Supplier<T> work) {
        var capture = audit(); return capture == null ? work.get() : capture.tool(callId,name,arguments,skillVersion,work);
    }
    public synchronized Progress progress() { return progress; }
    public synchronized void observe(java.util.function.Consumer<Progress> observer) { this.observer = this.observer.andThen(java.util.Objects.requireNonNull(observer)); }
    private synchronized void publish(String step, String kind, String reason) {
        progress = new Progress(step, kind, retries, corrections, reason); observer.accept(progress);
    }
    public synchronized boolean correct(String canonical) {
        if (corrections >= 2) return false;
        corrections++; publish(progress.stepId(), progress.stepKind(), "model_correction"); return true;
    }
    public <T> T execute(String kind, long deadline, Runnable guard, BooleanSupplier delivered, Runnable retrySend, Supplier<T> work) {
        String step = UUID.randomUUID().toString(); int retry = 0;
        publish(step, kind, null);
        while (true) {
            guard.run();
            try {
                synchronized (this) {
                    if ("MODEL".equals(kind) && ++modelSends > limit.modelSteps
                            || "TOOL".equals(kind) && ++toolSends > limit.modelSteps - 1) throw AiErrors.error("output_limit");
                }
                return work.get();
            }
            catch (RuntimeException failure) {
                String code = failure instanceof AiErrors.Failure known ? known.safeCode() : AiTransport.connectionFailure(failure);
                synchronized (this) {
                    if (delivered.getAsBoolean() || !Set.of("connection_failed", "provider_rate_limit", "provider_unavailable").contains(code)
                            || retry >= stepLimit || retries >= attemptLimit || System.currentTimeMillis() >= deadline) throw failure;
                    // Only the first MODEL send can change routes. Never switch following a tool step,
                    // a successful stream, an ambiguous connection failure or a provider auth error.
                    if ("MODEL".equals(kind) && modelSends == 1 && toolSends == 0 && standby != null
                            && ("provider_rate_limit".equals(code) || "provider_unavailable".equals(code))) {
                        switched = true;
                    }
                    retry++; retries++; publish(step, kind, code);
                }
                long vendor = failure instanceof AiErrors.Failure known ? known.retryAfterMillis() : 0;
                long wait = Math.max(vendor, Math.min(30000L, (long) delay << Math.min(retry - 1, 4)) + ThreadLocalRandom.current().nextLong(101));
                long until = Math.min(deadline, System.currentTimeMillis() + wait);
                while (System.currentTimeMillis() < until) {
                    guard.run();
                    try { Thread.sleep(Math.min(50, Math.max(1, until - System.currentTimeMillis()))); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); throw AiErrors.error("cancelled"); }
                }
                guard.run(); retrySend.run();
            }
        }
    }
}
