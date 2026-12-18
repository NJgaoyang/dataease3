package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class AiReportSectionsTest {
    private static final Map<String,AiReportValidator.Field> FIELDS = Map.of(
            "1", new AiReportValidator.Field("1","城市",0,"d",""),
            "2", new AiReportValidator.Field("2","含税收入",3,"q","实收租金"),
            "3", new AiReportValidator.Field("3","设备编号",0,"d",""));

    private static AiReportPlan.Chart chart(String label) {
        return new AiReportPlan.Chart("indicator",label,List.of(),List.of(new AiReportPlan.Metric("2","sum")));
    }

    @Test void appendingRevalidatesAllOriginalSelectorsAndPreservesOrder() {
        var charts = List.of(chart("原始"));
        var base = AiReportValidator.validate(new AiReportPlan("原报表",charts,2,
                List.of(new AiReportPlan.Selector("1","select")),null,
                new AiReportPlan.Design("dark",List.of("#aabbcc"),null,List.of("原图说明")),
                List.of("sure","reset")),FIELDS);
        var next = new AiReportPlan("新增",List.of(chart("新增")));
        var combined = AiReportValidator.validate(AiReportSections.append(base,next),FIELDS);
        assertEquals(List.of(chart("原始"),chart("新增")),combined.charts());
        assertEquals(base.name(),combined.name());
        assertEquals(base.selectorButtons(),combined.selectorButtons());
        assertEquals(base.design().unmatched(),combined.design().unmatched());
        assertEquals(2,combined.design().positions().size());
        assertFalse(AiReportSections.canAppend(base,new AiReportPlan("重复",charts)));
        assertFalse(AiReportSections.canAppend(base,new AiReportPlan("超限",Collections.nCopies(24,chart("新增")))));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(combined,Map.of("2",FIELDS.get("2"))));
        var fixed = new AiReportPlan("固定",charts,null,null,null,new AiReportPlan.Design("dark",null,
                List.of(new AiReportPlan.Position(0,0,12,8,false)),null));
        assertFalse(AiReportSections.canAppend(fixed,next));
    }

    @Test void textAndConditionalThresholdsMustBeTraceableToThisRequestOrEarlierPlan() {
        var measure = new AiReportPlan.Metric(null,"formula",
                new AiReportPlan.Calculation("达标收入","SUM(CASE WHEN [2] >= 10 THEN [2] ELSE 0 END)"));
        var proposal = new AiReportPlan("收入",List.of(new AiReportPlan.Chart("indicator","收入",
                List.of(),List.of(measure),null,null,List.of(new AiReportPlan.Filter("1","eq","南京")))));
        var scopes = Map.of("12",FIELDS);
        assertTrue(AiReportSections.supportedFilters(proposal,null,"南京收入达10元","12",scopes));
        assertFalse(AiReportSections.supportedFilters(proposal,null,"南京收入达100元","12",scopes));
        assertFalse(AiReportSections.supportedFilters(proposal,null,"苏州收入达10元","12",scopes));
        assertTrue(AiReportSections.supportedFilters(proposal,proposal,"换一个标题","12",scopes));
        assertFalse(AiReportSections.supportedFilters(proposal,null,"按截图生成","12",scopes));
    }

    @Test void lookupReturnsOnlyServerSuppliedAuthorizedFieldsAndConfirmedAliases() {
        var fields = new LinkedHashMap<>(FIELDS);
        for (int i=100;i<400;i++) fields.put(""+i,new AiReportValidator.Field(""+i,"项目"+i,0,"d",""));
        fields.put("400",new AiReportValidator.Field("400","设备型号",0,"d","机器类别"));
        var scopes = Map.of("12",Map.copyOf(fields));
        assertEquals("400",AiReportSections.findFields(scopes,"机器类别").getFirst().field().id());
        assertEquals(12,AiReportSections.findFields(scopes,"项目").size());
        assertTrue(AiReportSections.findFields(scopes,"成本").isEmpty());
        assertTrue(AiReportSections.findFields(scopes,"  ").isEmpty());
    }
}
