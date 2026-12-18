package io.dataease.ai.scene.report;

import java.math.*;
import java.util.*;

/** Exact decimal arithmetic on delivered, authorized cells only. No implied totals or causal claims. */
public final class AiReportNumbers {
    private AiReportNumbers(){}
    public record Comparison(String difference,String ratio,String percentChange){}
    public record Facts(int returnedRows,int numericRows,int missingRows,String minimum,String maximum,
                        boolean partial){}
    /** One measure at a time. Row indices refer to the original projection, never sorted positions. */
    public record OutlierCheck(int column, int observations, String lower, String upper,
                               List<Integer> rowIndices) {}

    private static BigDecimal middle(List<BigDecimal> values) {
        int i = values.size()/2;
        return values.size()%2 == 0 ? values.get(i-1).add(values.get(i)).divide(BigDecimal.valueOf(2)) : values.get(i);
    }

    /** Tukey fences computed from the medians of the lower/upper halves, excluding the middle
     * observation for odd sizes. No extrapolation, weighting, imputation or cross-unit pooling. */
    static List<OutlierCheck> outliers(AiReportPreviewService.Preview sample) {
        if (sample.rows().size() < 8 || sample.rows().size() > 50 || "table-info".equals(sample.type())
                || sample.columns().stream().filter(c -> !c.metric()).count() != 1) return List.of();
        var checks = new ArrayList<OutlierCheck>();
        for (int col=0; col<sample.columns().size(); col++) {
            if (!sample.columns().get(col).metric()) continue;
            var values = new LinkedHashMap<Integer,BigDecimal>();
            for (int i=0; i<sample.rows().size(); i++) {
                var row = sample.rows().get(i);
                if (row.size()!=sample.columns().size()) return List.of();
                if (row.get(col)==null) continue;
                BigDecimal value = number(row.get(col));
                if (value==null) return List.of();
                values.put(i,value);
            }
            int size = values.size();
            if (size < 8) continue;
            var sorted = values.values().stream().sorted().toList();
            var q1 = middle(sorted.subList(0,size/2));
            var q3 = middle(sorted.subList(size-size/2,size));
            var iqr = q3.subtract(q1);
            if (iqr.signum() == 0) continue;
            var margin = iqr.multiply(new BigDecimal("1.5"));
            var lower = q1.subtract(margin);
            var upper = q3.add(margin);
            var flagged = values.entrySet().stream().filter(e ->
                    e.getValue().compareTo(lower)<0 || e.getValue().compareTo(upper)>0)
                    .map(Map.Entry::getKey).toList();
            if (!flagged.isEmpty()) checks.add(new OutlierCheck(col,size,text(lower),text(upper),flagged));
        }
        return List.copyOf(checks);
    }

    static BigDecimal number(String value){
        if(value==null||value.length()>256||!value.matches("-?[0-9]{1,128}(\\.[0-9]{1,128})?([eE][+-]?[0-9]{1,3})?"))return null;
        try{
            var number=new BigDecimal(value);
            return number.precision()<=256&&Math.abs((long)number.scale())<=256?number:null;
        }catch(NumberFormatException invalid){return null;}
    }
    static String text(BigDecimal number){return number==null?null:number.stripTrailingZeros().toPlainString();}
    public static Comparison compare(String current,String baseline){
        BigDecimal a=number(current),b=number(baseline);
        if(a==null||b==null)return new Comparison(null,null,null);
        var difference=a.subtract(b);
        var ratio=b.signum()==0?null:a.divide(b,12,RoundingMode.HALF_UP);
        // Percentage change uses a positive baseline only. Zero/negative baseline is ambiguous.
        var percent=b.signum()<=0?null:difference.multiply(BigDecimal.valueOf(100)).divide(b,8,RoundingMode.HALF_UP);
        return new Comparison(text(difference),text(ratio),text(percent));
    }
    public static Facts facts(AiReportPreviewService.Preview preview){
        int index=-1;
        for(int i=0;i<preview.columns().size();i++)if(preview.columns().get(i).metric()){
            if(index>=0)return null;
            index=i;
        }
        if(index<0)return null;
        BigDecimal min=null,max=null;int numeric=0,missing=0;
        for(var row:preview.rows()){
            if(row.size()!=preview.columns().size())return null;
            if(row.get(index)==null){missing++;continue;}
            var value=number(row.get(index));
            if(value==null)return null;
            numeric++;
            if(min==null||value.compareTo(min)<0)min=value;
            if(max==null||value.compareTo(max)>0)max=value;
        }
        return new Facts(preview.rows().size(),numeric,missing,text(min),text(max),preview.limitReached());
    }
}
