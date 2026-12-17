package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiToolProtocol;
import io.dataease.ai.engine.skill.AiSkillRegistry;
import io.dataease.ai.engine.skill.AiSkillRun;
import io.dataease.api.ai.conversation.AiReportPlan;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** Read-only report handlers. Inputs come from a frozen authorized context. There is no query,
 * save or arbitrary tool dispatch in this graph. Every branch rejoins the native validator. */
record AiReportSkillExecution(AiSkillRegistry.Workflow workflow, String primary,
                              Map<String,Map<String,AiReportValidator.Field>> scopes,
                              String authorText, AiReportPlan prior, boolean append, boolean replacement) {
    /** Proactively discover exact field name mentions outside the initial context. Preserve
     * ambiguous matches and dataset identity as suggestions, never substitute a guessed ID. */
    static List<AiReportSections.Match> suggestions(Map<String,Map<String,AiReportValidator.Field>> scopes,
                                                   String question) {
        int initial = scopes.size() == 1 ? 48 : 24;
        if (scopes.values().stream().allMatch(fields -> fields.size() <= initial)) return List.of();
        String normalized = AiReportDatasetRanker.normalize(question);
        if (normalized.isEmpty()) return List.of();
        record Candidate(int score,AiReportSections.Match match) {}
        return scopes.entrySet().stream().flatMap(entry -> entry.getValue().values().stream()
                        .map(field -> new Candidate(AiReportDatasetRanker.weight(normalized,field.name(),5),
                                new AiReportSections.Match(entry.getKey(),field))))
                .filter(candidate -> candidate.score() > 0)
                .sorted(Comparator.comparingInt(Candidate::score).reversed()
                        .thenComparing(c -> c.match().datasetId()).thenComparing(c -> c.match().field().id()))
                .limit(12).map(Candidate::match).toList();
    }

    private static final class Rejected extends IllegalArgumentException {
        private final String code;
        private Rejected(String code,String message) { super(message); this.code = code; }
    }

    String execute(String input, Runnable active, long deadline, Consumer<AiSkillRun.Transition> observer) {
        var handlers = new LinkedHashMap<String,UnaryOperator<AiReportPlan>>();
        handlers.put("field-map",ignored -> bind(AiReportValidator.decodeCandidate(input)));
        if (workflow.includes("visual-reference")) handlers.put("visual-reference",this::reference);
        handlers.put("chart-plan",this::charts);
        if (workflow.includes("layout")) handlers.put("layout",this::layout);
        if (workflow.includes("filters")) handlers.put("filters",this::interactions);
        handlers.put("validate",this::finish);
        try {
            var plan = AiSkillRun.plan(workflow,null,handlers,active,deadline,observer);
            return AiToolProtocol.result(Map.of("status","VALID","plan",plan));
        } catch (Rejected rejection) {
            return AiToolProtocol.result(Map.of("status","INVALID","code",rejection.code,
                    "message",rejection.getMessage()));
        } catch (IllegalArgumentException malformed) {
            return AiToolProtocol.result(Map.of("status","INVALID","code","report_plan",
                    "message","Submit a complete native plan with valid chart axes, formulas and authorized field IDs."));
        }
    }

    private AiReportPlan bind(AiReportPlan candidate) {
        if (candidate == null || candidate.charts() == null || candidate.charts().isEmpty()
                || candidate.charts().size() > 24) throw new IllegalArgumentException();
        for (var chart : candidate.charts()) {
            if (chart == null || chart.dimensions() == null || chart.metrics() == null)
                throw new IllegalArgumentException();
            var fields = scopes.get(Objects.requireNonNullElse(chart.datasetId(),primary));
            if (fields == null || scopes.size() > 1 && chart.datasetId() == null
                    || chart.dimensions().stream().anyMatch(id -> id == null || !fields.containsKey(id))
                    || chart.metrics().stream().anyMatch(m -> m == null || m.calculation() == null
                            && (m.fieldId() == null || !fields.containsKey(m.fieldId()))))
                throw new Rejected("field_map","Search authorized field names in the correct dataset. "
                        +"Ask for missing inputs if no unambiguous mapping exists.");
        }
        return candidate;
    }

    private AiReportPlan reference(AiReportPlan candidate) {
        var design = candidate.design();
        if (design == null || design.positions() == null || design.positions().size() != candidate.charts().size())
            throw new Rejected("visual_reference","Provide one reference rectangle per chart in chart order. "
                    +"Use design.unmatched for unsupported visuals. Do not return a generic grid for a missing reference.");
        return candidate;
    }

    private AiReportPlan charts(AiReportPlan candidate) {
        if (!workflow.includes("filters") && (candidate.selectors() != null && !candidate.selectors().isEmpty()
                || candidate.linkages() != null && !candidate.linkages().isEmpty()))
            throw new Rejected("skill_filters","Omit selectors and linkages. This recipe excludes interactive filters.");
        if (!workflow.includes("layout") && !workflow.includes("visual-reference")
                && (candidate.columns() != null || candidate.design() != null))
            throw new Rejected("skill_layout","Omit columns and design. This recipe requires automatic layout.");
        // Bind and normalize all chart-local calculations before processing cross-chart edges.
        var checked = AiReportValidator.validateScoped(new AiReportPlan(candidate.name(),candidate.charts()),primary,scopes);
        var plan = new AiReportPlan(checked.name(),checked.charts(),candidate.columns(),candidate.selectors(),
                candidate.linkages(),candidate.design(),candidate.selectorButtons());
        if (!workflow.includes("layout") && workflow.includes("visual-reference")) return layout(plan);
        return plan;
    }

    private AiReportPlan layout(AiReportPlan plan) {
        try {
            if (plan.columns() != null && (plan.columns() < 1 || plan.columns() > 3))
                throw new IllegalArgumentException();
            var design = AiReportDesign.validate(plan.design(),plan.charts());
            return new AiReportPlan(plan.name(),plan.charts(),plan.columns(),plan.selectors(),
                    plan.linkages(),design,plan.selectorButtons());
        } catch (IllegalArgumentException invalid) {
            throw new Rejected("layout","Use an approved design, supported colors and non-overlapping positions "
                    +"within 72 by 48. Omit positions for automatic placement only without an image.");
        }
    }

    private AiReportPlan interactions(AiReportPlan plan) {
        if (plan.selectors() == null && plan.linkages() == null && plan.selectorButtons() == null) return plan;
        try {
            return AiReportValidator.validateScoped(plan,primary,scopes);
        } catch (IllegalArgumentException invalid) {
            throw new Rejected("interactions","Correct selector types, source and target field bindings, "
                    +"and remove cyclic links. Do not invent filter values.");
        }
    }

    private AiReportPlan finish(AiReportPlan candidate) {
        var plan = AiReportValidator.validateScoped(candidate,primary,scopes);
        if (append) {
            if (replacement || !AiReportSections.canAppend(prior,plan))
                throw new Rejected("section","Supply only new charts for an existing automatic layout. "
                        +"For other changes submit the entire revised plan.");
            plan = AiReportValidator.validateScoped(AiReportSections.append(prior,plan),primary,scopes);
        }
        if (!AiReportSections.supportedFilters(plan,prior,authorText,primary,scopes))
            throw new Rejected("filter_source","A category or conditional threshold is missing from the request. "
                    +"Ask for its exact value or propose an unfiltered selector.");
        if (replacement && (plan.charts().size() != 1 || plan.selectors() != null && !plan.selectors().isEmpty()))
            throw new Rejected("replacement","Propose exactly one replacement without selectors.");
        for (int i=0; i<plan.charts().size(); i++)
            AiReportNativeComponents.render(AiReportNativeComponents.type(plan,i));
        return plan;
    }
}
