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
        var attr=new LinkedHashMap<String,Object>();
        for(String group:List.of("basicStyle","misc","label","centerContent","tooltip","tableTotal","tableHeader","tableCell","indicator","indicatorName","map"))attr.put(group,Map.of());
        var style=new LinkedHashMap<String,Object>();
        for(String group:List.of("text","legend","xAxis","yAxis","yAxisExt","misc"))style.put(group,Map.of());
        var senior=new LinkedHashMap<String,Object>();
        for(String group:List.of("functionCfg","assistLineCfg","threshold","scrollCfg","areaMapping","bubbleCfg"))senior.put(group,Map.of());
        senior.put("useGlobalAreaMapping",false);
        return new AiReportDraftService.Create("s","e","c","d","0","{\"dvType\":\"dashboard\"}",
                List.of(new AiReportDraftService.Appearance(attr,style,senior,"indicator","custom")));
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
    @Test void derivesBusinessMetricsFromAuthorizedFieldsAndCountsTextIdentifiers(){
        for(String valid:List.of("SUM([102])-SUM([101])", "SUM([102])/NULLIF(COUNT([103]),0)",
                "ROUND((SUM([102])-SUM([101]))/NULLIF(SUM([102]),0)*100,2)",
                "COUNT([103])+COUNT([101])", "COUNT(DISTINCT [103])",
                "SUM([102])/NULLIF(COUNT(DISTINCT [103]),0)", "SUM(CASE WHEN [101] >= 10 THEN [102] ELSE 0 END)",
                "SUM(CASE WHEN [101] > 0 THEN 1 ELSE 0 END)", "FLOOR(AVG([102]))", "SUM([102])/100", "SUM([102])/NULLIF(ROUND(SUM([101]),2),0.00)")){
            assertEquals(valid,AiReportValidator.validate(plan(valid),FIELDS).charts().getFirst().metrics().getFirst().calculation().expression());
        }
        for(String invalid:List.of("COUNT([999])","COUNT([104])","AVG([103])","COUNT(DISTINCT [104])",
                "SUM(DISTINCT [102])","SUM(CASE WHEN [999] > 0 THEN [101] ELSE 0 END)",
                "SUM(CASE WHEN [101] > 0 THEN [999] ELSE 0 END)", "SUM(CASE WHEN [103] = 1 THEN 1 ELSE 0 END)",
                "COUNT(DISTINCT [101]+[102])", "SUM(CASE WHEN [101] > 0 THEN 88 ELSE 0 END)",
                "COUNT(*)", "SUM([102])/COUNT([103])", "SUM([102])/0", "SUM([102])/0.00",
                "SUM([102])/NULLIF(COUNT([103]),1)", "SUM([102])/NULLIF(SUM([101]),0)+SUM([102])/SUM([101])",
                "SUM([102])/ROUND(NULLIF(SUM([101]),0),1)", "123")){
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(plan(invalid),FIELDS),invalid);
        }
    }
    @Test void assemblyUsesRealTextCountFieldAndNativeChartLocalExpression(){
        var text=field(103,false);text.setDeType(0);text.setDeExtractType(0);text.setType("VARCHAR");text.setGroupType("d");
        var expr="SUM([102])/NULLIF(COUNT([103]),0)";
        var seq=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(),plan(expr),19L,0L,List.of(field(102,false),text),seq::incrementAndGet);
        var generated=AiReportDraftService.generatedFields(request).getFirst();
        assertEquals(expr,generated.getOriginName());assertEquals(1001L,generated.getChartId());
        assertEquals("",generated.getSummary());assertTrue(generated.isAgg());
        text.setDesensitized(true);
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(),plan(expr),19L,0L,
                List.of(field(102,false),text),seq::incrementAndGet));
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
    @Test void checkpointReadVerifiesBothSidesOfAssemblyAndCannotSave() {
        var access = mock(AiAccess.class);
        when(access.capture()).thenReturn(new AiAccess.Identity(1L,2L,null,null,"family"));
        var conversations = mock(AiConversationManage.class);
        var restored = new Result("REPORT_SUGGESTION","",null,"19","销售","revision","editor","draft",
                List.of(),null,plan(EXPRESSION));
        when(conversations.checkRestoredPreview(eq("s"),eq("preview-test"),any())).thenReturn(restored);
        when(conversations.checkApplication(eq("s"),eq("preview-test"),any())).thenThrow(AiErrors.error("forbidden"));
        var metadata = mock(DatasetTableFieldManage.class);
        when(metadata.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,false),field(102,false)));
        var canvas = mock(DataVisualizationApi.class);
        var service = new AiReportDraftService(conversations,access,mock(AiRuntimeManage.class),metadata,
                mock(VisualizationResourceGuard.class),mock(ResourceAuthorizationService.class),
                mock(RootFolderCreatePermissionManage.class),canvas,mock(VisualizationLinkageApi.class),
                mock(ChartDataApi.class),mock(DatasetTableApi.class),new AiReportQueryAdmission());
        var preview = new AiReportDraftService.Create("s","preview-test","c","d","0",
                input().canvasStyleData(),input().appearances());
        var seq = new AtomicLong(1000);
        try (var identity = mockStatic(EnterpriseIdentityContext.class); var ids = mockStatic(IDUtils.class)) {
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(
                    new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
            ids.when(IDUtils::snowID).thenAnswer(invocation -> seq.incrementAndGet());
            assertEquals(1, service.prepare(preview,false).getCanvasViewInfo().size());
            verify(conversations,times(2)).checkRestoredPreview(eq("s"),eq("preview-test"),any());
            verify(conversations,never()).checkApplication(any(),any(),any());
            assertThrows(AiErrors.Failure.class, () -> service.create(preview));
            verifyNoInteractions(canvas);
        }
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
