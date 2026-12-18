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

    private static AiReportPlan.Design reference(String background, String font, String frame,
                                                 List<List<Integer>> groups) {
        return new AiReportPlan.Design("dark", null, null, null, new AiReportPlan.Skin(background,
                null,null,18,font,"center",true,8,frame,true,groups));
    }

    @Test void rejectsCssInjectionMissingMembersAndOverlappingGroupBoxes() {
        var charts=Collections.nCopies(4, chart("bar"));
        var design=AiReportDesign.validate(reference("#162344","PingFang","line",
                List.of(List.of(1,0),List.of(2,3))),charts);
        assertEquals(List.of(0,1),design.skin().groups().getFirst());
        assertEquals(design,AiReportDesign.validate(design,charts));
        for (var invalid:List.of(reference("url(x)",null,null,null),
                reference(null,"font-family: serif",null,null),
                reference(null,null,"board/board_2.svg",null),
                reference(null,null,null,List.of(List.of(0,3))),
                reference(null,null,null,List.of(List.of(0,1),List.of(0,2))),
                reference(null,null,null,List.of(List.of(0,4))),
                reference(null,null,null,List.of(List.of(0,0))))) {
            assertThrows(IllegalArgumentException.class,()->AiReportDesign.validate(invalid,charts));
        }
    }
}
