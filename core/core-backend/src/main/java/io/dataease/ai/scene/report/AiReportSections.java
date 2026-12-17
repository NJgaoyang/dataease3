package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import java.util.*;
import java.util.regex.Pattern;

/** Only previously accepted server-owned proposals can be extended. No model patch paths or IDs. */
final class AiReportSections {
    private AiReportSections() {}

    static boolean canAppend(AiReportPlan base, AiReportPlan addition) {
        if (base == null || addition == null || addition.design() != null || addition.columns() != null
                || addition.selectors() != null || addition.linkages() != null || addition.selectorButtons() != null
                || addition.charts().isEmpty() || base.charts().size() + addition.charts().size() > 24) return false;
        if (base.design() != null && !AiReportDesign.auto(base.charts()).equals(base.design().positions())) return false;
        return Collections.disjoint(base.charts(), addition.charts());
    }

    static AiReportPlan append(AiReportPlan base, AiReportPlan addition) {
        if (!canAppend(base, addition)) throw new IllegalArgumentException("invalid dashboard section");
        var charts = new ArrayList<>(base.charts());
        charts.addAll(addition.charts());
        var design = base.design();
        if (design != null)
            design = new AiReportPlan.Design(design.theme(), design.palette(), AiReportDesign.auto(charts),
                    design.unmatched(), design.skin());
        return new AiReportPlan(base.name(), List.copyOf(charts), base.columns(), base.selectors(),
                base.linkages(), design, base.selectorButtons());
    }

    record Match(String datasetId, AiReportValidator.Field field) {}
    static List<Match> findFields(Map<String,Map<String,AiReportValidator.Field>> scopes, String query) {
        if (query == null || query.length() > 240) return List.of();
        var terms = Arrays.stream(query.split("[,，、]")).map(AiReportDatasetRanker::normalize)
                .filter(t -> !t.isEmpty() && t.length() <= 64).distinct().limit(6).toList();
        if (terms.isEmpty()) return List.of();
        record Scored(int score, Match match) {}
        var found = new ArrayList<Scored>();
        scopes.forEach((dataset, fields) -> fields.values().forEach(field -> {
            String name = AiReportDatasetRanker.normalize(field.name());
            String meaning = AiReportDatasetRanker.normalize(field.meaning());
            int score = 0;
            for (var term : terms) {
                score += name.equals(term) ? 10 : name.contains(term) ? 5 : meaning.contains(term) ? 3 : 0;
            }
            if (score > 0) found.add(new Scored(score, new Match(dataset,field)));
        }));
        return found.stream().sorted(Comparator.comparingInt(Scored::score).reversed()
                        .thenComparing(s -> s.match().datasetId()).thenComparing(s -> s.match().field().id()))
                .limit(12).map(Scored::match).toList();
    }

    private static final Pattern THRESHOLD = Pattern.compile("WHEN +\\[[0-9]+] *[<>=]+ *([+-]?[0-9.]+) +THEN");
    private static boolean mentioned(String text, String value) {
        if (value.isBlank()) return false;
        // Chinese phrases may adjoin verbs. Require token boundaries for codes and numbers.
        String edge = value.matches("[+-]?[0-9.]+") ? "[0-9.+-]" : "[a-zA-Z0-9_]";
        return Pattern.compile("(?<!" + edge + ")" + Pattern.quote(value) + "(?!" + edge + ")")
                .matcher(text).find();
    }

    static boolean supportedFilters(AiReportPlan plan, AiReportPlan prior, String text, String primary,
                                    Map<String,Map<String,AiReportValidator.Field>> scopes) {
        for (var chart : plan.charts()) {
            String dataset = Objects.requireNonNullElse(chart.datasetId(), primary);
            var fields = scopes.get(dataset);
            if (fields == null) return false;
            var previous = prior == null ? List.<AiReportPlan.Chart>of() : prior.charts().stream()
                    .filter(c -> dataset.equals(Objects.requireNonNullElse(c.datasetId(), primary))).toList();
            if (chart.filters() != null) for (var filter : chart.filters()) {
                var field = fields.get(filter.fieldId());
                if (field == null) return false;
                if (Set.of(0,5).contains(field.deType()) && !mentioned(text, filter.value())
                        && previous.stream().noneMatch(c -> c.filters() != null && c.filters().contains(filter)))
                    return false;
            }
            for (var metric : chart.metrics()) {
                if (metric.calculation() == null || previous.stream().anyMatch(c -> c.metrics().contains(metric))) continue;
                var matcher = THRESHOLD.matcher(metric.calculation().expression());
                while (matcher.find()) if (!mentioned(text, matcher.group(1))) return false;
            }
        }
        return true;
    }
}
