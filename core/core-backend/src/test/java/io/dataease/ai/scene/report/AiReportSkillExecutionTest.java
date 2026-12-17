package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.engine.skill.AiSkillRegistry;
import io.dataease.ai.engine.skill.AiSkillRun;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class AiReportSkillExecutionTest extends MessageSourceTestSupport {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String,Map<String,AiReportValidator.Field>> FIELDS = Map.of("19",Map.of(
            "101",new AiReportValidator.Field("101","租金",3,"quota",""),
            "102",new AiReportValidator.Field("102","地区",0,"dimension","")));
    private static AiReportPlan plan(String id) {
        return new AiReportPlan("报表",List.of(new AiReportPlan.Chart("indicator","租金",List.of(),
                List.of(new AiReportPlan.Metric(id,"sum")))));
    }

    @Test void correctedProposalStartsFreshAndOnlyValidScopeCanReachTheTerminalStage() throws Exception {
        var workflow = AiSkillRegistry.workflow("text",List.of("chart-plan"));
        var run = new AiReportSkillExecution(workflow,"19",FIELDS,"租金",null,false,false);
        var events = new ArrayList<AiSkillRun.Transition>();
        var rejection = JSON.readTree(run.execute(JSON.writeValueAsString(plan("999")),()->{},Long.MAX_VALUE,events::add));
        assertEquals("field_map",rejection.path("code").asText());
        assertFalse(rejection.has("plan"));
        assertEquals(2,events.size());
        assertEquals("FAILED",events.getLast().status());
        var next = JSON.readTree(run.execute(JSON.writeValueAsString(plan("101")),()->{},Long.MAX_VALUE,events::add));
        assertEquals("VALID",next.path("status").asText());
        assertNotEquals(events.getFirst().id(),events.get(2).id());
        assertEquals("SUCCEEDED",events.getLast().status());
        assertTrue(events.getLast().id().endsWith("/validate"));
        var withSelector = new AiReportPlan("报表",plan("101").charts(),null,List.of(new AiReportPlan.Selector("102","select")));
        var excluded = JSON.readTree(run.execute(JSON.writeValueAsString(withSelector),()->{},Long.MAX_VALUE,events::add));
        assertEquals("skill_filters",excluded.path("code").asText());
        var layout = new AiReportPlan("报表",plan("101").charts(),2,null);
        assertEquals("skill_layout",JSON.readTree(run.execute(JSON.writeValueAsString(layout),()->{},Long.MAX_VALUE,
                events::add)).path("code").asText());
    }

    @Test void imageRequiresRealPlacementAndAcyclicBindingsStillRequireSourceChecks() throws Exception {
        var run = new AiReportSkillExecution(AiSkillRegistry.workflow("image"),"19",FIELDS,"租金",null,false,false);
        var noPosition = JSON.readTree(run.execute(JSON.writeValueAsString(plan("101")),()->{},Long.MAX_VALUE,AiSkillRun.SILENT));
        assertEquals("visual_reference",noPosition.path("code").asText());
        var design = new AiReportPlan.Design("light",null,List.of(new AiReportPlan.Position(0,0,36,12,false)),null);
        var placed = new AiReportPlan("报表",plan("101").charts(),null,null,null,design);
        var reply = JSON.readTree(run.execute(JSON.writeValueAsString(placed),()->{},Long.MAX_VALUE,AiSkillRun.SILENT));
        assertEquals("VALID",reply.path("status").asText());
        assertEquals(36,reply.at("/plan/design/positions/0/width").asInt());
        var fabricated = new AiReportPlan.Chart("indicator","租金",List.of(),plan("101").charts().getFirst().metrics(),
                null,null,List.of(new AiReportPlan.Filter("102","eq","未提供的地区")));
        var forged = new AiReportPlan("报表",List.of(fabricated),null,null,null,design);
        var denied = JSON.readTree(run.execute(JSON.writeValueAsString(forged),()->{},Long.MAX_VALUE,AiSkillRun.SILENT));
        assertEquals("filter_source",denied.path("code").asText());
        assertFalse(denied.has("plan"));
    }

    @Test void metadataSelectionPreservesAmbiguityAndNeverConsultsOtherScopes() {
        var fields = new HashMap<String,AiReportValidator.Field>();
        for (int i=0; i<48; i++) fields.put(""+i,new AiReportValidator.Field(""+i,"字段"+i,0,"dimension",""));
        fields.putAll(FIELDS.get("19"));
        assertEquals(1,AiReportSkillExecution.suggestions(Map.of("19",fields),"按月展示租金").size());
        var matches = AiReportSkillExecution.suggestions(Map.of("19",fields,"20",fields),"按月展示租金");
        assertEquals(List.of("19","20"),matches.stream().map(AiReportSections.Match::datasetId).toList());
        assertTrue(AiReportSkillExecution.suggestions(Map.of("19",fields),"不存在的业务指标").isEmpty());
    }
}
