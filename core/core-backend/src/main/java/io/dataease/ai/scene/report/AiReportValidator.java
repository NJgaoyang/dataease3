package io.dataease.ai.scene.report;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.ai.conversation.AiReportPlan;
import java.util.*;

/** No SQL, expressions, raw chart JSON, external links or executable content in the proposal. */
public final class AiReportValidator {
    private AiReportValidator() {}
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    static {
        JSON.getFactory().setStreamReadConstraints(com.fasterxml.jackson.core.StreamReadConstraints.builder()
                .maxNestingDepth(8).maxStringLength(8192).maxNumberLength(20).build());
    }
    public record Field(String id, String name, Integer deType, String groupType, String meaning) {}
    public static AiReportPlan parse(String value, Map<String, Field> fields) {
        if (value == null || value.length() > 7500) throw new IllegalArgumentException("invalid plan");
        try { return validate(JSON.readValue(value, AiReportPlan.class), fields); }
        catch (java.io.IOException e) { throw new IllegalArgumentException("invalid plan"); }
    }
    static AiReportPlan validate(AiReportPlan plan, Map<String, Field> fields) {
        if (plan == null || !label(plan.name(), 64) || plan.charts() == null
                || plan.charts().isEmpty() || plan.charts().size() > 12) throw invalid();
        var charts = new ArrayList<AiReportPlan.Chart>();
        for (var chart : plan.charts()) {
            if (chart == null || chart.type() == null || !label(chart.title(), 80)
                    || chart.dimensions() == null || chart.metrics() == null) throw invalid();
            var dims = chart.dimensions();
            var metrics = chart.metrics();
            boolean shape = switch (chart.type()) {
                case "indicator" -> dims.isEmpty() && metrics.size() == 1;
                case "bar", "line", "pie" -> dims.size() == 1 && metrics.size() == 1;
                case "table-info" -> !dims.isEmpty() && dims.size() <= 12 && metrics.isEmpty();
                default -> false;
            };
            if (!shape || new HashSet<>(dims).size() != dims.size()) throw invalid();
            for (String id : dims) {
                if (id == null) throw invalid();
                Field f = fields.get(id);
                if (f == null || f.deType() == null || !Set.of(0,1,2,3,4,5,7).contains(f.deType())) throw invalid();
            }
            for (var metric : metrics) {
                if (metric == null || metric.fieldId() == null || metric.aggregation() == null) throw invalid();
                Field f = fields.get(metric.fieldId());
                if (f == null || f.deType() == null || !Set.of("sum","avg","min","max","count").contains(metric.aggregation()))
                    throw invalid();
                if (!"count".equals(metric.aggregation()) && !Set.of(2,3).contains(f.deType())) throw invalid();
            }
            charts.add(new AiReportPlan.Chart(chart.type(), chart.title().strip(), List.copyOf(dims), List.copyOf(metrics)));
        }
        return new AiReportPlan(plan.name().strip(), List.copyOf(charts));
    }
    private static boolean label(String s, int max) {
        return s != null && !s.isBlank() && s.length() <= max
                && s.codePoints().noneMatch(c -> Character.isISOControl(c) || c == '<' || c == '>');
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("invalid plan"); }
}
