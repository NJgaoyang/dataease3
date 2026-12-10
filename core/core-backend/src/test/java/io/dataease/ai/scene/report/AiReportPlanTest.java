package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class AiReportPlanTest {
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
                new AiReportPlan("bad",Collections.nCopies(13,plan().charts().getFirst())),FIELDS));
    }
    @Test void serverAssemblesFreshNativeUnpublishedResource() throws Exception {
        var sequence=new AtomicLong(1328420982603518000L);
        var request=AiReportDraftService.assemble(input(3),plan(),DATASET,0L,
                List.of(field(SALES,3,false,DATASET),field(REGION,0,false,DATASET)),sequence::incrementAndGet);
        assertNull(request.getId());assertEquals("dashboard",request.getType());
        assertEquals("leaf",request.getNodeType());assertEquals(3,request.getCanvasViewInfo().size());
        assertNull(request.getAppData());assertFalse(request.getMobileLayout());
        var components=new ObjectMapper().readTree(request.getComponentData());
        assertEquals(3,components.size());assertEquals("uniform",components.get(0).path("commonBackground").path("innerPadding").path("mode").asText());
        for(var component:components) {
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
}
