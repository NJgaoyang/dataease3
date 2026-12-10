package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.server.AiReportServer;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiConversationDtos.Result;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportAnalysisScopeTest extends MessageSourceTestSupport {
    @Test void analysisHandoffBindsActualSecondaryDatasetAndRejectsChangedRevision() throws Exception {
        var access=mock(AiAccess.class);
        var owner=new AiAccess.Identity(1L,2L,null,null,"family");
        when(access.capture()).thenReturn(owner);
        var reports=mock(AiReportCreateScene.class);
        var drafts=mock(AiReportDraftService.class);
        var previews=mock(AiReportPreviewService.class);
        var registry=new AiReportAnalysisRegistry();
        var chart=new AiReportPlan.Chart("indicator","Secondary",List.of(),
                List.of(new AiReportPlan.Metric("102","sum")),null,null,null,null,"20");
        var plan=new AiReportPlan("Multi",List.of(chart));
        var proposal=new AiReportDraftService.Create("s","e","c","d","0","{\"dvType\":\"dashboard\"}",
                List.of(new AiReportDraftService.Appearance(Map.of(),Map.of(),Map.of())));
        var result=new Result("REPORT_SUGGESTION","",null,"19","Multi","scope","editor","draft",List.of(),null,plan);
        when(drafts.verify(proposal)).thenReturn(result);
        var query=new AiReportPreviewService.Request(proposal,0);
        var evidence=new AiReportPreviewService.Preview("Secondary","indicator",
                List.of(new AiReportPreviewService.Column("102","metric","sum",true)),List.of(List.of("4")),false);
        when(previews.preview(query)).thenReturn(evidence);
        when(reports.evidenceRevision("20")).thenReturn("revision");
        var server=new AiReportServer(access,mock(AiRuntimeManage.class),reports,drafts,previews,
                mock(AiReportHistoryService.class),registry,mock(AiReportCompareService.class));
        var input=new AiReportServer.AnalysisRequest(query,true);
        var ref=server.analysis(input);
        assertEquals("20",ref.datasetId());
        assertThrows(AiErrors.Failure.class,()->registry.claim(ref.key(),owner,"19"));
        assertEquals(evidence,registry.claim(ref.key(),owner,"20").evidence());
        when(reports.evidenceRevision("20")).thenReturn("revision","changed");
        assertThrows(AiErrors.Failure.class,()->server.analysis(input));
        assertThrows(AiErrors.Failure.class,()->server.analysis(new AiReportServer.AnalysisRequest(query,false)));
    }
}
