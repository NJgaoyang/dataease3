package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

class AiReportDesignTest {
    private static AiReportPlan.Chart chart(String type) {
        return new AiReportPlan.Chart(type, "chart", List.of(), List.of());
    }
    @Test void autoPlacesEverySupportedCountWithoutOverlap() {
        for (int count=1;count<=24;count++) {
            for (String type:List.of("indicator","bar","table-info","pie","area")) {
                var charts=Collections.nCopies(count,chart(type));
                var design=AiReportDesign.validate(new AiReportPlan.Design("dark",List.of("#ABCDEF"),null,null),charts);
                assertEquals(count,design.positions().size());
                assertEquals(design,AiReportDesign.validate(design,charts));
            }
        }
    }
    @Test void rejectsInvalidGeometryAndNonColorPayloads() {
        var charts=List.of(chart("pie"),chart("bar"));
        var first=new AiReportPlan.Position(0,0,36,24,true);
        for (var second:List.of(new AiReportPlan.Position(30,0,36,24,false),
                new AiReportPlan.Position(36,0,37,24,false),
                new AiReportPlan.Position(36,0,36,24,true),
                new AiReportPlan.Position(-1,0,36,24,false))) {
            assertThrows(IllegalArgumentException.class,()->AiReportDesign.validate(
                    new AiReportPlan.Design("light",null,List.of(first,second),null),charts));
        }
        assertThrows(IllegalArgumentException.class,()->AiReportDesign.validate(
                new AiReportPlan.Design("light",List.of("url(https://example.com)"),null,null),charts));
        assertThrows(IllegalArgumentException.class,()->AiReportDesign.validate(
                new AiReportPlan.Design("evil",null,null,null),charts));
        assertThrows(IllegalArgumentException.class,()->AiReportDesign.validate(
                new AiReportPlan.Design("dark",null,null,List.of("<script>")),charts));
    }
}
