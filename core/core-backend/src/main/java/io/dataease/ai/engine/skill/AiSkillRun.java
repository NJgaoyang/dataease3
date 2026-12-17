package io.dataease.ai.engine.skill;

import io.dataease.ai.support.AiErrors;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** A proposal attempt has one immutable recipe and fresh intermediate values. The engine owns
 * the graph and terminal boundary. A corrected tool call cannot reuse an old partial result. */
public final class AiSkillRun {
    private AiSkillRun() {}

    public record Transition(String id, String title, String status) {}
    public static final Consumer<Transition> SILENT = ignored -> {};

    /** Only a server implementation can supply handlers. Preview and draft have no handlers in
     * this process. The surrounding read-only tool owns retries, metering and the shared deadline. */
    public static <T> T plan(AiSkillRegistry.Workflow workflow, T initial,
                             Map<String,UnaryOperator<T>> handlers, Runnable active, long deadline,
                             Consumer<Transition> observer) {
        if (workflow == null || workflow.id() == null || !workflow.id().startsWith("report-"))
            throw AiErrors.error("unsupported");
        var canonical = AiSkillRegistry.workflow(workflow.id().substring(7),
                workflow.stages().stream().map(AiSkillRegistry.Stage::id).toList());
        if (!canonical.equals(workflow)) throw AiErrors.error("scope_changed");
        var dependencies = workflow.dependencies();
        var pending = new LinkedHashMap<String,AiSkillRegistry.Stage>();
        for (var stage : workflow.stages()) {
            if (stage.id().equals("preview") || stage.id().equals("draft")) continue;
            pending.put(stage.id(),stage);
        }
        if (!pending.keySet().equals(handlers.keySet()) || handlers.values().stream().anyMatch(Objects::isNull))
            throw AiErrors.error("unsupported");
        var done = new HashSet<String>();
        String operation = UUID.randomUUID().toString();
        T value = initial;
        while (!pending.isEmpty()) {
            var next = pending.values().stream()
                    .filter(stage -> done.containsAll(dependencies.get(stage.id()))).findFirst()
                    .orElseThrow(() -> AiErrors.error("invalid"));
            String id = operation + "/" + next.id();
            guard(active,deadline);
            observer.accept(new Transition(id,next.title(),"RUNNING"));
            try {
                value = handlers.get(next.id()).apply(value);
                if (value == null) throw AiErrors.error("response_invalid");
                guard(active,deadline);
            } catch (RuntimeException failure) {
                String status = failure instanceof AiErrors.Failure reason && "cancelled".equals(reason.safeCode())
                        ? "CANCELLED" : "FAILED";
                observer.accept(new Transition(id,next.title(),status));
                throw failure;
            }
            observer.accept(new Transition(id,next.title(),"SUCCEEDED"));
            done.add(next.id());
            pending.remove(next.id());
        }
        if (!done.contains("validate")) throw AiErrors.error("invalid");
        return value;
    }

    private static void guard(Runnable active, long deadline) {
        active.run();
        if (System.currentTimeMillis() >= deadline) throw AiErrors.error("timeout");
    }
}
