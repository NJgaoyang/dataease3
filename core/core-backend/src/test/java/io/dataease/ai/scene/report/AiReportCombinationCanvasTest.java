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
    @Test void exportRequiresAllOperandGrantsBeforeQueryAndRechecksAfterWorkbook() throws Exception{
        var compare=mock(AiReportCompareService.class);
        var guard=mock(VisualizationResourceGuard.class);
        var policy=mock(QueryPolicyGuard.class);
        var snapshot=new QueryPolicyGuard.Snapshot(1,null,null);
        when(policy.capture()).thenReturn(snapshot);
        var service=new AiReportCombinationCanvasService(compare,guard,mock(SnapshotDataVisualizationInfoRepository.class),policy);
        var canvas=canvas(data("A-B"));
        when(guard.canvas(100L,AuthEnum.READ)).thenReturn(canvas);
        when(guard.canvas(100L,AuthEnum.EXPORT_VIEW)).thenReturn(canvas);
        when(compare.combine(any())).thenAnswer(call->{
            AiReportCompareService.CombinationRequest request=call.getArgument(0);
            return new AiReportCompareService.CombinationResult(request.operands(),false,request.formula(),
                    List.of(new AiReportCompareService.CombinationRow(null,List.of(),"123456789012345678.01")));
        });
        var input=new AiReportCombinationCanvasService.Read("100","101",false);
        try(var identity=mockStatic(EnterpriseIdentityContext.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(actor());
            doThrow(AiErrors.error("forbidden")).when(guard).dataset(20L,AuthEnum.EXPORT);
            assertThrows(AiErrors.Failure.class,()->service.export(input));
            verifyNoInteractions(compare);
            doNothing().when(guard).dataset(20L,AuthEnum.EXPORT);
            assertThrows(AiErrors.Failure.class,()->service.export(new AiReportCombinationCanvasService.Read("100","101",true)));
            verifyNoInteractions(compare);
            byte[] bytes=service.export(input);
            try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))){
                var row=book.getSheetAt(0).getRow(3);
                assertEquals(org.apache.poi.ss.usermodel.CellType.STRING,row.getCell(1).getCellType());
                assertEquals("123456789012345678.01",row.getCell(1).getStringCellValue());
            }
            verify(guard,atLeast(3)).canvas(100L,AuthEnum.EXPORT_VIEW);
            verify(guard,atLeast(3)).dataset(19L,AuthEnum.EXPORT);
            // Revocation after the query must prevent file delivery.
            doAnswer(call->{
                doThrow(AiErrors.error("forbidden")).when(guard).dataset(20L,AuthEnum.EXPORT);
                var request=call.<AiReportCompareService.CombinationRequest>getArgument(0);
                return new AiReportCompareService.CombinationResult(request.operands(),false,request.formula(),List.of());
            }).when(compare).combine(any());
            assertThrows(AiErrors.Failure.class,()->service.export(input));
        }
    }
    @Test void workbookNeverTurnsUntrustedLabelsIntoSpreadsheetFormulas() throws Exception{
        var row=new AiReportCompareService.CombinationRow("=1+1",List.of(),"123");
        var saved=new AiReportCombinationCanvasService.Saved("=2+2",
                new AiReportCompareService.CombinationResult(definition("A+B").operands(),true,"A+B",List.of(row)));
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(AiReportCombinationCanvasService.workbook(saved)))){
            assertEquals(org.apache.poi.ss.usermodel.CellType.STRING,book.getSheetAt(0).getRow(0).getCell(0).getCellType());
            assertEquals(org.apache.poi.ss.usermodel.CellType.STRING,book.getSheetAt(0).getRow(3).getCell(0).getCellType());
            assertEquals("=1+1",book.getSheetAt(0).getRow(3).getCell(0).getStringCellValue());
        }
    }
    @Test void drillCannotBypassDetailOrDatasetExportPermissions() throws Exception{
        var compare=mock(AiReportCompareService.class);var guard=mock(VisualizationResourceGuard.class);
        var policy=mock(QueryPolicyGuard.class);when(policy.capture()).thenReturn(new QueryPolicyGuard.Snapshot(1,null,null));
        var service=new AiReportCombinationCanvasService(compare,guard,mock(SnapshotDataVisualizationInfoRepository.class),policy);
        var canvas=canvas(data("A-B"));
        when(guard.canvas(100L,AuthEnum.READ)).thenReturn(canvas);
        var input=new AiReportCombinationCanvasService.Drill("100","101","East",0);
        try(var identity=mockStatic(EnterpriseIdentityContext.class)){
            identity.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(actor());
            when(guard.canvas(100L,AuthEnum.EXPORT_DETAIL)).thenThrow(AiErrors.error("forbidden"));
            assertThrows(AiErrors.Failure.class,()->service.drill(input));verifyNoInteractions(compare);
            doReturn(canvas).when(guard).canvas(100L,AuthEnum.EXPORT_DETAIL);
            doThrow(AiErrors.error("forbidden")).when(guard).dataset(20L,AuthEnum.EXPORT);
            assertThrows(AiErrors.Failure.class,()->service.drill(input));verifyNoInteractions(compare);
        }
    }
    private static EnterpriseIdentityContext.Identity actor(){return new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);}
    private static DataVisualizationInfo canvas(String componentData){
        var canvas=new DataVisualizationInfo();canvas.setId(100L);canvas.setType("dashboard");canvas.setNodeType("leaf");
        canvas.setStatus(1);canvas.setOrgId(2L);canvas.setComponentData(componentData);return canvas;
    }
}
