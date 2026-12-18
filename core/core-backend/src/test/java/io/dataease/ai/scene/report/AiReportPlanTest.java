package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.ai.support.AiErrors;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class AiReportPlanTest extends MessageSourceTestSupport {
    private static final String SALES="1328420982603517952";
    private static final String REGION="1328420982603517953";
    private static final Long DATASET=19L;
    private static final Map<String,AiReportValidator.Field> FIELDS=Map.of(
        SALES,new AiReportValidator.Field(SALES,"销售额",3,"q",""),
        REGION,new AiReportValidator.Field(REGION,"区域",0,"d",""));

    private static AiReportPlan plan() {
        return new AiReportPlan("销售分析",List.of(
            new AiReportPlan.Chart("indicator","销售总额",List.of(),List.of(new AiReportPlan.Metric(SALES,"sum"))),
            new AiReportPlan.Chart("bar","区域销售",List.of(REGION),List.of(new AiReportPlan.Metric(SALES,"sum"))),
            new AiReportPlan.Chart("table-info","销售明细",List.of(REGION,SALES),List.of())));
    }
    private static DatasetTableFieldDTO field(String id,int type,boolean masked,Long dataset) {
        var f=new DatasetTableFieldDTO();
        f.setId(Long.valueOf(id));f.setName(id);f.setOriginName("canonical_"+id);
        f.setDataeaseName("alias_"+id);f.setDatasetGroupId(dataset);
        f.setDeType(type);f.setExtField(0);f.setChecked(true);f.setDesensitized(masked);
        f.setGroupType(type==0?"d":"q");
        return f;
    }
    private static AiReportDraftService.Create input(int count) {
        return new AiReportDraftService.Create("s","e","c","d","0","{\"dvType\":\"dashboard\"}",
            Collections.nCopies(count,new AiReportDraftService.Appearance(Map.of(),Map.of(),Map.of())));
    }
    @Test void acceptsBoundedNativeChartPlanAndExactStringIds() throws Exception {
        var candidate=plan();
        assertEquals(candidate,AiReportValidator.parse(new ObjectMapper().writeValueAsString(candidate),FIELDS));
    }
    @Test void validatesDesignAndAssemblesEditableLayout() throws Exception {
        var original=plan();
        var design=new AiReportPlan.Design("dark",List.of("#4488FF"),
                List.of(new AiReportPlan.Position(0,0,72,8,false),
                        new AiReportPlan.Position(0,8,36,40,false),
                        new AiReportPlan.Position(36,8,36,40,false)),
                List.of("数据地图未匹配"));
        var candidate=new AiReportPlan(original.name(),original.charts(),2,null,null,design);
        var validated=AiReportValidator.parse(new ObjectMapper().writeValueAsString(candidate),FIELDS);
        assertEquals(design,validated.design());
        var sequence=new AtomicLong(1000);
        var draft=AiReportDraftService.assemble(input(3),validated,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET)),sequence::incrementAndGet);
        var charts=new ObjectMapper().readTree(draft.getComponentData());
        assertEquals(72,charts.get(0).path("sizeX").asInt());
        assertEquals(9,charts.get(1).path("y").asInt());
        assertEquals(37,charts.get(2).path("x").asInt());
        assertEquals("rgba(17,29,48,1)",charts.get(0).path("commonBackground").path("backgroundColor").asText());
        var unsupported=new AiReportPlan("无授权字段",List.of(new AiReportPlan.Chart("area","图",List.of("9000"),
                List.of(new AiReportPlan.Metric(SALES,"sum")))),2,null,null,
                new AiReportPlan.Design("dark",null,null,null));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(unsupported,FIELDS));
    }
    @Test void nativeHeadingAndScreenLayersKeepEditableViewsAndMobileOrder() throws Exception {
        var positions=List.of(new AiReportPlan.Position(0,0,72,8,false),
                new AiReportPlan.Position(0,8,36,40,false),new AiReportPlan.Position(36,8,36,40,false));
        var skin=new AiReportPlan.Skin("#010203","#0d2139","#ffffff",20,"PingFang",
                "center",true,8,"board",true,List.of(List.of(1,2)));
        var design=new AiReportPlan.Design("dark",List.of("#4488FF"),positions,List.of(),skin);
        var candidate=new AiReportPlan("R&D",plan().charts(),2,null,null,design);
        var fields=List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET));
        var json=new ObjectMapper();
        for(String type:List.of("dataV","dashboard")){
            var sequence=new AtomicLong(1000);
            var appearance=new AiReportDraftService.Appearance(Map.of(),Map.of("text",Map.of()),Map.of());
            var input=new AiReportDraftService.Create("s","e","c","d","0","{\"dvType\":\""+type+"\"}",
                    Collections.nCopies(3,appearance),type);
            var draft=AiReportDraftService.assemble(input,candidate,DATASET,0L,fields,sequence::incrementAndGet);
            assertEquals("#010203",json.readTree(draft.getCanvasStyleData()).path("backgroundColor").asText());
            assertEquals(3,draft.getCanvasViewInfo().size());
            var title=json.valueToTree(draft.getCanvasViewInfo().get(1001L).getCustomStyle()).path("text");
            assertEquals("center",title.path("hPosition").asText());
            assertEquals(20,title.path("fontSize").asInt());
            var layers=json.readTree(draft.getComponentData());
            assertEquals("ScrollText",layers.get(0).path("component").asText());
            assertEquals("R&amp;D",layers.get(0).path("propValue").asText());
            assertTrue(layers.get(1).path("commonBackground").path("backgroundImageEnable").asBoolean());
            if("dataV".equals(type)){
                assertEquals(3,layers.size());
                var group=layers.get(2);
                assertEquals("Group",group.path("component").asText());
                assertEquals(2,group.path("propValue").size());
                for(var child:group.path("propValue")){
                    assertEquals("Group-"+group.path("id").asText(),child.path("canvasId").asText());
                    assertTrue(draft.getCanvasViewInfo().containsKey(child.path("id").asLong()));
                    assertFalse(child.path("isLock").asBoolean());
                    assertTrue(child.path("groupStyle").path("width").asDouble()>0);
                }
            }else{
                assertEquals(4,layers.size());
                assertEquals(5,layers.get(1).path("my").asInt());
                assertEquals(4,layers.get(1).path("y").asInt());
                assertEquals("UserView",layers.get(2).path("component").asText());
            }
        }
    }

    @Test void usesNativeDonutComponentAndRejectsFabricatedTypesOrAppearances() throws Exception {
        var pie=new AiReportPlan.Chart("pie","占比",List.of(REGION),List.of(new AiReportPlan.Metric(SALES,"sum")));
        var design=new AiReportPlan.Design("light",List.of("#4488FF"),List.of(new AiReportPlan.Position(0,0,72,48,true)),List.of());
        var plan=new AiReportPlan("占比",List.of(pie),2,null,null,design);
        var seq=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET)),seq::incrementAndGet);
        var component=new ObjectMapper().readTree(request.getComponentData()).get(0);
        var view=request.getCanvasViewInfo().get(1001L);
        assertEquals("UserView",component.path("component").asText());
        assertEquals("pie-donut",component.path("innerType").asText());
        assertEquals("pie-donut",component.path("icon").asText());
        assertEquals("pie-donut",view.getType());assertEquals("antv",view.getRender());
        assertFalse(component.path("isLock").asBoolean());assertFalse(view.getIsPlugin());
        var invented=new AiReportPlan.Chart("fake-gauge","错误",List.of(REGION),List.of(new AiReportPlan.Metric(SALES,"sum")));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("错误",List.of(invented)),FIELDS));
        assertThrows(IllegalArgumentException.class,()->AiReportNativeComponents.requireAppearance(plan,input(1).appearances()));
        var attr=new LinkedHashMap<String,Object>();
        for(String group:List.of("basicStyle","misc","label","centerContent","tooltip","tableTotal","tableHeader","tableCell","indicator","indicatorName","map"))attr.put(group,Map.of());
        attr.put("basicStyle",Map.of("innerRadius",60,"colors",design.palette()));
        var style=new LinkedHashMap<String,Object>();
        for(String group:List.of("text","legend","xAxis","yAxis","yAxisExt","misc"))style.put(group,Map.of());
        var senior=new LinkedHashMap<String,Object>();
        for(String group:List.of("functionCfg","assistLineCfg","threshold","scrollCfg","areaMapping","bubbleCfg"))senior.put(group,Map.of());
        senior.put("useGlobalAreaMapping",false);
        AiReportNativeComponents.requireAppearance(plan,List.of(new AiReportDraftService.Appearance(attr,style,senior,"pie-donut","antv")));
        assertThrows(IllegalArgumentException.class,()->AiReportNativeComponents.requireAppearance(plan,List.of(new AiReportDraftService.Appearance(attr,style,senior,"pie","antv"))));
        attr.put("inventedConfig",Map.of());
        assertThrows(IllegalArgumentException.class,()->AiReportNativeComponents.requireAppearance(plan,List.of(new AiReportDraftService.Appearance(attr,style,senior,"pie-donut","antv"))));
    }
    @Test void unmatchedReferenceRequiresConfirmationBeforeAnyWrite() {
        var design=new AiReportPlan.Design("light",null,null,List.of("无法映射的地图"));
        var candidate=new AiReportPlan("销售",plan().charts(),2,null,null,design);
        assertThrows(AiErrors.Failure.class,()->AiReportDraftService.requireUnmatchedConfirmation(input(3),candidate));
        var base=input(3);
        var confirmed=new AiReportDraftService.Create(base.sessionId(),base.executionId(),base.contextVersion(),base.draftVersion(),
                base.pid(),base.canvasStyleData(),base.appearances(),base.canvasType(),null,true);
        assertDoesNotThrow(()->AiReportDraftService.requireUnmatchedConfirmation(confirmed,candidate));
    }
    @Test void rejectsUnknownPropertiesSqlAndForeignField() throws Exception {
        var json=new ObjectMapper().writeValueAsString(plan());
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.parse(json.replaceFirst("\\{","{\"sql\":\"SELECT 1\","),FIELDS));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.parse(json.replace(SALES,"9000"),FIELDS));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.parse(json+"{}",FIELDS));
    }
    @Test void rejectsAggregationAndChartShapeMismatch() {
        var invalid=new AiReportPlan("错误",List.of(new AiReportPlan.Chart("indicator","汇总",List.of(),List.of(new AiReportPlan.Metric(REGION,"sum")))));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(invalid,FIELDS));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(
                new AiReportPlan("bad",List.of(new AiReportPlan.Chart("pie","pie",List.of(),List.of(new AiReportPlan.Metric(SALES,"sum"))))),FIELDS));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(
                new AiReportPlan("bad",Collections.nCopies(25,plan().charts().getFirst())),FIELDS));
    }
    @Test void serverAssemblesFreshNativeUnpublishedResource() throws Exception {
        var sequence=new AtomicLong(1328420982603518000L);
        var request=AiReportDraftService.assemble(input(3),plan(),DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET)),sequence::incrementAndGet);
        assertNull(request.getId());assertEquals("dashboard",request.getType());
        assertEquals("leaf",request.getNodeType());assertEquals(3,request.getCanvasViewInfo().size());
        assertNull(request.getAppData());assertTrue(request.getMobileLayout());
        var components=new ObjectMapper().readTree(request.getComponentData());
        assertEquals(3,components.size());assertEquals("uniform",components.get(0).path("commonBackground").path("innerPadding").path("mode").asText());
        for(var component:components) {
            assertTrue(component.path("style").path("rotate").isNumber());
            assertEquals(0,component.path("style").path("rotate").asInt());
            assertTrue(component.path("mStyle").path("rotate").isNumber());
            assertEquals(0,component.path("mStyle").path("rotate").asInt());
            assertEquals(1,component.path("style").path("opacity").asInt());
            var id=Long.valueOf(component.path("id").asText());
            var view=request.getCanvasViewInfo().get(id);
            assertEquals(DATASET,view.getTableId());
            assertNull(view.getSceneId());assertFalse(view.getIsPlugin());
            assertEquals("dataset",view.getDataFrom());
        }
        var indicator=request.getCanvasViewInfo().get(1328420982603518001L);
        assertEquals("custom",indicator.getRender());
        assertEquals("sum",indicator.getYAxis().getFirst().getSummary());
        assertEquals("canonical_"+SALES,indicator.getYAxis().getFirst().getOriginName());
    }
    @Test void rejectsMaskedRemovedAndOtherDatasetFieldsAtApplication() {
        for (var unavailable:List.of(field(SALES,3,true,DATASET),field(SALES,3,false,20L))) {
            assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(3),plan(),DATASET,0L,
                List.of(unavailable,field(REGION,0,false,DATASET)),()->1L));
        }
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(3),plan(),DATASET,0L,
                List.of(field(REGION,0,false,DATASET)),()->1L));
    }
    @Test void rejectsAppearanceCountAndGeneratedIdCollision() {
        var fields=List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET));
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(1),plan(),DATASET,0L,fields,()->1L));
        assertThrows(IllegalStateException.class,()->AiReportDraftService.assemble(input(3),plan(),DATASET,0L,fields,()->1L));
    }
    @Test void validatesFiltersDateGranularityAndSort() throws Exception {
        var fields=new HashMap<>(FIELDS);
        fields.put("20",new AiReportValidator.Field("20","日期",1,"d",""));
        var chart=new AiReportPlan.Chart("line","月度销售",List.of("20"),List.of(new AiReportPlan.Metric(SALES,"sum")),
                "month","metric-desc",List.of(new AiReportPlan.Filter(REGION,"eq","华东"),
                new AiReportPlan.Filter("20","ge","2026-01-01")));
        var plan=new AiReportPlan("销售",List.of(chart));
        assertEquals(plan,AiReportValidator.validate(plan,fields));
        var seq=new AtomicLong(1000);
        var draft=AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET),field("20",1,false,DATASET)),seq::incrementAndGet);
        var view=draft.getCanvasViewInfo().values().iterator().next();
        assertEquals("y_M",view.getXAxis().getFirst().getDateStyle());
        assertEquals("desc",view.getYAxis().getFirst().getSort());
        assertNotNull(view.getYAxis().getFirst().getCompareCalc());
        assertEquals(2,view.getCustomFilter().getItems().size());
        for(var filter:List.of(new AiReportPlan.Filter(REGION,"eq","bad'quote"),
                new AiReportPlan.Filter("20","eq","2026-02-30"),
                new AiReportPlan.Filter("999","eq","1"))) {
            var invalid=new AiReportPlan.Chart("line","月度销售",List.of("20"),chart.metrics(),"month",null,List.of(filter));
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("销售",List.of(invalid)),fields));
        }
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,true,DATASET),field("20",1,false,DATASET)),seq::incrementAndGet));
    }
    @Test void nativeSelectorsAndDrillUseOnlyAuthorizedFieldsAndGeneratedChartIds() throws Exception {
        var fields=List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET),
                field("20",1,false,DATASET),field("21",0,false,DATASET));
        var charts=List.of(
                new AiReportPlan.Chart("bar","销售",List.of(REGION),List.of(new AiReportPlan.Metric(SALES,"sum")),
                        null,null,null,List.of("21")),
                new AiReportPlan.Chart("indicator","合计",List.of(),List.of(new AiReportPlan.Metric(SALES,"sum"))));
        var plan=new AiReportPlan("销售",charts,3,List.of(new AiReportPlan.Selector(REGION,"select"),new AiReportPlan.Selector("20","date")));
        var sequence=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(2),plan,DATASET,0L,fields,sequence::incrementAndGet);
        assertEquals(3,request.getCanvasViewInfo().size());
        var nodes=new ObjectMapper().readTree(request.getComponentData());
        assertEquals("VQuery",nodes.get(0).path("component").asText());
        assertTrue(nodes.get(0).path("style").path("rotate").isNumber());
        assertTrue(nodes.get(0).path("mStyle").path("rotate").isNumber());
        assertEquals("1003",nodes.get(0).path("id").asText());
        assertEquals(7,nodes.get(1).path("y").asInt());
        assertEquals(24,nodes.get(1).path("sizeX").asInt());
        assertEquals(25,nodes.get(2).path("x").asInt());
        assertEquals(List.of(Long.valueOf(REGION),21L),request.getCanvasViewInfo().get(1001L).getDrillFields().stream().map(f->f.getId()).toList());
        var selector=nodes.get(0).path("propValue").get(0);
        assertEquals(REGION,selector.path("checkedFieldsMap").path("1001").asText());
        assertEquals(REGION,selector.path("checkedFieldsMap").path("1002").asText());
        assertFalse(selector.path("checkedFieldsMap").has("1003"));
        assertEquals("7",nodes.get(0).path("propValue").get(1).path("displayType").asText());
        assertEquals("daterange",nodes.get(0).path("propValue").get(1).path("timeGranularityMultiple").asText());
        assertEquals(Set.of(1001L,1002L),io.dataease.visualization.utils.VisualizationUtils.activeChartIds(request.getComponentData()));
        assertEquals(Set.of(1001L,1002L,1003L),io.dataease.visualization.utils.VisualizationUtils.canvasViewIds(request.getComponentData()));
        assertNull(request.getCanvasViewInfo().get(1003L).getTableId());
        var remapped=new ObjectMapper().readTree(io.dataease.visualization.utils.VisualizationUtils.remapCanvasViewIds(
                request.getComponentData(),Map.of(1001L,2001L,1002L,2002L,1003L,2003L)));
        assertEquals(REGION,remapped.get(0).path("propValue").get(0).path("checkedFieldsMap").path("2001").asText());
    }
    @Test void rejectsUnauthorizedSelectorDrillAndInvalidLayout() {
        var chart=new AiReportPlan.Chart("bar","销售",List.of(REGION),List.of(new AiReportPlan.Metric(SALES,"sum")));
        for(var selectors:List.of(
                List.of(new AiReportPlan.Selector("999","select")),
                List.of(new AiReportPlan.Selector(REGION,"date")),
                List.of(new AiReportPlan.Selector(REGION,"select"),new AiReportPlan.Selector(REGION,"select"))))
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("销售",List.of(chart),2,selectors),FIELDS));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("销售",List.of(chart),4,null),FIELDS));
        for(var drill:List.of(List.of(REGION),List.of(SALES),List.of("999")))
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("销售",List.of(
                    new AiReportPlan.Chart("bar","销售",chart.dimensions(),chart.metrics(),null,null,null,drill))),FIELDS));
    }
    @Test void editorMetadataDoesNotExposeHiddenAxesOrUnsupportedExpressions() {
        var visible=new io.dataease.extensions.view.dto.ChartViewFieldDTO();visible.setId(Long.valueOf(SALES));visible.setSummary("sum");
        visible.setOriginName("do-not-send-physical-expression");
        var hidden=new io.dataease.extensions.view.dto.ChartViewFieldDTO();hidden.setId(999L);hidden.setSummary("sum");
        var unsupported=new io.dataease.extensions.view.dto.ChartViewFieldDTO();unsupported.setId(Long.valueOf(REGION));unsupported.setSummary("custom");
        var axes=AiReportCreateScene.visibleAxes(List.of(visible,hidden,unsupported),FIELDS,true);
        assertEquals(List.of(Map.of("fieldId",SALES,"aggregation","sum")),axes);
        assertFalse(axes.toString().contains("physical"));
    }
    @Test void nativeLinkageUsesPlanLocalIndicesAndCanonicalDimension() {
        var bar=new AiReportPlan.Chart("bar","区域",List.of(REGION),List.of(new AiReportPlan.Metric(SALES,"sum")));
        var line=new AiReportPlan.Chart("line","趋势",List.of(REGION),List.of(new AiReportPlan.Metric(SALES,"sum")));
        var edge=new AiReportPlan.Linkage(0,1,REGION);
        var plan=new AiReportPlan("联动",List.of(bar,line),2,null,List.of(edge));
        assertEquals(plan,AiReportValidator.validate(plan,FIELDS));
        var seq=new AtomicLong(1000);
        var draft=AiReportDraftService.assemble(input(2),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET)),seq::incrementAndGet);
        var linkages=AiReportLinkageAssembler.build(plan.linkages(),draft.getCanvasViewInfo());
        assertEquals(1,linkages.size());
        var linkage=linkages.getFirst();
        assertEquals(1001L,linkage.getSourceViewId());
        assertEquals(1002L,linkage.getLinkageInfo().getFirst().getTargetViewId());
        var field=linkage.getLinkageInfo().getFirst().getLinkageFields().getFirst();
        assertEquals(Long.valueOf(REGION),field.getSourceField());
        assertEquals(field.getSourceField(),field.getTargetField());
        for(var edges:List.of(List.of(edge,new AiReportPlan.Linkage(1,0,REGION)),List.of(edge,edge),
                List.of(new AiReportPlan.Linkage(0,2,REGION)),List.of(new AiReportPlan.Linkage(0,1,SALES))))
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("联动",List.of(bar,line),2,null,edges),FIELDS));
    }
    @Test void screenUsesNativeActualPixelGeometryAndMobileDashboardDoesNotOverlap() throws Exception {
        var fields=List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET));
        var base=input(3);
        var screenInput=new AiReportDraftService.Create(base.sessionId(),base.executionId(),base.contextVersion(),base.draftVersion(),
                base.pid(),"{\"dvType\":\"dataV\",\"width\":99999,\"scale\":20}",base.appearances(),"dataV");
        var seq=new AtomicLong(1000);
        var screen=AiReportDraftService.assemble(screenInput,plan(),DATASET,0L,fields,seq::incrementAndGet);
        assertEquals("dataV",screen.getType());assertFalse(screen.getMobileLayout());
        var json=new ObjectMapper();
        var canvas=json.readTree(screen.getCanvasStyleData());
        assertEquals(1920,canvas.path("width").asInt());assertEquals(100,canvas.path("scale").asInt());
        assertEquals(1,canvas.path("dataVActualSizeVersion").asInt());
        var nodes=json.readTree(screen.getComponentData());
        for(var node:nodes){
            var style=node.path("style");
            assertTrue(style.path("left").asInt()+style.path("width").asInt()<=1920);
            assertTrue(style.path("top").asInt()+style.path("height").asInt()<=1080);
            assertFalse(node.has("inMobile"));
        }
        var dashboard=AiReportDraftService.assemble(base,plan(),DATASET,0L,fields,seq::incrementAndGet);
        var mobile=json.readTree(dashboard.getComponentData());
        assertTrue(dashboard.getMobileLayout());
        assertEquals(36,mobile.get(0).path("mSizeX").asInt());
        assertEquals(72,mobile.get(1).path("mSizeX").asInt());
        assertEquals(9,mobile.get(1).path("my").asInt());
        assertEquals(23,mobile.get(2).path("my").asInt());
        assertTrue(mobile.get(2).path("inMobile").asBoolean());
    }
    @Test void savedCalculatedFieldsRequireVisibleRecursiveDependenciesAndNoAggregate() {
        var sale=field(SALES,3,false,DATASET);
        var region=field(REGION,0,false,DATASET);
        var calc=field("20",3,false,DATASET);calc.setExtField(2);calc.setOriginName("["+SALES+"] * 2");
        var nested=field("21",3,false,DATASET);nested.setExtField(2);nested.setOriginName("[20] / 2");
        var hidden=field("22",3,true,DATASET);
        var denied=field("23",3,false,DATASET);denied.setExtField(2);denied.setOriginName("[22] * 2");
        var agg=field("24",3,false,DATASET);agg.setExtField(2);agg.setOriginName("SUM(["+SALES+"])");
        var cycle=field("25",3,false,DATASET);cycle.setExtField(2);cycle.setOriginName("[25]");
        var allowed=AiReportFields.allowed(DATASET,List.of(sale,region,calc,nested,hidden,denied,agg,cycle));
        assertEquals(Set.of(SALES,REGION,"20","21"),allowed.keySet());
        var seq=new AtomicLong(1000);
        var plan=new AiReportPlan("计算指标",List.of(new AiReportPlan.Chart("indicator","指标",List.of(),List.of(new AiReportPlan.Metric("21","sum")))));
        var draft=AiReportDraftService.assemble(input(1),plan,DATASET,0L,List.of(sale,region,calc,nested),seq::incrementAndGet);
        assertEquals(21L,draft.getCanvasViewInfo().values().iterator().next().getYAxis().getFirst().getId());
        sale.setDesensitized(true);
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(1),plan,DATASET,0L,List.of(sale,region,calc,nested),seq::incrementAndGet));
    }
    @Test void nativePeriodComparisonBindsOnlyTheAuthorizedDateAxisAndMetric() {
        String date="20";
        var fields=Map.of(SALES,FIELDS.get(SALES),date,new AiReportValidator.Field(date,"日期",1,"d",""));
        var metric=new AiReportPlan.Metric(SALES,"sum",null,new AiReportPlan.Comparison("year_yoy","percent"));
        var chart=new AiReportPlan.Chart("line","月度同比",List.of(date),List.of(metric),"month","dimension-asc",null);
        var plan=new AiReportPlan("同比",List.of(chart));
        assertEquals(plan,AiReportValidator.validate(plan,fields));
        var seq=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(date,1,false,DATASET)),seq::incrementAndGet);
        var view=request.getCanvasViewInfo().values().iterator().next();
        assertEquals("y_M",view.getXAxis().getFirst().getDateStyle());
        var axis=view.getYAxis().getFirst();
        assertEquals(20L,axis.getCompareCalc().getField());
        assertEquals("year_yoy",axis.getCompareCalc().getType());
        assertEquals("percent",axis.getCompareCalc().getResultData());
        assertEquals("percent",axis.getFormatterCfg().getType());
        assertEquals(2,axis.getFormatterCfg().getDecimalCount());
        for(var bad:List.of(
                new AiReportPlan.Chart("line","错误",List.of(date),List.of(metric),"year",null,null),
                new AiReportPlan.Chart("line","错误",List.of(date),List.of(metric),null,null,null),
                new AiReportPlan.Chart("pie","错误",List.of(date),List.of(metric),"month",null,null),
                new AiReportPlan.Chart("indicator","错误",List.of(),List.of(metric)),
                new AiReportPlan.Chart("line","错误",List.of(date),List.of(new AiReportPlan.Metric(SALES,"sum",null,
                        new AiReportPlan.Comparison("day_mom","percent"))),"month",null,null)))
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("错误",List.of(bad)),fields));
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(date,1,true,DATASET)),seq::incrementAndGet));
    }
    @Test void screenSelectorsReserveNativeTopAreaAndStayWithinActualPixels() throws Exception {
        var base=input(3);
        var screen=new AiReportDraftService.Create(base.sessionId(),base.executionId(),base.contextVersion(),base.draftVersion(),
                base.pid(),"{\"dvType\":\"dataV\"}",base.appearances(),"dataV");
        var plan=new AiReportPlan("大屏",plan().charts(),3,List.of(new AiReportPlan.Selector(REGION,"select"),
                new AiReportPlan.Selector("20","date")));
        var seq=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(screen,plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET),field("20",1,false,DATASET)),seq::incrementAndGet);
        assertEquals("dataV",request.getType());assertFalse(request.getMobileLayout());
        var nodes=new ObjectMapper().readTree(request.getComponentData());
        assertEquals(4,nodes.size());
        var query=nodes.get(0);
        assertEquals("VQuery",query.path("component").asText());
        int end=query.path("style").path("top").asInt()+query.path("style").path("height").asInt();
        for(int i=1;i<nodes.size();i++){
            var rect=nodes.get(i).path("style");
            assertTrue(rect.path("top").asInt()>end);
            assertTrue(rect.path("top").asInt()+rect.path("height").asInt()<=1080);
            assertTrue(rect.path("left").asInt()+rect.path("width").asInt()<=1920);
            assertEquals(REGION,query.path("propValue").get(0).path("checkedFieldsMap").path(nodes.get(i).path("id").asText()).asText());
        }
        assertFalse(query.has("inMobile"));
        for(int count=1;count<=24;count++)for(int columns=1;columns<=3;columns++)for(int index=0;index<count;index++){
            var rect=AiReportLayout.screenRect(index,count,columns,144);
            assertTrue((Integer)rect.get("top")>end);
            assertTrue((Integer)rect.get("top")+(Integer)rect.get("height")<=1080);
            assertTrue((Integer)rect.get("left")+(Integer)rect.get("width")<=1920);
        }
    }
    @Test void indicatorPeriodComparisonRequiresOneExplicitAuthorizedCalendarPeriod(){
        String date="20";
        var allowed=Map.of(SALES,FIELDS.get(SALES),date,new AiReportValidator.Field(date,"日期",1,"d",""));
        var metric=new AiReportPlan.Metric(SALES,"sum",null,new AiReportPlan.Comparison("year_yoy","percent",date));
        var eq=new AiReportPlan.Filter(date,"eq","2026-02");
        var chart=new AiReportPlan.Chart("indicator","月同比",List.of(),List.of(metric),"month",null,List.of(eq));
        var plan=new AiReportPlan("指标同比",List.of(chart));
        assertEquals(plan,AiReportValidator.validate(plan,allowed));
        var seq=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(date,1,false,DATASET)),seq::incrementAndGet);
        var view=request.getCanvasViewInfo().values().iterator().next();
        assertTrue(view.getXAxis().isEmpty());
        var axis=view.getYAxis().getFirst();
        assertEquals(20L,axis.getCompareCalc().getField());
        assertEquals("y_M",axis.getCompareCalc().getCustom().getTimeType());
        assertEquals("year_yoy",axis.getCompareCalc().getType());
        assertEquals("percent",axis.getFormatterCfg().getType());
        assertEquals("none",axis.getSort());
        for(var filters:List.of(List.<AiReportPlan.Filter>of(),List.of(new AiReportPlan.Filter(date,"ge","2026-02")),
                List.of(new AiReportPlan.Filter(date,"eq","2026")),List.of(new AiReportPlan.Filter(date,"eq","2026-13")),
                List.of(eq,new AiReportPlan.Filter(date,"lt","2026-03")))){
            var bad=new AiReportPlan.Chart("indicator","错误",List.of(),List.of(metric),"month",null,filters);
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("错误",List.of(bad)),allowed));
        }
        var missing=new AiReportPlan.Chart("indicator","错误",List.of(),List.of(
                new AiReportPlan.Metric(SALES,"sum",null,new AiReportPlan.Comparison("year_yoy","percent"))),"month",null,List.of(eq));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("错误",List.of(missing)),allowed));
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(date,1,true,DATASET)),seq::incrementAndGet));
    }
    @Test void multiMetricChartPreservesPhysicalMetricAndStagesDistinctDerivedMetrics(){
        String cost="21";
        var fields=Map.of(SALES,FIELDS.get(SALES),REGION,FIELDS.get(REGION),
                cost,new AiReportValidator.Field(cost,"成本",3,"q",""));
        var metrics=List.of(new AiReportPlan.Metric(SALES,"sum"),
                new AiReportPlan.Metric(null,"formula",new AiReportPlan.Calculation("毛利","SUM(["+SALES+"])-SUM(["+cost+"])")),
                new AiReportPlan.Metric(null,"formula",new AiReportPlan.Calculation("成本","SUM(["+cost+"])")));
        var chart=new AiReportPlan.Chart("bar","多指标",List.of(REGION),metrics,null,"dimension-asc",null);
        var plan=new AiReportPlan("多指标",List.of(chart));
        assertEquals(plan,AiReportValidator.validate(plan,fields));
        var seq=new AtomicLong(1000);
        var fresh=List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET),field(cost,3,false,DATASET));
        var request=AiReportDraftService.assemble(input(1),plan,DATASET,0L,fresh,seq::incrementAndGet);
        var view=request.getCanvasViewInfo().values().iterator().next();
        assertEquals(3,view.getYAxis().size());
        assertEquals(SALES,view.getYAxis().getFirst().getId().toString());
        assertEquals(2,AiReportDraftService.generatedFields(request).size());
        assertNotEquals(view.getYAxis().get(1).getId(),view.getYAxis().get(2).getId());
        assertTrue(view.getYAxis().stream().allMatch(m->"none".equals(m.getSort())));
        for(var bad:List.of(
                new AiReportPlan.Chart("pie","错误",List.of(REGION),metrics),
                new AiReportPlan.Chart("indicator","错误",List.of(),metrics),
                new AiReportPlan.Chart("bar","错误",List.of(REGION),List.of(metrics.getFirst(),metrics.getFirst())),
                new AiReportPlan.Chart("bar","错误",List.of(REGION),List.of(metrics.get(1),metrics.get(1))),
                new AiReportPlan.Chart("bar","错误",List.of(REGION),metrics,null,"metric-desc",null),
                new AiReportPlan.Chart("bar","错误",List.of(REGION),Collections.nCopies(5,metrics.getFirst()))))
            assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(new AiReportPlan("错误",List.of(bad)),fields));
        assertThrows(IllegalArgumentException.class,()->AiReportValidator.validate(
                new AiReportPlan("超限",Collections.nCopies(7,chart)),fields));
        assertThrows(IllegalArgumentException.class,()->AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET),field(cost,3,true,DATASET)),seq::incrementAndGet));
    }
    @Test void inPlaceReplacementRetainsChartIdAndRebindsOnlyNewChartOwnedFormula() throws Exception{
        var metrics=List.of(new AiReportPlan.Metric(SALES,"sum"),new AiReportPlan.Metric(null,"formula",
                new AiReportPlan.Calculation("Double Sales","SUM(["+SALES+"])*2")));
        var plan=new AiReportPlan("Replacement",List.of(new AiReportPlan.Chart("bar","Replacement",List.of(REGION),metrics)));
        var seq=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET)),seq::incrementAndGet);
        var before=request.getCanvasViewInfo().values().iterator().next();
        Long original=before.getId(),formula=before.getYAxis().getLast().getId();
        AiReportDraftService.retainChartIdentity(request,990L);
        assertFalse(request.getCanvasViewInfo().containsKey(original));
        var view=request.getCanvasViewInfo().get(990L);
        assertEquals(990L,view.getId());
        assertEquals(SALES,view.getYAxis().getFirst().getId().toString());
        assertEquals(formula,view.getYAxis().getLast().getId());
        assertEquals(990L,view.getYAxis().getLast().getChartId());
        assertEquals(1,AiReportDraftService.generatedFields(request).size());
        assertEquals("990",new com.fasterxml.jackson.databind.ObjectMapper().readTree(request.getComponentData()).get(0).path("id").asText());
    }
    @Test void appendOnlyMetricPatchRetainsExactOriginalAxesAndRejectsIncompatibleChanges(){
        var metrics=List.of(new AiReportPlan.Metric(SALES,"sum"),new AiReportPlan.Metric(null,"formula",
                new AiReportPlan.Calculation("Double Sales","SUM(["+SALES+"])*2")));
        var plan=new AiReportPlan("Extension",List.of(new AiReportPlan.Chart("bar","Extension",List.of(REGION),metrics)));
        var ids=new AtomicLong(1000);
        var request=AiReportDraftService.assemble(input(1),plan,DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET)),ids::incrementAndGet);
        var candidate=request.getCanvasViewInfo().values().iterator().next();
        var original=new io.dataease.extensions.view.dto.ChartViewDTO();
        org.springframework.beans.BeanUtils.copyProperties(candidate,original);
        original.setYAxis(List.of(candidate.getYAxis().getFirst()));
        var patch=AiReportDraftService.metricExtension(original,candidate);
        assertEquals(original.getId().toString(),patch.chartId());
        assertEquals(List.of(new AiReportDraftService.MetricAxis(SALES,"sum")),patch.originalMetrics());
        assertEquals(1,patch.additions().size());
        assertEquals(original.getId(),patch.additions().getFirst().getChartId());
        assertEquals(1,original.getYAxis().size());
        original.setType("line");
        assertEquals("unsupported",assertThrows(AiErrors.Failure.class,()->AiReportDraftService.metricExtension(original,candidate)).safeCode());
        original.setType("bar");original.setExtStack(List.of(original.getXAxis().getFirst()));
        assertEquals("unsupported",assertThrows(AiErrors.Failure.class,()->AiReportDraftService.metricExtension(original,candidate)).safeCode());
        original.setExtStack(List.of());
        var different=new io.dataease.extensions.view.dto.ChartViewFieldDTO();
        org.springframework.beans.BeanUtils.copyProperties(original.getYAxis().getFirst(),different);
        different.setSummary("avg");original.setYAxis(List.of(different));
        assertEquals("scope_changed",assertThrows(AiErrors.Failure.class,()->AiReportDraftService.metricExtension(original,candidate)).safeCode());
    }
}
