package io.dataease.ai.scene.report;

import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.visualization.DataVisualizationApi;
import io.dataease.api.visualization.VisualizationLinkageApi;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.resource.RootFolderCreatePermissionManage;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportEditorBoundaryTest extends MessageSourceTestSupport {
    @Test void editorCheckRejectsForeignChartForeignOrganizationAndNonDashboard() {
        var access=mock(AiAccess.class);
        var owner=new AiAccess.Identity(1L,2L,null,null,"family");
        when(access.capture()).thenReturn(owner);
        var runtime=mock(AiRuntimeManage.class);
        var guard=mock(VisualizationResourceGuard.class);
        var visualization=mock(DataVisualizationApi.class);
        var linkages=mock(VisualizationLinkageApi.class);
        var drafts=new AiReportDraftService(mock(AiConversationManage.class),access,runtime,
                mock(DatasetTableFieldManage.class),guard,mock(ResourceAuthorizationService.class),
                mock(RootFolderCreatePermissionManage.class),visualization,linkages,mock(io.dataease.api.chart.ChartDataApi.class),mock(io.dataease.api.dataset.DatasetTableApi.class),new AiReportQueryAdmission());
        var canvas=new DataVisualizationInfo();
        canvas.setId(100L);canvas.setType("dashboard");canvas.setNodeType("leaf");canvas.setOrgId(2L);
        when(guard.canvas(100L,AuthEnum.MANAGE)).thenReturn(canvas);
        when(guard.editableChart(101L)).thenReturn(new VisualizationResourceGuard.ChartIdentity(100L,19L));
        when(guard.editableChart(102L)).thenReturn(new VisualizationResourceGuard.ChartIdentity(999L,19L));
        try(var identity=mockStatic(EnterpriseIdentityContext.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(
                    new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
            assertDoesNotThrow(()->drafts.checkEditorChart("100","101"));
            assertThrows(AiErrors.Failure.class,()->drafts.checkEditorChart("100","102"));
            canvas.setOrgId(3L);
            assertThrows(AiErrors.Failure.class,()->drafts.checkEditorChart("100","101"));
            canvas.setOrgId(2L);canvas.setType("dataV");
            assertThrows(AiErrors.Failure.class,()->drafts.checkEditorChart("100","101"));
            canvas.setType("dashboard");canvas.setNodeType("folder");
            assertThrows(AiErrors.Failure.class,()->drafts.checkEditorChart("100","101"));
        }
        verifyNoInteractions(visualization,linkages);
    }
}
