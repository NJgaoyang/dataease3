package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AiReportNativeCombinationTest extends MessageSourceTestSupport {
    private static AiReportNativeCombinationService.Request grouped(String until, boolean confirmed,
                                                                     List<String> targets) {
        var a=new AiReportCompareService.Operand("11","101","sum","103","2025-01-01","2025-02-01");
        var b=new AiReportCompareService.Operand("12","201","avg","203","2025-01-01",until);
        var source=new AiReportCombinationCanvasService.Definition(List.of(
                new AiReportCompareService.CombinationOperand(a,"102"),
                new AiReportCompareService.CombinationOperand(b,"202")),true,true,"(A-B)/B");
        var mapping=new AiReportNativeCombinationService.Mapping("13",targets,"303","304",confirmed);
        return new AiReportNativeCombinationService.Request("42","费用率",source,mapping,"line",true,true,List.of());
    }
    @Test void groupedCalculationUsesOnlyMappedIdsAndSharedNativeFilter() {
        var plan=AiReportNativeCombinationService.plan(grouped("2025-02-01",true,List.of("301","302")));
        var fields=new HashMap<String,AiReportValidator.Field>();
        for (var id : List.of("301","302","303","304")) {
            int type=id.equals("303") ? 0 : id.equals("304") ? 1 : 3;
            fields.put(id,new AiReportValidator.Field(id,id,type,type==3 ? "q" : "d",""));
        }
        var validated=AiReportValidator.validate(plan,fields);
        assertEquals(2,validated.charts().size());
        assertEquals("table-normal",validated.charts().getLast().type());
        assertEquals("303",validated.selectors().getFirst().fieldId());
        assertEquals(List.of("sure","reset","clear"),validated.selectorButtons());
        assertEquals("ROUND((SUM([301]) - AVG([302])) / NULLIF(AVG([302]),0),12)",
                validated.charts().getFirst().metrics().getFirst().calculation().expression());
        assertTrue(validated.charts().stream().allMatch(chart -> chart.filters().size()==2
                && chart.filters().stream().allMatch(f -> "304".equals(f.fieldId()))));
        fields.remove("301");
        assertThrows(IllegalArgumentException.class,() -> AiReportValidator.validate(plan,fields));
    }
    @Test void rejectUnconfirmedMappingsChangedWindowsAndInvalidColumns() {
        for (var request : List.of(
                grouped("2025-02-01",false,List.of("301","302")),
                grouped("2025-03-01",true,List.of("301","302")),
                grouped("2025-02-01",true,List.of("301")),
                grouped("2025-02-01",true,List.of("301","301")),
                grouped("2025-02-01",true,List.of("303","302")),
                grouped("2025-02-01",true,List.of("301","302] + SQL")))) {
            assertThrows(AiErrors.Failure.class,() -> AiReportNativeCombinationService.plan(request));
        }
    }
    @Test void expressionRenderingUsesTheSamePrecedenceAndGuardsEveryDivision() {
        var formula=AiReportCombinationFormula.parse("A / (B / C) - -D",4);
        assertEquals("7",formula.evaluate(List.of("8","4","2","3")));
        assertNull(formula.evaluate(List.of("8","0","2","3")));
        assertEquals("(ROUND(SUM([1]) / NULLIF(ROUND(COUNT([2]) / NULLIF(AVG([3]),0),12),0),12) - (0 - MIN([4])))",
                formula.nativeExpression(List.of("SUM([1])","COUNT([2])","AVG([3])","MIN([4])")));
        assertThrows(AiErrors.Failure.class,() -> formula.nativeExpression(
                List.of("SUM([1])","COALESCE([2],0)","AVG([3])","MIN([4])")));
    }
    @Test void scalarCombinationProducesOneEditableIndicatorWithoutUnrelatedFilters() {
        var a=new AiReportCompareService.Operand("11","101","sum",null,null,null);
        var b=new AiReportCompareService.Operand("12","201","count",null,null,null);
        var source=new AiReportCombinationCanvasService.Definition(List.of(
                new AiReportCompareService.CombinationOperand(a,null),
                new AiReportCompareService.CombinationOperand(b,null)),false,true,"A/B");
        var mapping=new AiReportNativeCombinationService.Mapping("13",List.of("301","302"),null,null,true);
        var request=new AiReportNativeCombinationService.Request("42","单均费用",source,mapping,
                "indicator",false,false,List.of());
        var plan=AiReportNativeCombinationService.plan(request);
        var verified=AiReportValidator.validate(plan,Map.of(
                "301",new AiReportValidator.Field("301","费用",3,"q",""),
                "302",new AiReportValidator.Field("302","单号",0,"d","")));
        assertNull(verified.selectors());
        assertEquals(1,verified.charts().size());
        assertEquals("indicator",verified.charts().getFirst().type());
        assertEquals("ROUND(SUM([301]) / NULLIF(COUNT([302]),0),12)",
                verified.charts().getFirst().metrics().getFirst().calculation().expression());
        assertThrows(AiErrors.Failure.class,() -> AiReportNativeCombinationService.plan(
                new AiReportNativeCombinationService.Request("42","单均费用",source,mapping,
                        "bar",false,true,List.of())));
    }
}
