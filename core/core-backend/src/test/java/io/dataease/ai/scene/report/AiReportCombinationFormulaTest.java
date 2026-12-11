package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AiReportCombinationFormulaTest extends MessageSourceTestSupport {
    @Test void precedenceAndExactDecimalArithmetic(){
        var formula=AiReportCombinationFormula.parse("(A-B)/C*100",3);
        assertEquals("25",formula.evaluate(List.of("120.01","70.01","200")));
        assertEquals("123456789012345.69",AiReportCombinationFormula.parse("A+B",2)
                .evaluate(List.of("123456789012345.67","0.02")));
        assertEquals("-10",AiReportCombinationFormula.parse("-A+B*2",2).evaluate(List.of("14","2")));
        assertEquals("0.333333333333",AiReportCombinationFormula.parse("A/B",2).evaluate(List.of("1","3")));
        assertNull(formula.evaluate(List.of("120","70","0")));
        assertNull(formula.evaluate(Arrays.asList("120",null,"200")));
        assertThrows(AiErrors.Failure.class,()->formula.evaluate(List.of("NaN","70","200")));
        assertEquals("10",AiReportCombinationFormula.parse("A+B-C+D",4).evaluate(List.of("1","2","3","10")));
    }
    @Test void grammarRejectsUnboundUnusedAliasesSqlAndExcessiveDepth(){
        for(var invalid:List.of("A","A+C","A+B;SELECT","A/**/B","SUM(A)+B","A^B","A1+B","A+B+1e9",
                "A+B+1.2.3","A+B+1234567890123","(".repeat(14)+"A+B"+")".repeat(14),
                "A+B"+"+1".repeat(40),"A B","A+B)","A+"))
            assertThrows(AiErrors.Failure.class,()->AiReportCombinationFormula.parse(invalid,2),invalid);
    }
    @Test void completeGroupAlignmentPreservesMissingAndNullSeparately(){
        var a=new TreeMap<String,String>();a.put("E","120");a.put("W",null);
        var b=Map.of("E","70","W","1","N","5");
        var c=Map.of("E","200","N","10");
        var result=AiReportCompareService.combineRows(List.of(a,b,c),true,AiReportCombinationFormula.parse("(A-B)/C*100",3));
        assertEquals(List.of("E","N","W"),result.stream().map(AiReportCompareService.CombinationRow::key).toList());
        assertEquals("25",result.getFirst().calculated());
        assertFalse(result.get(1).values().getFirst().present());assertNull(result.get(1).calculated());
        assertTrue(result.get(2).values().getFirst().present());assertNull(result.get(2).calculated());
        var empty=AiReportCompareService.combineRows(List.of(Map.of(),Map.of()),false,AiReportCombinationFormula.parse("A+B",2));
        assertEquals(1,empty.size());assertNull(empty.getFirst().calculated());
    }
}
