package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.api.ai.conversation.AiConversationDtos.Result;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.api.dataset.DatasetTableApi;
import io.dataease.api.visualization.DataVisualizationApi;
import io.dataease.api.visualization.VisualizationLinkageApi;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.constant.AuthEnum;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dataset.manage.DatasetGroupManage;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.resource.RootFolderCreatePermissionManage;
import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.utils.IDUtils;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportMultiDatasetTest extends MessageSourceTestSupport {
    private static AiReportPlan.Chart chart(String dataset,String field){
        return new AiReportPlan.Chart("indicator","指标",List.of(),List.of(new AiReportPlan.Metric(field,"sum")),
                null,null,null,null,dataset);
    }
    private static AiReportPlan plan(AiReportPlan.Chart... charts){
        return new AiReportPlan("联合报表",List.of(charts),2,null,null);
    }
    private static final Map<String,Map<String,AiReportValidator.Field>> SCOPES=Map.of(
            "19",Map.of("101",new AiReportValidator.Field("101","实际",3,"q","")),
            "20",Map.of("102",new AiReportValidator.Field("102","目标",3,"q","")));
    private static DatasetTableFieldDTO field(long id,long dataset,boolean masked){
        var f=new DatasetTableFieldDTO();
        f.setId(id);f.setDatasetGroupId(dataset);f.setName("metric"+id);
        f.setOriginName("column"+id);f.setDataeaseName("column"+id);
        f.setDeType(3);f.setDeExtractType(3);f.setGroupType("q");f.setExtField(0);
        f.setType("DECIMAL");f.setChecked(true);f.setDesensitized(masked);return f;
    }
    private static Map<String, Object> groups(String... names) {
        var groups = new LinkedHashMap<String, Object>();
        for (var name : names) groups.put(name, Map.of());
        return groups;
    }
    private static AiReportDraftService.Appearance appearance(String type) {
        var attr = groups("basicStyle", "misc", "label", "centerContent", "tooltip", "tableTotal",
                "tableHeader", "tableCell", "indicator", "indicatorName", "map");
        var style = groups("text", "legend", "xAxis", "yAxis", "yAxisExt", "misc");
        var senior = groups("functionCfg", "assistLineCfg", "threshold", "scrollCfg", "areaMapping", "bubbleCfg");
        senior.put("useGlobalAreaMapping", false);
        return new AiReportDraftService.Appearance(attr, style, senior, type, "indicator".equals(type) ? "custom" : "antv");
    }
    private static AiReportDraftService.Create input(AiReportPlan plan) {
        return new AiReportDraftService.Create("s", "e", "c", "d", "0", "{\"dvType\":\"dashboard\"}",
                plan.charts().stream().map(chart -> appearance(chart.type())).toList());
    }
    @Test void selectedIdsAreStrictAndBounded(){
        assertEquals(List.of(19L,20L,21L,22L),AiReportCreateScene.selectedDatasets(19L,"datasets:20,21,22"));
        for(String bad:List.of("datasets:19","datasets:20,20","datasets:20,21,22,23","datasets:020","datasets:0","datasets:20;select","datasets:9999999999999999999"))
            assertThrows(AiErrors.Failure.class,()->AiReportCreateScene.selectedDatasets(19L,bad));
    }
    @Test void chartFieldsAreValidatedOnlyAgainstTheirOwnDataset(){
        var valid=plan(chart("19","101"),chart("20","102"));
        assertEquals(valid,AiReportValidator.validateScoped(valid,"19",SCOPES));
        for(var bad:List.of(plan(chart("19","102"),chart("20","102")),plan(chart("21","101")),
                plan(chart(null,"101")),plan(chart("20","101"))))
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validateScoped(bad,"19",SCOPES));
        var crossFormula=new AiReportPlan.Chart("indicator","比率",List.of(),List.of(
                new AiReportPlan.Metric(null,"formula",new AiReportPlan.Calculation("比率","SUM([101])/NULLIF(SUM([102]),0)"))),
                null,null,null,null,"19");
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validateScoped(plan(crossFormula),"19",SCOPES));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validateScoped(
                new AiReportPlan("联合",valid.charts(),2,List.of(new AiReportPlan.Selector("101","select")),null),"19",SCOPES));
    }
    @Test void nativeViewsKeepDatasetIdentityOrderAndMobileLayout(){
        var seq=new AtomicLong(1000);
        var reversed=plan(chart("20","102"),chart("19","101"));
        var report=AiReportDraftService.assembleScoped(input(reversed),reversed,19L,0L,
                Map.of(19L,List.of(field(101,19,false)),20L,List.of(field(102,20,false))),seq::incrementAndGet);
        assertEquals(2,report.getCanvasViewInfo().size());
        var views=new ArrayList<>(report.getCanvasViewInfo().values());
        assertEquals(List.of(20L,19L),views.stream().map(v->v.getTableId()).toList());
        assertEquals(List.of(102L,101L),views.stream().map(v->v.getYAxis().getFirst().getId()).toList());
        assertTrue(report.getMobileLayout());
        var ordered=plan(chart("19","101"),chart("20","102"));
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assembleScoped(input(ordered),
                ordered,19L,0L,
                Map.of(19L,List.of(field(101,19,false)),20L,List.of(field(102,20,true))),seq::incrementAndGet));
    }
    @Test void scopeRechecksEverySelectedDatasetBeforeContinuingConversation(){
        var repo=mock(CoreDatasetGroupRepository.class);
        for(long id:List.of(19L,20L)){
            var ds=new CoreDatasetGroup();ds.setId(id);ds.setNodeType("dataset");ds.setName("dataset"+id);
            when(repo.findById(id)).thenReturn(Optional.of(ds));
        }
        var fields=mock(DatasetTableFieldManage.class);
        when(fields.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,19,false)));
        when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false)));
        var guard=mock(VisualizationResourceGuard.class);
        var revisions=mock(DataPolicyRevision.class);
        var scope=List.of(19L,20L);
        var before=new DataPolicyRevision.Versions(1,1,1,Map.of(19L,0L,20L,0L));
        when(revisions.versions(scope)).thenReturn(before);
        var scene=new AiReportCreateScene(repo,mock(DatasetGroupManage.class),fields,guard,
                mock(ResourceAuthorizationService.class),revisions,mock(ChartViewManege.class));
        try(var identity=mockStatic(EnterpriseIdentityContext.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(
                    new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
            var context=scene.resolve("19","datasets:20");
            scene.authorize(context);
            verify(guard,atLeastOnce()).dataset(20L,AuthEnum.USER);
            when(revisions.versions(scope)).thenReturn(new DataPolicyRevision.Versions(2,1,2,Map.of(19L,0L,20L,1L)));
            assertThrows(AiErrors.Failure.class,()->scene.authorize(context));
            when(revisions.versions(scope)).thenReturn(before);
            doThrow(AiErrors.error("forbidden")).when(guard).dataset(20L,AuthEnum.USER);
            assertThrows(AiErrors.Failure.class,()->scene.authorize(context));
        }
    }
    @Test void createCannotWriteCanvasWhenSecondaryDatasetIsDenied() throws Exception {
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(new AiAccess.Identity(1L,2L,null,null,"family"));
        var conversations=mock(AiConversationManage.class);
        var proposal=plan(chart("19","101"),chart("20","102"));
        when(conversations.checkApplication(eq("s"),eq("e"),any())).thenReturn(new Result(
                "REPORT_SUGGESTION","",null,"19","联合","revision","editor","draft",List.of(),null,
                proposal));
        var fields=mock(DatasetTableFieldManage.class);
        when(fields.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,19,false)));
        when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false)));
        var guard=mock(VisualizationResourceGuard.class);
        var canvas=mock(DataVisualizationApi.class);when(canvas.saveCanvas(any())).thenReturn("700");
        var service=new AiReportDraftService(conversations,access,mock(AiRuntimeManage.class),fields,guard,
                mock(ResourceAuthorizationService.class),mock(RootFolderCreatePermissionManage.class),canvas,
                mock(VisualizationLinkageApi.class),mock(ChartDataApi.class),mock(DatasetTableApi.class),new AiReportQueryAdmission());
        var seq=new AtomicLong(1000);
        try(var identity=mockStatic(EnterpriseIdentityContext.class);var ids=mockStatic(IDUtils.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(
                    new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
            ids.when(IDUtils::snowID).thenAnswer(i->seq.incrementAndGet());
            doThrow(AiErrors.error("forbidden")).when(guard).dataset(20L,AuthEnum.USER);
            assertEquals("forbidden",assertThrows(AiErrors.Failure.class,()->service.create(input(proposal))).safeCode());
            verifyNoInteractions(canvas);
            doNothing().when(guard).dataset(20L,AuthEnum.USER);
            assertEquals("700",service.create(input(proposal)));
            verify(canvas).saveCanvas(argThat(r->r.getCanvasViewInfo().values().stream().map(v->v.getTableId()).toList().equals(List.of(19L,20L))));
        }
    }
    private static AiReportPlan mappedPlan(){
        var source=new AiReportPlan.Chart("bar","实际区域",List.of("103"),List.of(new AiReportPlan.Metric("101","sum")),
                null,null,null,null,"19");
        return new AiReportPlan("跨数据集筛选",List.of(source,chart("20","102")),2,
                List.of(new AiReportPlan.Selector("103","select",0,List.of(
                        new AiReportPlan.SelectorBinding(0,"103"),new AiReportPlan.SelectorBinding(1,"104")))),
                List.of(new AiReportPlan.Linkage(0,1,"103","104")));
    }
    private static DatasetTableFieldDTO region(long id,long dataset,boolean masked){
        var f=field(id,dataset,masked);
        f.setDeType(0);f.setDeExtractType(0);f.setType("VARCHAR");f.setGroupType("d");
        return f;
    }
    private static Map<Long,List<DatasetTableFieldDTO>> mappedFields(){
        return Map.of(19L,List.of(field(101,19,false),region(103,19,false)),
                20L,List.of(field(102,20,false),region(104,20,false)));
    }
    @Test void explicitCrossDatasetBindingsUseNativeChartAndFieldIds() throws Exception {
        var seq=new AtomicLong(1000);
        var plan=mappedPlan();
        var request=AiReportDraftService.assembleScoped(input(plan),plan,19L,0L,mappedFields(),seq::incrementAndGet);
        var nodes=new com.fasterxml.jackson.databind.ObjectMapper().readTree(request.getComponentData());
        var selector=nodes.get(0).path("propValue").get(0);
        assertEquals("19",selector.path("dataset").path("id").asText());
        assertEquals("103",selector.path("checkedFieldsMap").path("1001").asText());
        assertEquals("104",selector.path("checkedFieldsMap").path("1002").asText());
        assertFalse(selector.path("checkedFieldsMap").has("1003"));
        var linkage=AiReportLinkageAssembler.build(plan.linkages(),request.getCanvasViewInfo()).getFirst();
        assertEquals(1001L,linkage.getSourceViewId());
        var target=linkage.getLinkageInfo().getFirst();
        assertEquals(1002L,target.getTargetViewId());assertEquals(20L,target.getTableId());
        assertEquals(103L,target.getLinkageFields().getFirst().getSourceField());
        assertEquals(104L,target.getLinkageFields().getFirst().getTargetField());
    }
    @Test void mappingRejectsHiddenWrongDatasetIncompatibleAndMissingSourceBindings(){
        var seq=new AtomicLong(1000);
        var plan=mappedPlan();
        for(var fresh:List.of(
                Map.of(19L,List.of(field(101,19,false),region(103,19,false)),20L,List.of(field(102,20,false),region(104,20,true))),
                Map.of(19L,List.of(field(101,19,false),region(103,19,false)),20L,List.of(field(102,20,false),field(104,20,false))),
                Map.of(19L,List.of(field(101,19,false),region(103,19,false),region(104,19,false)),20L,List.of(field(102,20,false)))))
            assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assembleScoped(input(plan),plan,19L,0L,fresh,seq::incrementAndGet));
        for(var bindings:List.of(List.of(new AiReportPlan.SelectorBinding(1,"104")),
                List.of(new AiReportPlan.SelectorBinding(0,"103"),new AiReportPlan.SelectorBinding(1,"103")),
                List.of(new AiReportPlan.SelectorBinding(0,"103"),new AiReportPlan.SelectorBinding(2,"104")),
                List.of(new AiReportPlan.SelectorBinding(0,"103"),new AiReportPlan.SelectorBinding(0,"103")))){
            var bad=new AiReportPlan(plan.name(),plan.charts(),2,List.of(new AiReportPlan.Selector("103","select",0,bindings)),null);
            assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assembleScoped(input(bad),bad,19L,0L,mappedFields(),seq::incrementAndGet));
        }
        var bad=new AiReportPlan(plan.name(),plan.charts(),2,null,List.of(new AiReportPlan.Linkage(0,1,"103","103")));
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assembleScoped(input(bad),bad,19L,0L,mappedFields(),seq::incrementAndGet));
    }
    @Test void mappedPlanRequiresExplicitConfirmationBeforeAnyWrite() throws Exception {
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(new AiAccess.Identity(1L,2L,null,null,"family"));
        var conversations=mock(AiConversationManage.class);
        when(conversations.checkApplication(eq("s"),eq("e"),any())).thenReturn(new Result(
                "REPORT_SUGGESTION","",null,"19","联合","revision","editor","draft",List.of(),null,mappedPlan()));
        var fields=mock(DatasetTableFieldManage.class);
        mappedFields().forEach((id,list)->when(fields.listFieldsWithPermissions(id)).thenReturn(list));
        var canvas=mock(DataVisualizationApi.class);when(canvas.saveCanvas(any())).thenReturn("700");
        var links=mock(VisualizationLinkageApi.class);
        var service=new AiReportDraftService(conversations,access,mock(AiRuntimeManage.class),fields,mock(VisualizationResourceGuard.class),
                mock(ResourceAuthorizationService.class),mock(RootFolderCreatePermissionManage.class),canvas,
                links,mock(ChartDataApi.class),mock(DatasetTableApi.class),new AiReportQueryAdmission());
        var base=input(mappedPlan());
        assertEquals("invalid",assertThrows(AiErrors.Failure.class,()->service.create(base)).safeCode());
        verifyNoInteractions(canvas,links);
        var confirmed=new AiReportDraftService.Create(base.sessionId(),base.executionId(),base.contextVersion(),base.draftVersion(),
                base.pid(),base.canvasStyleData(),base.appearances(),"dashboard",true);
        var seq=new AtomicLong(1000);
        try(var identity=mockStatic(EnterpriseIdentityContext.class);var ids=mockStatic(IDUtils.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(
                    new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
            ids.when(IDUtils::snowID).thenAnswer(i->seq.incrementAndGet());
            assertEquals("700",service.create(confirmed));
            var order=inOrder(canvas,links);
            order.verify(canvas).saveCanvas(any());
            order.verify(links).saveLinkage(argThat(r->r.getDvId()==700L&&r.getLinkageInfo().getFirst().getLinkageFields().getFirst().getTargetField()==104L));
        }
    }
}
