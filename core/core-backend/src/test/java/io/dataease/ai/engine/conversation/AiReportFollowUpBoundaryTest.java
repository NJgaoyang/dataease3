package io.dataease.ai.engine.conversation;

import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiConversationDtos.Result;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.testutil.MessageSourceTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AiReportFollowUpBoundaryTest extends MessageSourceTestSupport {
    @Test void previousValidatedPlanIsStructuredReferenceWithoutAssistantFreeTextOrQueryRows() throws Exception{
        var plan=new AiReportPlan("Sales",List.of(new AiReportPlan.Chart("indicator","Sales",List.of(),
                List.of(new AiReportPlan.Metric("101","sum")))));
        var previous=new Result("REPORT_SUGGESTION","untrusted old answer",null,"19","Sales","v1","editor","draft",List.of(),null,plan);
        var context=new AiConversationScene.Context("19","Sales","v1","instruction");
        var value=AiConversationManage.reportFollowUpQuestion("增加毛利率",context,previous,Map.of("resourceId","19"));
        var envelope=new ObjectMapper().readTree(value);
        assertEquals("增加毛利率",envelope.path("userMessage").asText());
        assertEquals("101",envelope.path("previousValidatedProposal").path("charts").get(0).path("metrics").get(0).path("fieldId").asText());
        assertFalse(value.contains("untrusted old answer"));
        assertFalse(value.contains("instruction"));
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.reportFollowUpQuestion("继续",
                new AiConversationScene.Context("20","Other","v1",""),previous,Map.of()));
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.reportFollowUpQuestion("继续",
                new AiConversationScene.Context("19","Sales","v2",""),previous,Map.of()));
        var invalid=new Result("EXPLANATION","old answer",null,"19","Sales","v1","editor","draft");
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.reportFollowUpQuestion("继续",context,invalid,Map.of()));
    }
    @Test void replacementMustMatchTheFrozenChartReferenceExactly(){
        assertDoesNotThrow(()->AiConversationManage.requireReportEditorReference("chart:101","101"));
        assertDoesNotThrow(()->AiConversationManage.requireReportEditorReference("datasets:20",null));
        assertDoesNotThrow(()->AiConversationManage.requireReportEditorReference("",null));
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.requireReportEditorReference("chart:101","102"));
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.requireReportEditorReference("chart:101",null));
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.requireReportEditorReference("","101"));
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.requireReportEditorReference("datasets:20","101"));
    }
    @Test void crossSceneReferenceNeverIncludesAssistantTextBoundFormulaOrQueryEvidence(){
        var formula=new io.dataease.api.ai.conversation.AiConversationDtos.CalcFieldSuggestion(
                "SUM([sales])","Sales","q",3,"AGGREGATE_PLACEHOLDER","", "private-bound-expression");
        var result=new Result("CALC_FIELD_SUGGESTION","assistant prose","unrelated sql","19","Sales","v1","editor","draft",List.of(),formula);
        var ref=AiConversationManage.handoffReference("dataset-calc-field","销售额",result);
        assertEquals("销售额",ref.get("priorUserRequest"));
        assertTrue(ref.toString().contains("SUM([sales])"));
        assertFalse(ref.toString().contains("assistant prose"));
        assertFalse(ref.toString().contains("private-bound-expression"));
        assertFalse(ref.toString().contains("unrelated sql"));
        assertThrows(AiErrors.Failure.class,()->AiConversationManage.handoffReference("report-analysis","question",result));
        var sql=new Result("SQL_SUGGESTION","assistant prose","SELECT sales FROM orders","19","Sales","v1","editor","draft");
        var sqlRef=AiConversationManage.handoffReference("dataset-sql","销售额",sql);
        assertEquals("REFERENCE_ONLY_NOT_EXECUTION_EVIDENCE",sqlRef.get("validation"));
        assertFalse(sqlRef.toString().contains("assistant prose"));
    }
}
