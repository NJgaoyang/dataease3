package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.engine.utils.VerifiedFieldExpression;
import java.util.*;
import java.util.regex.Pattern;

/** Restricted aggregate arithmetic, not free SQL. Every field reference must be
 * a physical numeric field inside an approved single-field aggregate. */
final class AiReportFormula {
    private AiReportFormula(){}
    private static final Pattern FUNCTION=Pattern.compile("[A-Z]+");
    private static final Set<String> SCALAR=Set.of("ABS","ROUND","NULLIF","COALESCE");
    static AiReportPlan.Calculation validate(AiReportPlan.Calculation formula,Map<String,AiReportValidator.Field> fields){
        if(formula==null||formula.name()==null||formula.name().isBlank()||formula.name().length()>80||
                formula.name().codePoints().anyMatch(c->Character.isISOControl(c)||c=='<'||c=='>')||
                formula.expression()==null||formula.expression().length()>512)throw invalid();
        String raw=formula.expression();
        if(!raw.matches("[A-Za-z0-9\\[\\]()+*/., -]+")||raw.contains("--")||raw.contains("/*")||raw.contains("*/"))throw invalid();
        // Whitespace may separate tokens, but must never create a new token or identifier.
        String expr=raw.strip().toUpperCase(Locale.ROOT);
        var leaves=Pattern.compile("(SUM|AVG|MIN|MAX|COUNT) *\\( *\\[([1-9][0-9]{0,18})] *\\)").matcher(expr);
        var ids=new HashSet<Long>();
        int count=0;
        var remaining=new StringBuilder();
        while(leaves.find()){
            var f=fields.get(leaves.group(2));
            if(++count>12||f==null||f.calculated()||f.deType()==null||!Set.of(2,3).contains(f.deType()))throw invalid();
            try{ids.add(Long.parseLong(leaves.group(2)));}catch(NumberFormatException bad){throw invalid();}
            leaves.appendReplacement(remaining,"(1)");
        }
        leaves.appendTail(remaining);
        if(count==0||ids.size()>8||remaining.indexOf("[")>=0||remaining.indexOf("]")>=0)throw invalid();
        var funcs=FUNCTION.matcher(remaining);
        while(funcs.find())if(!SCALAR.contains(funcs.group()))throw invalid();
        var parsed=VerifiedFieldExpression.parse(expr);
        if(parsed.isEmpty()||!parsed.get().fieldIds().equals(ids)||VerifiedFieldExpression.parse(remaining.toString()).isEmpty())throw invalid();
        return new AiReportPlan.Calculation(formula.name().strip(),expr);
    }
    static boolean generated(AiReportPlan plan){
        return plan.charts().stream().flatMap(chart->chart.metrics().stream()).anyMatch(metric->metric.calculation()!=null);
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("invalid aggregate formula");}
}
