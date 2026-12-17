package io.dataease.ai.scene.report;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import io.dataease.api.ai.conversation.AiReportPlan;
import java.util.*;

/** No SQL, expressions, raw chart JSON, external links or executable content in the proposal. */
public final class AiReportValidator {
    private AiReportValidator() {}
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    static {
        JSON.coercionConfigFor(LogicalType.Boolean)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
        JSON.getFactory().setStreamReadConstraints(com.fasterxml.jackson.core.StreamReadConstraints.builder()
                .maxNestingDepth(8).maxStringLength(8192).maxNumberLength(20).build());
    }
    public record Field(String id, String name, Integer deType, String groupType, String meaning, boolean calculated) {
        public Field(String id,String name,Integer deType,String groupType,String meaning){
            this(id,name,deType,groupType,meaning,false);
        }
    }
    public static AiReportPlan parse(String value, Map<String, Field> fields) {
        if (value == null || value.length() > 7500) throw new IllegalArgumentException("invalid plan");
        try { return validate(JSON.readValue(value, AiReportPlan.class), fields); }
        catch (java.io.IOException e) { throw new IllegalArgumentException("invalid plan"); }
    }
    static AiReportPlan parseScoped(String value,String primary,Map<String,Map<String,Field>> scopes) {
        return validateScoped(decodeCandidate(value),primary,scopes);
    }
    /** Untrusted input for the proposal graph only. Never deliver or save it without validateScoped. */
    static AiReportPlan decodeCandidate(String value) {
        if(value==null||value.length()>7500)throw invalid();
        try{return JSON.readValue(value,AiReportPlan.class);}
        catch(java.io.IOException malformed){throw invalid();}
    }
    static AiReportPlan validateScoped(AiReportPlan plan,String primary,Map<String,Map<String,Field>> scopes) {
        if(scopes.size()==1 && plan!=null && plan.charts()!=null &&
                plan.charts().stream().noneMatch(c->c!=null&&c.datasetId()!=null))
            return validate(plan,Objects.requireNonNull(scopes.get(primary)));
        if(plan==null||!label(plan.name(),64)||plan.charts()==null||plan.charts().isEmpty()||
                plan.charts().size()>24||scopes.size()>4||!scopes.containsKey(primary)||
                plan.columns()!=null&&(plan.columns()<1||plan.columns()>3))throw invalid();
        var charts=new ArrayList<AiReportPlan.Chart>();
        for(var chart:plan.charts()){
            if(chart==null||chart.datasetId()==null||!scopes.containsKey(chart.datasetId()))throw invalid();
            var local=new AiReportPlan.Chart(chart.type(),chart.title(),chart.dimensions(),chart.metrics(),
                    chart.dateGranularity(),chart.sort(),chart.filters(),chart.drillFields());
            var verified=validate(new AiReportPlan(plan.name(),List.of(local)),scopes.get(chart.datasetId())).charts().getFirst();
            charts.add(new AiReportPlan.Chart(verified.type(),verified.title(),verified.dimensions(),verified.metrics(),
                    verified.dateGranularity(),verified.sort(),verified.filters(),verified.drillFields(),chart.datasetId()));
        }
        var selectors=plan.selectors();
        if(selectors!=null){
            if(selectors.size()>4)throw invalid();
            var seen=new HashSet<String>();
            for(var selector:selectors){
                if(selector==null||selector.sourceChart()==null||selector.bindings()==null||
                        selector.bindings().isEmpty()||selector.bindings().size()>charts.size())throw invalid();
                int source=selector.sourceChart();
                var sourceFields=chartScope(charts,scopes,source);
                var field=selectorField(selector,sourceFields);
                if(!seen.add(charts.get(source).datasetId()+":"+field.id()))throw invalid();
                var bound=new HashSet<Integer>();
                boolean sourceBound=false;
                for(var binding:selector.bindings()){
                    if(binding==null||binding.chart()==null||binding.fieldId()==null||!bound.add(binding.chart()))throw invalid();
                    var target=chartScope(charts,scopes,binding.chart()).get(binding.fieldId());
                    if(!compatible(field,target))throw invalid();
                    if(binding.chart()==source){
                        if(!field.id().equals(target.id()))throw invalid();
                        sourceBound=true;
                    }
                }
                if(!sourceBound)throw invalid();
            }
            selectors=List.copyOf(selectors);
        }
        var linkages=plan.linkages();
        if(linkages!=null){
            if(linkages.size()>16)throw invalid();
            var pairs=new HashSet<String>();
            var edges=new ArrayList<Set<Integer>>();
            for(int i=0;i<charts.size();i++)edges.add(new HashSet<>());
            for(var edge:linkages){
                if(edge==null||edge.sourceChart()==edge.targetChart()||edge.fieldId()==null||edge.targetFieldId()==null||
                        !pairs.add(edge.sourceChart()+":"+edge.targetChart()))throw invalid();
                var source=chartScope(charts,scopes,edge.sourceChart()).get(edge.fieldId());
                var target=chartScope(charts,scopes,edge.targetChart()).get(edge.targetFieldId());
                var sourceChart=charts.get(edge.sourceChart());
                if(!Set.of("bar","line","pie").contains(sourceChart.type())||!sourceChart.dimensions().contains(edge.fieldId())||
                        !compatible(source,target)||!Set.of(0,2,3,5).contains(source.deType())||
                        sourceChart.drillFields()!=null&&!sourceChart.drillFields().isEmpty())throw invalid();
                edges.get(edge.sourceChart()).add(edge.targetChart());
            }
            var visiting=new HashSet<Integer>();var visited=new HashSet<Integer>();
            for(int i=0;i<charts.size();i++)checkAcyclic(i,edges,visiting,visited);
            linkages=List.copyOf(linkages);
        }
        requireFormulaBudget(charts);
        return new AiReportPlan(plan.name().strip(),List.copyOf(charts),plan.columns(),selectors,linkages,
                AiReportDesign.validate(plan.design(), charts), selectorButtons(plan));
    }

