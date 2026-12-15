package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.api.dataset.DatasetTableApi;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.entity.CoreDatasetTableField;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportFormulaCommitTest extends MessageSourceTestSupport {
    private static final AiAccess.Identity OWNER=new AiAccess.Identity(1L,2L,null,null,"family");
    private static final String EXPRESSION="SUM([101])/NULLIF(SUM([102]),0)";
    private final AiAccess access=mock(AiAccess.class);
    private final AiRuntimeManage runtime=mock(AiRuntimeManage.class);
    private final DatasetTableFieldManage metadata=mock(DatasetTableFieldManage.class);
    private final VisualizationResourceGuard guard=mock(VisualizationResourceGuard.class);
    private final CoreDatasetTableFieldRepository repository=mock(CoreDatasetTableFieldRepository.class);
    private final ChartDataApi charts=mock(ChartDataApi.class);
    private final DatasetTableApi chartFields=mock(DatasetTableApi.class);
    private final AiReportFormulaCommitService service;
    @SuppressWarnings("unchecked")
    AiReportFormulaCommitTest(){
        var chartProvider=(ObjectProvider<ChartDataApi>)mock(ObjectProvider.class);
        var fieldProvider=(ObjectProvider<DatasetTableApi>)mock(ObjectProvider.class);
        when(chartProvider.getObject()).thenReturn(charts);
        when(fieldProvider.getObject()).thenReturn(chartFields);
        service=new AiReportFormulaCommitService(access,runtime,metadata,guard,repository,chartProvider,fieldProvider,new AiReportQueryAdmission());
        when(access.capture()).thenReturn(OWNER);
        var canvas=new DataVisualizationInfo();canvas.setId(700L);canvas.setOrgId(2L);canvas.setType("dashboard");
        when(guard.canvas(700L,AuthEnum.MANAGE)).thenReturn(canvas);
        when(metadata.listFieldsWithPermissions(19L)).thenReturn(List.of(physical(101,false),physical(102,false)));
        when(repository.findById(1002L)).thenReturn(Optional.empty());
    }
    private static DatasetTableFieldDTO physical(long id,boolean masked){
        var f=new DatasetTableFieldDTO();f.setId(id);f.setDatasetGroupId(19L);f.setName("number"+id);
        f.setDeType(3);f.setGroupType("q");f.setExtField(0);f.setChecked(true);f.setDesensitized(masked);return f;
    }
    private static ChartViewFieldDTO generated(){
        return AiReportDraftService.calculatedAxis(new AiReportPlan.Calculation("比率",EXPRESSION),1002L,1001L,19L);
    }
    private static DataVisualizationBaseRequest request(ChartViewFieldDTO axis){
        var chart=new ChartViewDTO();chart.setId(1001L);chart.setTableId(19L);chart.setSceneId(700L);
        chart.setYAxis(List.of(axis));
        var r=new DataVisualizationBaseRequest();r.setId(700L);r.setType("dashboard");
        r.setCanvasViewInfo(Map.of(1001L,chart));return r;
    }
    @Test void stageAndUndoDoNotWriteAndNativeSaveRevalidatesThenPersists() throws Exception{
        var field=generated();
        service.stage(700L,List.of(field));
        assertNotNull(field.getAiFormulaTicket());
        verifyNoInteractions(charts,chartFields,repository);
        assertFalse(AiReportFormulaCommitService.hasTickets(request(generated())));
        // Discarding the staged patch does not save anything. A later user save is the only commit.
        var request=request(field);
        assertTrue(AiReportFormulaCommitService.hasTickets(request));
        var create=service.prepare(request,Set.of(1001L));
        assertEquals(1,create.size());assertNull(field.getAiFormulaTicket());
        assertEquals(EXPRESSION,create.getFirst().getOriginName());
        verify(charts).validateCalcField(argThat(v->v.getChartId()==1001L&&v.getDatasetId()==19L&&
                EXPRESSION.equals(DatasetUtils.getDecode(v.getOriginName()))));
        verifyNoInteractions(chartFields);
        service.persist(create);
        verify(chartFields).save(argThat(f->f.getId()==1002L&&f.getChartId()==1001L&&EXPRESSION.equals(f.getOriginName())));
    }
    @Test void wrongUserCanvasChartOrChangedExpressionCannotCommit(){
        var field=generated();service.stage(700L,List.of(field));
        String ticket=field.getAiFormulaTicket();
        var r=request(field);
        when(access.capture()).thenReturn(new AiAccess.Identity(9L,2L,null,null,"other"));
        assertThrows(AiErrors.Failure.class,()->service.prepare(r,Set.of(1001L)));
        when(access.capture()).thenReturn(OWNER);
        field.setOriginName("SUM([101])");
        assertThrows(AiErrors.Failure.class,()->service.prepare(r,Set.of(1001L)));
        field.setOriginName(EXPRESSION);field.setAiFormulaTicket("forged");
        assertThrows(AiErrors.Failure.class,()->service.prepare(r,Set.of(1001L)));
        field.setAiFormulaTicket(ticket);
        assertThrows(AiErrors.Failure.class,()->service.prepare(r,Set.of(999L)));
        field.setChartId(999L);
        assertThrows(AiErrors.Failure.class,()->service.prepare(r,Set.of(1001L)));
        verifyNoInteractions(charts,chartFields);
    }
    @Test void fieldRevocationOrNativeValidationFailurePreventsPersistence() throws Exception{
        var field=generated();service.stage(700L,List.of(field));
        var r=request(field);
        when(metadata.listFieldsWithPermissions(19L)).thenReturn(List.of(physical(101,false),physical(102,true)));
        assertThrows(IllegalArgumentException.class,()->service.prepare(r,Set.of(1001L)));
        verifyNoInteractions(charts,chartFields);
        when(metadata.listFieldsWithPermissions(19L)).thenReturn(List.of(physical(101,false),physical(102,false)));
        doThrow(AiErrors.error("forbidden")).when(guard).dataset(19L,AuthEnum.USER);
        assertThrows(AiErrors.Failure.class,()->service.prepare(r,Set.of(1001L)));
        doNothing().when(guard).dataset(19L,AuthEnum.USER);
        doThrow(new IllegalArgumentException("invalid SQL")).when(charts).validateCalcField(any());
        assertThrows(AiErrors.Failure.class,()->service.prepare(r,Set.of(1001L)));
        verifyNoInteractions(chartFields);
    }
    @Test void savedFieldReplayNeverOverwritesExistingDefinition() throws Exception{
        var field=generated();service.stage(700L,List.of(field));
        String ticket=field.getAiFormulaTicket();
        var stored=new CoreDatasetTableField();stored.setId(1002L);stored.setChartId(1001L);stored.setExtField(2);
        stored.setOriginName(EXPRESSION);stored.setName(field.getName());stored.setDataeaseName(field.getDataeaseName());stored.setDeType(3);
        when(repository.findById(1002L)).thenReturn(Optional.of(stored));
        assertTrue(service.prepare(request(field),Set.of(1001L)).isEmpty());
        assertNull(field.getAiFormulaTicket());
        field.setAiFormulaTicket(ticket);
        stored.setOriginName("SUM([101])");
        assertThrows(AiErrors.Failure.class,()->service.prepare(request(field),Set.of(1001L)));
        verifyNoInteractions(charts,chartFields);
    }
    @Test void commitConsumesTicketOnlyAfterSuccessfulTransactionAndFailurePropagates() throws Exception{
        var field=generated();service.stage(700L,List.of(field));
        String ticket=field.getAiFormulaTicket();
        var create=service.prepare(request(field),Set.of(1001L));
        doThrow(new Exception("write failed")).when(chartFields).save(any());
        assertThrows(AiErrors.Failure.class,()->service.persist(create));
        field.setAiFormulaTicket(ticket);
        assertEquals(1,service.prepare(request(field),Set.of(1001L)).size());
        doReturn(null).when(chartFields).save(any());
        TransactionSynchronizationManager.initSynchronization();
        try{
            service.persist(create);
            var callbacks=TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1,callbacks.size());
            callbacks.forEach(c->c.afterCommit());
        }finally{TransactionSynchronizationManager.clearSynchronization();}
        field.setAiFormulaTicket(ticket);
        assertThrows(AiErrors.Failure.class,()->service.prepare(request(field),Set.of(1001L)));
    }
}
