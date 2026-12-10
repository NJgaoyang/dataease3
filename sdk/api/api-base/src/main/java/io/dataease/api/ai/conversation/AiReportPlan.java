package io.dataease.api.ai.conversation;

import java.util.List;

/** A report suggestion contains only dataset field IDs and bounded chart intent, never executable SQL. */
public record AiReportPlan(String name, List<Chart> charts) {
    public record Metric(String fieldId, String aggregation) {}
    public record Chart(String type, String title, List<String> dimensions, List<Metric> metrics) {}
}
