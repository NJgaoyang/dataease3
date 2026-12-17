package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.engine.utils.VerifiedFieldExpression;
import java.util.*;
import java.util.regex.Pattern;

/** Restricted aggregate arithmetic, not free SQL. Every field reference must be
 * an authorized physical field inside an approved single-field aggregate. Only COUNT may
 * use non-numeric fields. Division must have a non-zero literal or an explicit NULLIF guard. */
final class AiReportFormula {
    private AiReportFormula(){}
    private static final String FIELD = "\\[([1-9][0-9]{0,18})]";
    private static final Pattern LEAF = Pattern.compile(
            "(SUM|AVG|MIN|MAX|COUNT) *\\( *(DISTINCT +)?" + FIELD + " *\\)"
            + "|SUM *\\( *CASE +WHEN +" + FIELD + " *(?:>=|<=|<>|=|<|>) *"
            + "[+-]?[0-9]{1,18}(?:\\.[0-9]{1,8})? +THEN +(?:" + FIELD + "|1) +ELSE +0 +END *\\)");
    private static final Pattern FUNCTION=Pattern.compile("[A-Z]+");
    private static final Set<String> SCALAR=Set.of("ABS","ROUND","NULLIF","COALESCE","CEIL","FLOOR","SQRT");
    private static final Set<Integer> COUNT_TYPES=Set.of(0,1,2,3,4,5,7);
    private static final Pattern NUMBER=Pattern.compile("[+-]?[0-9]+(?:\\.[0-9]+)?");
    static AiReportPlan.Calculation validate(AiReportPlan.Calculation formula,Map<String,AiReportValidator.Field> fields){
        if(formula==null||formula.name()==null||formula.name().isBlank()||formula.name().length()>80||
                formula.name().codePoints().anyMatch(c->Character.isISOControl(c)||c=='<'||c=='>')||
                formula.expression()==null||formula.expression().length()>512)throw invalid();
        String raw=formula.expression();
        if(!raw.matches("[A-Za-z0-9\\[\\]()+*/., <>=-]+")||raw.contains("--")||raw.contains("/*")||raw.contains("*/"))throw invalid();
        // Whitespace may separate tokens, but must never create a new token or identifier.
        String expr=raw.strip().toUpperCase(Locale.ROOT);
        var leaves=LEAF.matcher(expr);
        var ids=new HashSet<Long>();
        int count=0;
        var remaining=new StringBuilder();
        while(leaves.find()){
            boolean counting = "COUNT".equals(leaves.group(1));
            if (++count > 12 || leaves.group(2) != null && !counting) throw invalid();
            // Check both the condition and the value of a conditional SUM.
            for (int index = 3; index <= 5; index++) {
                String id = leaves.group(index);
                if (id == null) continue;
                var field = fields.get(id);
                if (field == null || field.calculated() || field.deType() == null
                        || !(counting ? COUNT_TYPES : Set.of(2, 3)).contains(field.deType())) throw invalid();
                try { ids.add(Long.parseLong(id)); }
                catch (NumberFormatException bad) { throw invalid(); }
            }
            leaves.appendReplacement(remaining,"(1)");
        }
        leaves.appendTail(remaining);
        if(count==0||ids.size()>8||remaining.indexOf("[")>=0||remaining.indexOf("]")>=0)throw invalid();
        var funcs=FUNCTION.matcher(remaining);
        while(funcs.find())if(!SCALAR.contains(funcs.group()))throw invalid();
        var parsed=VerifiedFieldExpression.parse(expr);
        if(parsed.isEmpty()||!parsed.get().fieldIds().equals(ids)||VerifiedFieldExpression.parse(remaining.toString()).isEmpty()
                ||!safeDivisions(expr))throw invalid();
        return new AiReportPlan.Calculation(formula.name().strip(),expr);
    }
    /** Formula syntax was already verified. Refuse data-dependent denominators without an
     * explicit zero guard, rather than convert an undefined ratio into an invented zero. */
    private static boolean safeDivisions(String expr){
        for(int i=0;i<expr.length();i++){
            if(expr.charAt(i)!='/')continue;
            int start=skipSpaces(expr,i+1);
            if(start>=expr.length())return false;
            // Constants such as /100 or /12 are valid unit conversions. The verified
            // grammar guarantees the matched number is the immediate arithmetic operand.
            var number=NUMBER.matcher(expr).region(start,expr.length());
            if(number.lookingAt()){
                if(new java.math.BigDecimal(number.group()).signum()==0)return false;
                continue;
            }
            if(!expr.startsWith("NULLIF",start))return false;
            int open=skipSpaces(expr,start+6);
            if(open>=expr.length()||expr.charAt(open)!='(')return false;
            int depth=1, comma=-1, close=-1;
            for(int j=open+1;j<expr.length();j++){
                char c=expr.charAt(j);
                if(c=='(')depth++;
                else if(c==')'){if(--depth==0){close=j;break;}}
                else if(c==','&&depth==1){if(comma!=-1)return false;comma=j;}
            }
            if(comma<0||close<0||!expr.substring(comma+1,close).strip().matches("[+-]?0+(?:\\.0+)?"))return false;
        }
        return true;
    }
    private static int skipSpaces(String value,int from){
        while(from<value.length()&&value.charAt(from)==' ')from++;
        return from;
    }
    static boolean generated(AiReportPlan plan){
        return plan.charts().stream().flatMap(chart->chart.metrics().stream()).anyMatch(metric->metric.calculation()!=null);
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("invalid aggregate formula");}
}
