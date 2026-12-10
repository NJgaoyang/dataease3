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
}
