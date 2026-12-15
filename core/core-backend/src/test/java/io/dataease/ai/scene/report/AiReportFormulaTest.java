package io.dataease.ai.scene.report;

import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiConversationDtos.Result;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.api.chart.request.ChartCalcFieldValidateRequest;
import io.dataease.api.dataset.DatasetTableApi;
import io.dataease.api.visualization.DataVisualizationApi;
import io.dataease.api.visualization.VisualizationLinkageApi;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.resource.RootFolderCreatePermissionManage;
import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.utils.IDUtils;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportFormulaTest extends MessageSourceTestSupport {
    private static final String EXPRESSION="ROUND(SUM([101])/NULLIF(SUM([102]),0)*100,2)";
    private static final Map<String,AiReportValidator.Field> FIELDS=Map.of(
            "101",new AiReportValidator.Field("101","利润",3,"q",""),
            "102",new AiReportValidator.Field("102","销售额",3,"q",""),
            "103",new AiReportValidator.Field("103","文本",0,"d",""),
            "104",new AiReportValidator.Field("104","其他公式",3,"q","",true));
    private static AiReportPlan plan(String expression){
        return new AiReportPlan("利润率",List.of(new AiReportPlan.Chart("indicator","利润率",List.of(),List.of(
                new AiReportPlan.Metric(null,"formula",new AiReportPlan.Calculation("利润率",expression))))));
    }
    private static AiReportDraftService.Create input(){
        return new AiReportDraftService.Create("s","e","c","d","0","{\"dvType\":\"dashboard\"}",
                List.of(new AiReportDraftService.Appearance(Map.of(),Map.of(),Map.of())));
    }
    private static DatasetTableFieldDTO field(long id,boolean masked){
        var f=new DatasetTableFieldDTO();f.setId(id);f.setDatasetGroupId(19L);f.setName("metric"+id);
        f.setOriginName("column"+id);f.setDataeaseName("column"+id);f.setGroupType("q");
        f.setType("DECIMAL");f.setExtField(0);f.setDeType(3);f.setDeExtractType(3);
        f.setChecked(true);f.setDesensitized(masked);
        return f;
    }
    @Test void aggregateFormulaRequiresExplicitAuthorizedNumericAggregateLeaves(){
        assertEquals(EXPRESSION,AiReportValidator.validate(plan(EXPRESSION.toLowerCase(Locale.ROOT)),FIELDS)
                .charts().getFirst().metrics().getFirst().calculation().expression());
        for(String bad:List.of("SUM([999])","SUM([103])","SUM([104])","[101]+SUM([102])",
                "SUM(SUM([101]))","SUM([101]+[102])","SUM([101]) OVER ()","SLEEP(1)+SUM([101])",
                "SUM([101]);SELECT 1","SUM([101])/*x*/","SUM([101])--2",
                "SUM([101])+1 2","SUM([101])+A BS(1)","'secret'+SUM([101])","SUM([101]) + COUNT([999])")){
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(plan(bad),FIELDS),bad);
        }
    }
    @Test void assemblyUsesFreshChartLocalIdentityAndNoOuterSum(){
        var seq=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(),plan(EXPRESSION),19L,0L,
                List.of(field(101,false),field(102,false)),seq::incrementAndGet);
        var view=request.getCanvasViewInfo().get(1001L);
        var generated=AiReportDraftService.generatedFields(request);
        assertEquals(1,generated.size());
        var axis=generated.getFirst();
        assertEquals(1002L,axis.getId());assertEquals(1001L,axis.getChartId());
        assertEquals(19L,axis.getDatasetGroupId());assertEquals(EXPRESSION,axis.getOriginName());
        assertEquals("",axis.getSummary());assertTrue(axis.isAgg());assertEquals(2,axis.getExtField());
        assertSame(axis,view.getYAxis().getFirst());
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(),plan(EXPRESSION),19L,0L,
                List.of(field(101,false),field(102,true)),seq::incrementAndGet));
    }
    @Test void savingChecksNativeSqlBeforeCreatingCanvasAndChartField() throws Exception {
        var access=mock(AiAccess.class);
        var owner=new AiAccess.Identity(1L,2L,null,null,"family");
        when(access.capture()).thenReturn(owner);
        var conversations=mock(AiConversationManage.class);
        when(conversations.checkApplication(eq("s"),eq("e"),any())).thenReturn(new Result(
                "REPORT_SUGGESTION","",null,"19","销售","revision","editor","draft",List.of(),null,plan(EXPRESSION)));
        var metadata=mock(DatasetTableFieldManage.class);
        when(metadata.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,false),field(102,false)));
        var canvas=mock(DataVisualizationApi.class);when(canvas.saveCanvas(any())).thenReturn("700");
        var charts=mock(ChartDataApi.class);var fields=mock(DatasetTableApi.class);
        var service=new AiReportDraftService(conversations,access,mock(AiRuntimeManage.class),metadata,
                mock(VisualizationResourceGuard.class),mock(ResourceAuthorizationService.class),
                mock(RootFolderCreatePermissionManage.class),canvas,mock(VisualizationLinkageApi.class),
                charts,fields,new AiReportQueryAdmission());
        var seq=new AtomicLong(1000);
        try(var identity=mockStatic(EnterpriseIdentityContext.class);var ids=mockStatic(IDUtils.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(
                    new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
            ids.when(IDUtils::snowID).thenAnswer(invocation->seq.incrementAndGet());
            doThrow(new IllegalArgumentException("provider rejected expression")).when(charts).validateCalcField(any());
            assertThrows(AiErrors.Failure.class,()->service.create(input()));
            verifyNoInteractions(canvas,fields);
            doNothing().when(charts).validateCalcField(any());
            clearInvocations(charts);
            assertEquals("700",service.create(input()));
            var order=inOrder(charts,canvas,fields);
            order.verify(charts).validateCalcField(argThat(v->v.getDatasetId()==19L&&EXPRESSION.equals(DatasetUtils.getDecode(v.getOriginName()))));
            order.verify(canvas).saveCanvas(any(DataVisualizationBaseRequest.class));
            order.verify(fields).save(argThat(f->f.getChartId()!=null&&EXPRESSION.equals(f.getOriginName())));
            clearInvocations(canvas,fields,charts);
            service.validateCalculation(new AiReportPreviewService.Request(input(),0));
            verify(charts).validateCalcField(any(ChartCalcFieldValidateRequest.class));
            verifyNoInteractions(canvas,fields);
        }
    }
    @Test void previewUsesNativeExpressionTransportForSavedCalculatedField() throws Exception {
        var charts=mock(ChartDataApi.class);
        var service=new AiReportPreviewService(mock(AiReportDraftService.class),charts,null,null,null);
        var view=new ChartViewDTO();
        view.setTitle("Metric");view.setType("indicator");view.setXAxis(List.of());
        var axis=AiReportDraftService.calculatedAxis(new AiReportPlan.Calculation("Metric",EXPRESSION),1002L,1001L,19L);
        view.setYAxis(List.of(axis));
        when(charts.getData(any())).thenAnswer(invocation->{
            var actual=(ChartViewDTO)invocation.getArgument(0);
            var metric=actual.getYAxis().getFirst();
            assertEquals(EXPRESSION,DatasetUtils.getDecode(metric.getOriginName()));
            actual.setData(Map.of("fields",List.of(metric),"tableRow",List.of(Map.of(metric.getDataeaseName(),"10.5"))));
            return actual;
        });
        assertEquals(List.of(List.of("10.5")),service.query(view).rows());
    }
}
