package io.dataease.api.ai.conversation;

import java.util.List;

/** A report suggestion contains only dataset field IDs and bounded chart intent, never executable SQL. */
public record AiReportPlan(String name, List<Chart> charts, Integer columns, List<Selector> selectors, List<Linkage> linkages) {
    public AiReportPlan(String name, List<Chart> charts) {
        this(name, charts, null, null, null);
    }
    public AiReportPlan(String name, List<Chart> charts, Integer columns, List<Selector> selectors) {
        this(name, charts, columns, selectors, null);
    }
    /** Zero-based indices within this proposal, never existing chart IDs. */
    public record Linkage(int sourceChart, int targetChart, String fieldId) {}
    public record Calculation(String name,String expression) {}
    public record Metric(String fieldId, String aggregation, Calculation calculation) {
        public Metric(String fieldId,String aggregation){this(fieldId,aggregation,null);}
    }
    public record Filter(String fieldId, String operator, String value) {}
    public record Selector(String fieldId, String kind) {}
    public record Chart(String type, String title, List<String> dimensions, List<Metric> metrics,
                        String dateGranularity, String sort, List<Filter> filters, List<String> drillFields, String datasetId) {
        public Chart(String type, String title, List<String> dimensions, List<Metric> metrics,
                     String dateGranularity, String sort, List<Filter> filters,List<String> drillFields) {
            this(type,title,dimensions,metrics,dateGranularity,sort,filters,drillFields,null);
        }
        public Chart(String type, String title, List<String> dimensions, List<Metric> metrics) {
            this(type,title,dimensions,metrics,null,null,null,null);
        }
        public Chart(String type, String title, List<String> dimensions, List<Metric> metrics,
                     String dateGranularity, String sort, List<Filter> filters) {
            this(type,title,dimensions,metrics,dateGranularity,sort,filters,null);
        }
    }
}