    private static Field selectorField(AiReportPlan.Selector selector, Map<String, Field> fields) {
        if (selector.fieldId() == null) throw invalid();
        var field = fields.get(selector.fieldId());
        if (field == null || field.calculated() || field.deType() == null) throw invalid();
        if ("date".equals(selector.kind())) {
            if (field.deType() != 1 || selector.sort() != null || selector.multiple() != null
                    || selector.defaultFirst() != null) throw invalid();
        } else if (!"select".equals(selector.kind()) || !Set.of(0, 2, 3, 5).contains(field.deType())
                || selector.sort() != null && !Set.of("asc", "desc").contains(selector.sort())
                || Boolean.TRUE.equals(selector.defaultFirst()) && field.deType() != 0) {
            // The native editor exposes first-option defaults only for dataset-backed text dropdowns.
            throw invalid();
        }
        return field;
    }
    private static List<String> selectorButtons(AiReportPlan plan) {
        var buttons = plan.selectorButtons();
        if (buttons == null) return null;
        if (plan.selectors() == null || plan.selectors().isEmpty() || buttons.size() > 3
                || !buttons.contains("sure") || new HashSet<>(buttons).size() != buttons.size()
                || buttons.stream().anyMatch(b -> b == null || !Set.of("sure", "clear", "reset").contains(b)))
            throw invalid();
        return List.copyOf(buttons);
    }
    private static Map<String,Field> chartScope(List<AiReportPlan.Chart> charts,Map<String,Map<String,Field>> scopes,int index){
        if(index<0||index>=charts.size())throw invalid();
        return scopes.get(charts.get(index).datasetId());
    }
    private static boolean compatible(Field a,Field b){
        return a!=null&&b!=null&&!a.calculated()&&!b.calculated()&&a.deType()!=null&&a.deType().equals(b.deType());
    }
    static AiReportPlan validate(AiReportPlan plan, Map<String, Field> fields) {
        if (plan == null || !label(plan.name(), 64) || plan.charts() == null
                || plan.charts().isEmpty() || plan.charts().size() > 24) throw invalid();
        var charts = new ArrayList<AiReportPlan.Chart>();
        for (var chart : plan.charts()) {
            if (chart == null || chart.datasetId()!=null || chart.type() == null || !AiReportNativeComponents.PLAN_TYPES.contains(chart.type()) || !label(chart.title(), 80)
                    || chart.dimensions() == null || chart.metrics() == null) throw invalid();
            var dims = chart.dimensions();
            var metrics = chart.metrics();
            boolean shape = AiReportNativeComponents.acceptsAxes(chart.type(), dims.size(), metrics.size());
            if (!shape || new HashSet<>(dims).size() != dims.size()) throw invalid();
            for (String id : dims) {
                if (id == null) throw invalid();
                Field f = fields.get(id);
                if (f == null || f.calculated() || f.deType() == null || !Set.of(0,1,2,3,4,5,7).contains(f.deType())) throw invalid();
            }
            var validatedMetrics=new ArrayList<AiReportPlan.Metric>();
            var metricIds=new HashSet<String>();
            var formulaNames=new HashSet<String>();
            for (var metric : metrics) {
                if(metric==null||metric.aggregation()==null)throw invalid();
                if(metric.calculation()!=null){
                    if(metric.calculation().name()==null||!formulaNames.add(metric.calculation().name().strip().toLowerCase(Locale.ROOT)))throw invalid();
                    if(metric.fieldId()!=null||metric.comparison()!=null||!"formula".equals(metric.aggregation()))throw invalid();
                    validatedMetrics.add(new AiReportPlan.Metric(null,"formula",AiReportFormula.validate(metric.calculation(),fields)));
                    continue;
                }
                if(metric.fieldId()==null||!metricIds.add(metric.fieldId()))throw invalid();
                Field f = fields.get(metric.fieldId());
                if (dims.contains(metric.fieldId()) || f == null || f.deType() == null || !Set.of("sum","avg","min","max","count").contains(metric.aggregation()))
                    throw invalid();
                if (!"count".equals(metric.aggregation()) && !Set.of(2,3).contains(f.deType())) throw invalid();
                validatedMetrics.add(metric);
            }
            String grain=chart.dateGranularity();
            boolean indicator="indicator".equals(chart.type());
            boolean indicatorCompare=indicator&&validatedMetrics.getFirst().comparison()!=null;
            if(grain!=null&&!Set.of("year","month","day").contains(grain))throw invalid();
            if(grain!=null&&!indicatorCompare&&(dims.size()!=1||!Set.of("line","bar","pie","bar-horizontal","area",
                    "bar-stack","area-stack","bar-stack-horizontal","scatter","waterfall").contains(chart.type())
                    ||!Objects.equals(fields.get(dims.getFirst()).deType(),1)))throw invalid();
            for(var metric:validatedMetrics){
                var comparison=metric.comparison();
                if(comparison==null)continue;
                if(metrics.size()!=1||grain==null||comparison.type()==null||comparison.result()==null||
                        !Set.of("pre","sub","percent").contains(comparison.result())||
                        chart.drillFields()!=null&&!chart.drillFields().isEmpty())throw invalid();
                if(indicator){
                    var date=comparison.dateFieldId()==null?null:fields.get(comparison.dateFieldId());
                    if(comparison.dateFieldId()==null||date==null||date.calculated()||
                            !Objects.equals(date.deType(),1))throw invalid();
                    // A KPI must refer to exactly one explicit calendar period, never silently
                    // choose the first row of an arbitrary date range.
                    var period=chart.filters()==null?List.<AiReportPlan.Filter>of():chart.filters().stream()
                            .filter(f->f!=null&&comparison.dateFieldId().equals(f.fieldId())).toList();
                    if(period.size()!=1||!"eq".equals(period.getFirst().operator())||period.getFirst().value()==null||
                            !period.getFirst().value().matches(switch(grain){
                                case "year" -> "[0-9]{4}";
                                case "month" -> "[0-9]{4}-[0-9]{2}";
                                default -> "[0-9]{4}-[0-9]{2}-[0-9]{2}";
                            }))throw invalid();
                    validateFilter(period.getFirst(),fields);
                }else if(!Set.of("bar","line").contains(chart.type())||dims.size()!=1||
                        !Objects.equals(fields.get(dims.getFirst()).deType(),1)||comparison.dateFieldId()!=null)
                    throw invalid();
                var types=switch(grain){
                    case "year" -> Set.of("year_mom");
                    case "month" -> Set.of("month_mom","year_yoy");
                    default -> Set.of("day_mom","month_yoy","year_yoy");
                };
                if(!types.contains(comparison.type()))throw invalid();
            }
            String sort=chart.sort();
            if (sort!=null && (!Set.of("dimension-asc","dimension-desc","metric-asc","metric-desc").contains(sort)
                    || dims.size()!=1 || metrics.isEmpty() || sort.startsWith("metric-")&&metrics.size()!=1)) throw invalid();
            List<AiReportPlan.Filter> filters=chart.filters();
            if (filters!=null) {
                if (filters.size()>6) throw invalid();
                for(var filter:filters) validateFilter(filter,fields);
                filters=List.copyOf(filters);
            }
            List<String> drill=chart.drillFields();
            if (drill!=null) {
                if (!drill.isEmpty() && (!Set.of("bar","line","pie").contains(chart.type()) || dims.size()!=1
                        || drill.size()>4 || new HashSet<>(drill).size()!=drill.size())) throw invalid();
                for(String id:drill) {
                    if(id==null || dims.contains(id) || metrics.stream().anyMatch(m->id.equals(m.fieldId()))) throw invalid();
                    var f=fields.get(id);
                    if(f==null || f.calculated() || f.deType()==null || !Set.of(0,1,2,3,5).contains(f.deType())) throw invalid();
                }
                drill=List.copyOf(drill);
            }
            charts.add(new AiReportPlan.Chart(chart.type(), chart.title().strip(), List.copyOf(dims), List.copyOf(validatedMetrics),grain,sort,filters,drill));
        }
        Integer columns=plan.columns();
        if(columns!=null && (columns<1||columns>3))throw invalid();
        List<AiReportPlan.Selector> selectors=plan.selectors();
        if(selectors!=null) {
            if(selectors.size()>4)throw invalid();
            var seen=new HashSet<String>();
            for(var selector:selectors) {
                if(selector==null||selector.fieldId()==null||selector.kind()==null||selector.sourceChart()!=null||selector.bindings()!=null||!seen.add(selector.fieldId()))throw invalid();
                selectorField(selector, fields);
            }
            selectors=List.copyOf(selectors);
        }
        List<AiReportPlan.Linkage> linkages=plan.linkages();
        if(linkages!=null){
            if(linkages.size()>16)throw invalid();
            var pairs=new HashSet<String>();
            var edges=new ArrayList<Set<Integer>>();
            for(int i=0;i<charts.size();i++)edges.add(new HashSet<>());
            for(var linkage:linkages){
                if(linkage==null||linkage.sourceChart()<0||linkage.targetChart()<0||
                        linkage.sourceChart()>=charts.size()||linkage.targetChart()>=charts.size()||
                        linkage.sourceChart()==linkage.targetChart()||linkage.fieldId()==null||linkage.targetFieldId()!=null)throw invalid();
                var source=charts.get(linkage.sourceChart());
                if(!Set.of("bar","line","pie").contains(source.type())||!source.dimensions().contains(linkage.fieldId())||
                        !fields.containsKey(linkage.fieldId())||!pairs.add(linkage.sourceChart()+":"+linkage.targetChart()))throw invalid();
                edges.get(linkage.sourceChart()).add(linkage.targetChart());
            }
            // Do not introduce automatic cycles in generated relations.
            var visiting=new HashSet<Integer>();
            var visited=new HashSet<Integer>();
            for(int i=0;i<charts.size();i++)checkAcyclic(i,edges,visiting,visited);
            linkages=List.copyOf(linkages);
        }
        requireFormulaBudget(charts);
        return new AiReportPlan(plan.name().strip(), List.copyOf(charts),columns,selectors,linkages,
                AiReportDesign.validate(plan.design(), charts), selectorButtons(plan));
    }
    private static void checkAcyclic(int chart,List<Set<Integer>> edges,Set<Integer> visiting,Set<Integer> visited){
        if(visited.contains(chart))return;
        if(!visiting.add(chart))throw invalid();
        for(int target:edges.get(chart))checkAcyclic(target,edges,visiting,visited);
        visiting.remove(chart);
        visited.add(chart);
    }
    private static void requireFormulaBudget(List<AiReportPlan.Chart> charts){
        if(charts.stream().flatMap(c->c.metrics().stream()).filter(m->m.calculation()!=null).count()>12)
            throw invalid();
    }
    private static void validateFilter(AiReportPlan.Filter filter,Map<String,Field> fields) {
        if(filter==null || filter.fieldId()==null || filter.operator()==null || filter.value()==null
                || !Set.of("eq","not_eq","lt","le","gt","ge").contains(filter.operator())) throw invalid();
        var field=fields.get(filter.fieldId());
        String value=filter.value();
        if(field==null || field.calculated() || field.deType()==null || value.isBlank() || value.length()>100) throw invalid();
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
