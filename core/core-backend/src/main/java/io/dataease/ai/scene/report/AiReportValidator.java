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
                if (dims.contains(metric.fieldId()) || f == null || f.deType() == null || !Set.of("sum","avg","min","max","count").contains(metric.aggregation()))
                    throw invalid();
                if (!"count".equals(metric.aggregation()) && !Set.of(2,3).contains(f.deType())) throw invalid();
            }
            String grain=chart.dateGranularity();
            if (grain!=null && (!Set.of("year","month","day").contains(grain) || dims.size()!=1
                    || !"line".equals(chart.type()) && !"bar".equals(chart.type()) && !"pie".equals(chart.type())
                    || !Objects.equals(fields.get(dims.getFirst()).deType(),1))) throw invalid();
            String sort=chart.sort();
            if (sort!=null && (!Set.of("dimension-asc","dimension-desc","metric-asc","metric-desc").contains(sort)
                    || dims.size()!=1 || metrics.size()!=1)) throw invalid();
            List<AiReportPlan.Filter> filters=chart.filters();
            if (filters!=null) {
                if (filters.size()>6) throw invalid();
                for(var filter:filters) validateFilter(filter,fields);
                filters=List.copyOf(filters);
            }
            charts.add(new AiReportPlan.Chart(chart.type(), chart.title().strip(), List.copyOf(dims), List.copyOf(metrics),grain,sort,filters));
        }
        return new AiReportPlan(plan.name().strip(), List.copyOf(charts));
    }
    private static void validateFilter(AiReportPlan.Filter filter,Map<String,Field> fields) {
        if(filter==null || filter.fieldId()==null || filter.operator()==null || filter.value()==null
                || !Set.of("eq","not_eq","lt","le","gt","ge").contains(filter.operator())) throw invalid();
        var field=fields.get(filter.fieldId());
        String value=filter.value();
        if(field==null || field.deType()==null || value.isBlank() || value.length()>100) throw invalid();
        switch(field.deType()) {
            case 0,5 -> {
                if(!Set.of("eq","not_eq").contains(filter.operator()) ||
                        !value.matches("[\\p{L}\\p{N} _.,+()/\\-]+")) throw invalid();
            }
            case 2,3 -> {
                if(!value.matches("-?[0-9]{1,18}(\\.[0-9]{1,8})?")) throw invalid();
            }
            case 1 -> {
                // Use exact, validated calendar values in the existing date-filter compiler.
                try {
                    if(value.matches("[0-9]{4}")) java.time.Year.parse(value);
                    else if(value.matches("[0-9]{4}-[0-9]{2}")) java.time.YearMonth.parse(value);
                    else if(value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) java.time.LocalDate.parse(value);
                    else throw invalid();
                    if(Integer.parseInt(value.substring(0,4))<1900 || Integer.parseInt(value.substring(0,4))>2100) throw invalid();
                } catch(java.time.DateTimeException malformed) { throw invalid(); }
            }
            default -> throw invalid();
        }
    }
    private static boolean label(String s, int max) {
        return s != null && !s.isBlank() && s.length() <= max
                && s.codePoints().noneMatch(c -> Character.isISOControl(c) || c == '<' || c == '>');
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("invalid plan"); }
}
