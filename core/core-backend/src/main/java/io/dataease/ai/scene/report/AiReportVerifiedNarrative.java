package io.dataease.ai.scene.report;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

/** Model chooses facts, not assertions. All displayed numbers and labels are computed from the
 * immutable, permission-checked evidence projection. No raw model prose reaches the user. */
final class AiReportVerifiedNarrative {
    private AiReportVerifiedNarrative(){}
    private static final ObjectMapper JSON=new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    record Fact(String id,String text){}
    record Catalog(String coverage,List<Fact> facts){}
    private static String label(String value){
        if(value==null)return "（空）";
        // Keep database labels in a single quoted cell; do not turn them into narrative structure.
        String safe=value.replaceAll("[\\p{C}\\p{Zl}\\p{Zp}]"," ").replace("「","〔").replace("」","〕");
        return "「"+safe.substring(0,Math.min(100,safe.length()))+"」";
    }
    static Catalog catalog(AiReportPreviewService.Preview preview){
        String coverage="数据范围：本次授权查询返回的"+preview.rows().size()+"行汇总样本"+
                (preview.limitReached()?"（已截断，只能描述这些返回行）。":"（仅描述本次结果）。");
        var facts=new ArrayList<Fact>();
        var metrics=new ArrayList<Integer>();
        int dimension=-1;
        for(int i=0;i<preview.columns().size();i++){
            if(preview.columns().get(i).metric()){
                metrics.add(i);
            }else{
                if(dimension>=0)return new Catalog(coverage,List.of());
                dimension=i;
            }
        }
        if(metrics.isEmpty()||metrics.size()>4)return new Catalog(coverage,List.of());
        if(metrics.size()>1){
            coverage+=" 各指标独立核算，不默认单位可比。";
            // Reuse the single-metric calculator over exact per-metric projections.
            for(int metric:metrics){
                var columns=new ArrayList<AiReportPreviewService.Column>();
                if(dimension>=0)columns.add(preview.columns().get(dimension));
                columns.add(preview.columns().get(metric));
                var rows=new ArrayList<List<String>>();
                for(var row:preview.rows()){
                    if(row.size()!=preview.columns().size())return new Catalog(coverage,List.of());
                    var cells=new ArrayList<String>();
                    if(dimension>=0)cells.add(row.get(dimension));
                    cells.add(row.get(metric));
                    rows.add(Collections.unmodifiableList(cells));
                }
                var part=catalog(new AiReportPreviewService.Preview(preview.title(),preview.type(),columns,rows,preview.limitReached()));
                String prefix="m"+metric+"_";
                String metricName=label(preview.columns().get(metric).name());
                for(var fact:part.facts()){
                    // Bound the prompt: counts, extrema and first four row facts per metric.
                    if(fact.id().startsWith("row_")&&Integer.parseInt(fact.id().substring(4))>=4)continue;
                    facts.add(new Fact(prefix+fact.id(),fact.id().equals("counts")?metricName+"："+fact.text():fact.text()));
                }
            }
            return new Catalog(coverage,List.copyOf(facts));
        }
        int metric=metrics.getFirst();
        var column=preview.columns().get(metric);
        String name=label(column.name());
        boolean fraction=column.aggregation()!=null&&column.aggregation().endsWith("(fraction)");
        String unit=fraction?"（原生增长率小数比率，0.1 表示 10%）":"";
        var stats=AiReportNumbers.facts(preview);
        if(stats!=null){
            facts.add(new Fact("counts","有效数值 "+stats.numericRows()+" 行，缺失 "+stats.missingRows()+" 行；缺失值不计为零。"));
            if(stats.numericRows()>0){
                facts.add(new Fact("minimum",name+"在返回行中的最小值为 "+stats.minimum()+unit+"。"));
                facts.add(new Fact("maximum",name+"在返回行中的最大值为 "+stats.maximum()+unit+"。"));
                if(stats.numericRows()>1){
                    // Reuse the original bounded numeric cells, not reformatted display strings.
                    var numeric=preview.rows().stream().map(row->AiReportNumbers.number(row.get(metric)))
                            .filter(Objects::nonNull).toList();
                    var minimum=Collections.min(numeric);
                    var maximum=Collections.max(numeric);
                    // A sample average of already-aggregated values is not a weighted business average.
                    // Avoid adding ratios or presenting a sample sum as the dataset total.
                    var range=maximum.subtract(minimum);
                    facts.add(new Fact("range",name+"在返回有效行中的极差（最大值减最小值）为 "+
                            AiReportNumbers.text(range)+unit+"。"));
                    java.math.BigDecimal total=java.math.BigDecimal.ZERO;
                    var minRows=new ArrayList<String>();
                    var maxRows=new ArrayList<String>();
                    for(var row:preview.rows()){
                        var n=AiReportNumbers.number(row.get(metric));
                        if(n==null)continue;
                        total=total.add(n);
                        if(dimension>=0){
                            if(n.compareTo(minimum)==0)minRows.add(label(row.get(dimension)));
                            if(n.compareTo(maximum)==0)maxRows.add(label(row.get(dimension)));
                        }
                    }
                    var sorted=numeric.stream().sorted().toList();
                    int size=sorted.size(),middle=size/2;
                    var median=size%2==0?sorted.get(middle-1).add(sorted.get(middle)).divide(java.math.BigDecimal.valueOf(2)):
                            sorted.get(middle);
                    facts.add(new Fact("sample_median",name+"在返回有效汇总行中的中位数为 "+
                            AiReportNumbers.text(median)+unit+"（不是原始明细或全量中位数）。"));
                    long positive=numeric.stream().filter(n->n.signum()>0).count();
                    long negative=numeric.stream().filter(n->n.signum()<0).count();
                    facts.add(new Fact("sign_distribution",name+"在返回有效行中：正值 "+positive+" 行、零值 "+
                            (size-positive-negative)+" 行、负值 "+negative+" 行；不包含缺失行。"));
                    var mean=total.divide(java.math.BigDecimal.valueOf(stats.numericRows()),12,java.math.RoundingMode.HALF_UP);
                    facts.add(new Fact("sample_mean",name+"在返回有效汇总行中的等权算术均值为 "+
                            AiReportNumbers.text(mean)+unit+"（不是原始明细的加权均值或全量均值）。"));
                    if(dimension>=0){
                        facts.add(new Fact("minimum_groups",name+"的返回行最小值对应 "+groupLabels(minRows)+"；"+
                                "共有 "+minRows.size()+" 个返回行达到该值。"));
                        facts.add(new Fact("maximum_groups",name+"的返回行最大值对应 "+groupLabels(maxRows)+"；"+
                                "共有 "+maxRows.size()+" 个返回行达到该值。"));
                    }
                }
            }
        }
        if (dimension>=0) for (var check:AiReportNumbers.outliers(preview)) {
            var groups = new ArrayList<String>();
            for (int index:check.rowIndices()) groups.add(label(preview.rows().get(index).get(dimension)));
            facts.add(new Fact("sample_outliers",name+"在 "+check.observations()+" 个有效汇总行中，有 "
                    +groups.size()+" 行超出样本四分位距法（1.5 倍）的范围 ["+check.lower()+", "+check.upper()+"]"
                    +unit+"，涉及 "+groupLabels(groups)+"。仅提示复核，不代表业务异常。"));
        }
        for(int i=0;i<Math.min(preview.rows().size(),20);i++){
            var row=preview.rows().get(i);
            if(row.size()!=preview.columns().size())continue;
            var number=AiReportNumbers.number(row.get(metric));
            if(number==null)continue;
            String group=dimension<0?"":label(row.get(dimension))+"：";
            facts.add(new Fact("row_"+i,group+name+" = "+AiReportNumbers.text(number)+unit+"。"));
        }
        return new Catalog(coverage,List.copyOf(facts));
    }
    private static String groupLabels(List<String> rows){
        // Preserve ties, including repeated labels; never claim a unique winning group.
        return String.join("、",rows.stream().limit(3).toList())+(rows.size()>3?" 等返回行":"");
    }
    static String render(Catalog catalog,String response){
        var available=new LinkedHashMap<String,Fact>();
        catalog.facts().forEach(f->available.put(f.id(),f));
        var selected=new LinkedHashSet<String>();
        boolean valid=false;
        if(response!=null&&response.length()<=1024){
            try{
                var root=JSON.readTree(response);
                if(root!=null&&root.isObject()&&root.size()==1&&root.path("facts").isArray()&&root.path("facts").size()<=6){
                    valid=true;
                    for(var node:root.path("facts")){
                        if(!node.isTextual()||!available.containsKey(node.asText())||!selected.add(node.asText())){
                            valid=false;break;
                        }
                    }
                    if(selected.isEmpty()&&!available.isEmpty())valid=false;
                }
            }catch(Exception malformed){valid=false;}
        }
        if(!valid){
            selected.clear();
            for(String id:List.of("counts","minimum","maximum"))if(available.containsKey(id))selected.add(id);
            if(selected.isEmpty()){
                available.keySet().stream().filter(id->id.endsWith("_counts")).limit(4).forEach(selected::add);
                available.keySet().stream().filter(id->id.endsWith("_maximum")).limit(Math.max(0,6-selected.size())).forEach(selected::add);
                if(selected.isEmpty())available.keySet().stream().limit(3).forEach(selected::add);
            }
        }
        var out=new StringBuilder(catalog.coverage());
        out.append(valid?"\n已核验事实（AI 选择，服务端生成）：":"\n基础事实摘要（模型选择未通过校验，服务端回退）：");
        if(selected.isEmpty())out.append("\n没有可验证的数值事实。");
        for(String id:selected)out.append("\n- ").append(available.get(id).text());
        out.append("\n以上仅为所示查询结果，不推断原因、总体、预测或未提供的统计口径。");
        return out.toString();
    }
}
