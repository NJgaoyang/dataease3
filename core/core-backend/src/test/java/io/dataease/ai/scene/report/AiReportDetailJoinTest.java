package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.utils.IDUtils;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportDetailJoinTest extends MessageSourceTestSupport {
    static final AiAccess.Identity OWNER=new AiAccess.Identity(1L,2L,null,null,"family");
    static AiReportDetailJoinService.Side side(long dataset,long key,long value){
        return new AiReportDetailJoinService.Side(""+dataset,""+key,List.of(""+key,""+value),List.of());
    }
    static AiReportPreviewService.Preview preview(AiReportDetailJoinService.Side side,List<List<String>> rows,boolean truncated){
        return new AiReportPreviewService.Preview("detail","table-info",side.fields().stream()
                .map(id->new AiReportPreviewService.Column(id,"f"+id,"none",false)).toList(),rows,truncated);
    }
    static DatasetTableFieldDTO field(long id,long dataset,int type,boolean masked){
        var field=new DatasetTableFieldDTO();
        field.setId(id);field.setDatasetGroupId(dataset);field.setName("f"+id);field.setOriginName("f"+id);
        field.setDataeaseName("f"+id);field.setDeType(type);field.setGroupType("d");field.setExtField(0);
        field.setChecked(true);field.setDesensitized(masked);
        return field;
    }
    @Test void innerAndLeftJoinsPreserveMultiplicityExactKeysAndNullSemantics(){
        var a=preview(side(19,101,102),List.of(List.of("A","1"),List.of("A","2"),List.of("B","3"),
                List.of("a","4"),Arrays.asList(null,"5")),false);
        var b=preview(side(20,201,202),List.of(List.of("A","x"),List.of("A","y"),Arrays.asList(null,"z")),false);
        var result=AiReportDetailJoinService.align(a,b,0,"inner");
        assertEquals(4,result.rows().size());
        assertEquals(5,result.leftRows());
        assertEquals(3,result.rightRows());
        assertEquals(List.of("A","1"),result.rows().getFirst().left());
        assertEquals(List.of("A","x"),result.rows().getFirst().right());
        var left=AiReportDetailJoinService.align(a,b,0,"left");
        assertEquals(7,left.rows().size());
        assertFalse(left.rows().getLast().matched());
        assertEquals(Arrays.asList(null,null),left.rows().getLast().right());
        var numeric=AiReportDetailJoinService.align(
                preview(side(19,101,102),List.of(List.of("123456789012345678.01","a")),false),
                preview(side(20,201,202),List.of(List.of("123456789012345678.0100","b"),
                        List.of("123456789012345678.02","c")),false),3,"inner");
        assertEquals(1,numeric.rows().size());
    }
    @Test void rejectsTruncatedAmbiguousEmptyAndFanoutAboveLimit(){
        var side=side(19,101,102);
        var right=preview(side(20,201,202),List.of(List.of("A","b")),false);
        assertThrows(AiErrors.Failure.class,()->AiReportDetailJoinService.validateProjection(side,preview(side,List.of(),true)));
        assertThrows(AiErrors.Failure.class,()->AiReportDetailJoinService.validateProjection(side,preview(side,
                Collections.nCopies(50,List.of("A","a")),false)));
        assertThrows(AiErrors.Failure.class,()->AiReportDetailJoinService.validateProjection(side,preview(side,
                List.of(List.of("A","a".repeat(257))),false)));
        assertThrows(AiErrors.Failure.class,()->AiReportDetailJoinService.align(preview(side,List.of(List.of("","a")),false),right,0,"left"));
        assertThrows(AiErrors.Failure.class,()->AiReportDetailJoinService.align(preview(side,Collections.nCopies(15,List.of("A","a")),false),
                preview(side(20,201,202),Collections.nCopies(15,List.of("A","b")),false),0,"inner"));
    }
    @Test void bothDatasetsAndFieldsAreAuthorizedBeforeAnySqlAndRevocationStopsSecondQuery() throws Exception{
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(OWNER);
        var runtime=mock(AiRuntimeManage.class);when(runtime.usageRevision(OWNER)).thenReturn("1");
        var reports=mock(AiReportCreateScene.class);
        var fields=mock(DatasetTableFieldManage.class);
        when(fields.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,19,0,false),field(102,19,3,false)));
        when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(201,20,0,false),field(202,20,0,false)));
        var policy=mock(QueryPolicyGuard.class);var snapshot=new QueryPolicyGuard.Snapshot(1,null,null);
        when(policy.capture()).thenReturn(snapshot);
        var previews=mock(AiReportPreviewService.class);
        var left=side(19,101,102);var right=side(20,201,202);
        when(previews.query(any())).thenAnswer(call->{
            ChartViewDTO chart=call.getArgument(0);
            assertEquals("table-info",chart.getType());assertFalse(chart.getIsExcelExport());
            assertEquals(2,chart.getXAxis().size());assertTrue(chart.getYAxis().isEmpty());
            assertTrue(chart.getSenior().isEmpty());
            return chart.getTableId()==19L?preview(left,List.of(List.of("A","100")),false):
                    preview(right,List.of(List.of("A","East")),false);
        });
        var service=new AiReportDetailJoinService(access,runtime,reports,fields,policy,previews,new AiReportQueryAdmission());
        var input=new AiReportDetailJoinService.Request(left,right,"inner",true);
        var ids=new AtomicLong(1000);
        try(var mockIds=mockStatic(IDUtils.class)){
            mockIds.when(IDUtils::snowID).thenAnswer(call->ids.incrementAndGet());
            doThrow(AiErrors.error("forbidden")).when(reports).requireDataset(20L);
            assertThrows(AiErrors.Failure.class,()->service.join(input));verifyNoInteractions(previews);
            doNothing().when(reports).requireDataset(20L);
            when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(201,20,0,true),field(202,20,0,false)));
            assertThrows(AiErrors.Failure.class,()->service.join(input));verifyNoInteractions(previews);
            when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(201,20,3,false),field(202,20,0,false)));
            assertThrows(AiErrors.Failure.class,()->service.join(input));verifyNoInteractions(previews);
            when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(201,20,0,false),field(202,20,0,false)));
            var bad=new AiReportDetailJoinService.Side("20","201",right.fields(),List.of(new AiReportPlan.Filter("999","eq","A")));
            assertThrows(AiErrors.Failure.class,()->service.join(new AiReportDetailJoinService.Request(left,bad,"inner",true)));
            verifyNoInteractions(previews);
            doNothing().doThrow(AiErrors.error("scope_changed")).when(policy).requireCurrentScoped(eq(snapshot),eq(List.of(19L,20L)));
            assertThrows(AiErrors.Failure.class,()->service.join(input));verify(previews,times(1)).query(any());
            doNothing().when(policy).requireCurrentScoped(eq(snapshot),eq(List.of(19L,20L)));
            assertEquals(1,service.join(input).rows().size());
            verify(previews,times(3)).query(any());
        }
    }
}
