package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.support.AiErrors;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.enterprise.security.*;
import io.dataease.utils.IDUtils;
import io.dataease.visualization.dao.auto.entity.SnapshotDataVisualizationInfo;
import io.dataease.visualization.dao.auto.mapper.SnapshotDataVisualizationInfoRepository;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportCombinationCanvasTest extends MessageSourceTestSupport {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static AiReportCombinationCanvasService.Definition definition(String formula){
        return new AiReportCombinationCanvasService.Definition(List.of(
                new AiReportCompareService.CombinationOperand(new AiReportCompareService.Operand("19","101","sum",null,null,null),null),
                new AiReportCompareService.CombinationOperand(new AiReportCompareService.Operand("20","102","sum",null,null,null),null)),
                false,true,formula);
    }
    private static String data(String formula) throws Exception{
        return JSON.writeValueAsString(List.of(Map.of("component","AiCombination","id","101","name","组合指标","propValue",definition(formula))));
    }
    @Test void definitionsAreConfigOnlyAndRejectInvalidOrNestedComponents() throws Exception{
        assertEquals(definition("A-B"),AiReportCombinationCanvasService.definitions(data("A-B")).get("101").definition());
        assertTrue(AiReportCombinationCanvasService.definitions("[{\"component\":\"UserView\"}]").isEmpty());
        assertThrows(AiErrors.Failure.class,()->AiReportCombinationCanvasService.definitions(data("A+C")));
        var raw=JSON.readTree(data("A-B"));
        var config=(com.fasterxml.jackson.databind.node.ObjectNode)raw.get(0).get("propValue");
        config.put("rows","cached data");
        assertThrows(AiErrors.Failure.class,()->AiReportCombinationCanvasService.definitions(raw.toString()));
        assertThrows(AiErrors.Failure.class,()->AiReportCombinationCanvasService.definitions("[{\"component\":\"Group\",\"propValue\":"+data("A-B")+"}]"));
        assertThrows(AiErrors.Failure.class,()->AiReportCombinationCanvasService.definitions("["+data("A-B").substring(1,data("A-B").length()-1)+","+data("A-B").substring(1)));
    }
    @Test void stageAndSaveValidationDoNotQueryOrPersistResult() throws Exception{
        var compare=mock(AiReportCompareService.class);
        var guard=mock(VisualizationResourceGuard.class);
        var snapshots=mock(SnapshotDataVisualizationInfoRepository.class);
        var service=new AiReportCombinationCanvasService(compare,guard,snapshots,mock(QueryPolicyGuard.class));
        var canvas=canvas(data("A+B"));
        when(guard.canvas(100L,AuthEnum.MANAGE)).thenReturn(canvas);
        try(var identity=mockStatic(EnterpriseIdentityContext.class);var ids=mockStatic(IDUtils.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(actor());
            ids.when(IDUtils::snowID).thenReturn(202L);
            var patch=service.stage("100",new AiReportCombinationCanvasService.Stage("净利润",definition("A-B")));
            assertTrue(patch.canvasViewInfo().isEmpty());
            assertEquals(definition("A-B"),AiReportCombinationCanvasService.definitions(patch.componentData()).get("202").definition());
            service.validateCanvas(patch.componentData(),"dashboard",false);
            verify(compare,times(2)).validateCombination(any());
            assertThrows(AiErrors.Failure.class,()->service.validateCanvas(patch.componentData(),"dataV",false));
            assertThrows(AiErrors.Failure.class,()->service.validateCanvas(patch.componentData(),"dashboard",true));
            canvas.setOrgId(99L);
            assertThrows(AiErrors.Failure.class,()->service.stage("100",new AiReportCombinationCanvasService.Stage("净利润",definition("A-B"))));
        }
        verify(compare,never()).combine(any());
        verifyNoInteractions(snapshots);
    }
    @Test void queryReadsOnlySelectedSavedVersionAndRejectsChangedOrMissingConfiguration() throws Exception{
        var compare=mock(AiReportCompareService.class);
        var guard=mock(VisualizationResourceGuard.class);
        var snapshots=mock(SnapshotDataVisualizationInfoRepository.class);
        var policy=mock(QueryPolicyGuard.class);
        var policySnapshot=new QueryPolicyGuard.Snapshot(1,null,null);
        when(policy.capture()).thenReturn(policySnapshot);
        var service=new AiReportCombinationCanvasService(compare,guard,snapshots,policy);
        var canvas=canvas(data("A+B"));
        var draft=new SnapshotDataVisualizationInfo();draft.setComponentData(data("A-B"));
        draft.setOrgId(2L);draft.setType("dashboard");draft.setNodeType("leaf");
        when(guard.canvas(100L,AuthEnum.READ)).thenReturn(canvas);
        when(guard.canvas(100L,AuthEnum.MANAGE)).thenReturn(canvas);
        when(snapshots.findById(100L)).thenReturn(Optional.of(draft));
        when(compare.combine(any())).thenAnswer(call->{
            AiReportCompareService.CombinationRequest input=call.getArgument(0);
            return new AiReportCompareService.CombinationResult(input.operands(),input.grouped(),input.formula(),List.of());
        });
        try(var identity=mockStatic(EnterpriseIdentityContext.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(actor());
            assertEquals("A+B",service.query(new AiReportCombinationCanvasService.Read("100","101",false)).result().formula());
            assertEquals("A-B",service.query(new AiReportCombinationCanvasService.Read("100","101",true)).result().formula());
            verify(policy,times(2)).requireCurrentScoped(eq(policySnapshot),eq(List.of(19L,20L)));
            assertThrows(AiErrors.Failure.class,()->service.query(new AiReportCombinationCanvasService.Read("100","999",false)));
            canvas.setStatus(0);
            assertThrows(AiErrors.Failure.class,()->service.query(new AiReportCombinationCanvasService.Read("100","101",false)));
            canvas.setStatus(1);
            doAnswer(call->{canvas.setComponentData(data("A*B"));return null;}).when(compare).combine(any());
            assertThrows(AiErrors.Failure.class,()->service.query(new AiReportCombinationCanvasService.Read("100","101",false)));
        }
    }
    private static EnterpriseIdentityContext.Identity actor(){return new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);}
    private static DataVisualizationInfo canvas(String componentData){
        var canvas=new DataVisualizationInfo();canvas.setId(100L);canvas.setType("dashboard");canvas.setNodeType("leaf");
        canvas.setStatus(1);canvas.setOrgId(2L);canvas.setComponentData(componentData);return canvas;
    }
}
