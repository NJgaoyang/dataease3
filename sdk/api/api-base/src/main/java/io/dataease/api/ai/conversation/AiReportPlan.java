package io.dataease.api.ai.conversation;

import java.util.List;

/** A report suggestion contains only dataset field IDs and bounded chart intent, never executable SQL. */
public record AiReportPlan(String name, List<Chart> charts, Integer columns, List<Selector> selectors,
                           List<Linkage> linkages, Design design, List<String> selectorButtons) {
    public AiReportPlan(String name, List<Chart> charts, Integer columns, List<Selector> selectors, List<Linkage> linkages, Design design) {
        this(name, charts, columns, selectors, linkages, design, null);
    }
    public AiReportPlan(String name, List<Chart> charts, Integer columns, List<Selector> selectors, List<Linkage> linkages) {
        this(name, charts, columns, selectors, linkages, null);
    }
    /** 72 columns by 48 rows, top-left origin, chart order. Pure geometry, never HTML or native JSON. */
    public record Position(int x, int y, int width, int height, Boolean donut) {}
    /** Unmatched items are display-only; they never bind fields or generate fake data. */
    public record Design(String theme, List<String> palette, List<Position> positions, List<String> unmatched,
                         Skin skin) {
        public Design(String theme, List<String> palette, List<Position> positions, List<String> unmatched) {
            this(theme, palette, positions, unmatched, null);
        }
    }
    /** Native editor intents only. A heading uses the validated plan name. Groups contain chart indices. */
    public record Skin(String background, String panel, String titleColor, Integer titleSize, String font,
                       String align, Boolean bold, Integer radius, String frame, Boolean heading,
                       List<List<Integer>> groups) {}
    public AiReportPlan(String name, List<Chart> charts) {
        this(name, charts, null, null, null);
    }
    public AiReportPlan(String name, List<Chart> charts, Integer columns, List<Selector> selectors) {
        this(name, charts, columns, selectors, null);
    }
    /** Zero-based indices within this proposal, never existing chart IDs. */
    public record Linkage(int sourceChart, int targetChart, String fieldId, String targetFieldId) {
        public Linkage(int sourceChart,int targetChart,String fieldId){this(sourceChart,targetChart,fieldId,null);}
    }
    public record Calculation(String name,String expression) {}
    public record Comparison(String type,String result,String dateFieldId) {
        public Comparison(String type,String result){this(type,result,null);}
    }
    public record Metric(String fieldId, String aggregation, Calculation calculation, Comparison comparison) {
        public Metric(String fieldId,String aggregation){this(fieldId,aggregation,null,null);}
        public Metric(String fieldId,String aggregation,Calculation calculation){this(fieldId,aggregation,calculation,null);}
    }
    public record Filter(String fieldId, String operator, String value) {}
    public record SelectorBinding(Integer chart, String fieldId) {}
    /** Dropdown options are loaded by native VQuery. No model-provided candidate values are accepted. */
    public record Selector(String fieldId, String kind, Integer sourceChart, List<SelectorBinding> bindings,
                           String sort, Boolean multiple, Boolean defaultFirst) {
        public Selector(String fieldId, String kind, Integer sourceChart, List<SelectorBinding> bindings) {
            this(fieldId, kind, sourceChart, bindings, null, null, null);
        }
        public Selector(String fieldId,String kind){this(fieldId,kind,null,null);}
    }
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
