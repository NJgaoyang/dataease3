package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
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

class AiReportComparisonTest extends MessageSourceTestSupport {
    private static final AiAccess.Identity OWNER=new AiAccess.Identity(1L,2L,null,null,"family");
    private static AiReportCompareService.Operand operand(String ds,String field){
        return new AiReportCompareService.Operand(ds,field,"sum",null,null,null);
    }
    private static AiReportCompareService.Request request(){
        return new AiReportCompareService.Request(operand("19","101"),operand("20","102"),true,
                new AiReportDraftService.Appearance(Map.of(),Map.of(),Map.of()));
    }
    private static DatasetTableFieldDTO field(long id,long dataset,boolean masked){
        var field=new DatasetTableFieldDTO();
        field.setId(id);field.setDatasetGroupId(dataset);field.setName("metric");field.setOriginName("amount");
        field.setDataeaseName("metric_"+id);field.setDeType(3);field.setGroupType("q");field.setExtField(0);
        field.setChecked(true);field.setDesensitized(masked);
        return field;
    }
    private static AiReportPreviewService.Preview indicator(ChartViewDTO chart,String value){
        var f=chart.getYAxis().getFirst();
        return new AiReportPreviewService.Preview("Metric","indicator",
                List.of(new AiReportPreviewService.Column(f.getId().toString(),f.getName(),f.getSummary(),true)),
                List.of(Collections.singletonList(value)),false);
    }
    @Test void exactDecimalArithmeticAndUndefinedBaselineAreHandled(){
        assertEquals(new AiReportNumbers.Comparison("123456789012345.67","12345678901234568","1234567890123456700"),
                AiReportNumbers.compare("123456789012345.68","0.01"));
        assertEquals(new AiReportNumbers.Comparison("10",null,null),AiReportNumbers.compare("10","0"));
        assertEquals(new AiReportNumbers.Comparison("15","-2",null),AiReportNumbers.compare("10","-5"));
        assertEquals(new AiReportNumbers.Comparison(null,null,null),AiReportNumbers.compare(null,"5"));
        assertEquals("0.333333333333",AiReportNumbers.compare("1","3").ratio());
        assertNull(AiReportNumbers.number("NaN"));
        assertNull(AiReportNumbers.number("1e999"));
    }
    @Test void factsDescribeOnlyTheReturnedRowsAndNeverTreatNullAsZero(){
        var preview=new AiReportPreviewService.Preview("Metric","bar",List.of(
                new AiReportPreviewService.Column("1","region","none",false),
                new AiReportPreviewService.Column("2","sales","sum",true)),
                List.of(List.of("A","123456789012345.67"),Arrays.asList("B",null),List.of("C","-10")),true);
        var facts=preview.facts();
        assertEquals(new AiReportNumbers.Facts(3,2,1,"-10","123456789012345.67",true),facts);
    }
    @Test void intervalUsesExplicitHalfOpenBoundsAndRejectsInvalidDates(){
        var input=new AiReportCompareService.Operand("19","101","sum","103","2024-02-01","2024-03-01");
        var filters=AiReportCompareService.dateFilters(input);
        assertEquals("ge",filters.getFirst().operator());assertEquals("2024-02-01",filters.getFirst().value());
        assertEquals("lt",filters.getLast().operator());assertEquals("2024-03-01",filters.getLast().value());
        assertThrows(AiErrors.Failure.class,()->AiReportCompareService.dateFilters(
                new AiReportCompareService.Operand("19","101","sum","103","2026-02-29","2026-03-01")));
        assertThrows(AiErrors.Failure.class,()->AiReportCompareService.dateFilters(
                new AiReportCompareService.Operand("19","101","sum","103","2026-01-01","2026-01-01")));
    }
    @Test void admissionIsBoundedAndPermitCannotReleaseAnotherRequest(){
        var admission=new AiReportQueryAdmission();
        var first=admission.acquire(OWNER);
        assertThrows(AiErrors.Failure.class,()->admission.acquire(new AiAccess.Identity(1L,2L,null,null,"other-session")));
        first.close();
        try(var next=admission.acquire(OWNER)){
            first.close();
            assertThrows(AiErrors.Failure.class,()->admission.acquire(OWNER));
            try(var b=admission.acquire(new AiAccess.Identity(2L,2L,null,null));
                var c=admission.acquire(new AiAccess.Identity(3L,2L,null,null));
                var d=admission.acquire(new AiAccess.Identity(4L,2L,null,null))){
                assertThrows(AiErrors.Failure.class,()->admission.acquire(new AiAccess.Identity(5L,2L,null,null)));
            }
        }
        assertDoesNotThrow(()->admission.acquire(OWNER).close());
    }
    @Test void comparisonPreauthorizesBothDatasetsAndDoesNotReturnPartialResult() throws Exception {
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(OWNER);
        var runtime=mock(AiRuntimeManage.class);when(runtime.usageRevision(OWNER)).thenReturn("1:1");
        var reports=mock(AiReportCreateScene.class);
        var fields=mock(DatasetTableFieldManage.class);
        when(fields.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,19,false)));
        when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false)));
        var guard=mock(QueryPolicyGuard.class);
        var snapshot=new QueryPolicyGuard.Snapshot(1,null,null);
        when(guard.capture()).thenReturn(snapshot);
        var previews=mock(AiReportPreviewService.class);
        when(previews.query(any())).thenAnswer(invocation->{
            ChartViewDTO chart=invocation.getArgument(0);
            return indicator(chart,chart.getTableId()==19L?"120":"100");
        });
        var admission=new AiReportQueryAdmission();
        var service=new AiReportCompareService(access,runtime,reports,fields,guard,previews,admission);
        var ids=new AtomicLong(1000);
        try(var mockIds=mockStatic(IDUtils.class)){
            mockIds.when(IDUtils::snowID).thenAnswer(invocation->ids.incrementAndGet());
            doThrow(AiErrors.error("forbidden")).when(reports).requireDataset(20L);
            assertThrows(AiErrors.Failure.class,()->service.compare(request()));
            verifyNoInteractions(previews);
            doNothing().when(reports).requireDataset(20L);
            when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,true)));
            assertThrows(IllegalArgumentException.class,()->service.compare(request()));
            verifyNoInteractions(previews);
            when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false)));
            doNothing().doThrow(AiErrors.error("scope_changed")).when(guard).requireCurrentScoped(eq(snapshot),anyCollection());
            assertThrows(AiErrors.Failure.class,()->service.compare(request()));
            verify(previews,times(1)).query(any());
            doNothing().when(guard).requireCurrentScoped(eq(snapshot),anyCollection());
            var result=service.compare(request());
            assertEquals("120",result.current().value());assertEquals("100",result.baseline().value());
            assertEquals(new AiReportNumbers.Comparison("20","1.2","20"),result.comparison());
            var plain=new AiReportCompareService.Request(request().current(),request().baseline(),false,request().appearance());
            assertNull(service.compare(plain).comparison());
        }
    }
    @Test void completeGroupedResultsAlignExactKeysAndNeverTreatMissingAsZero(){
        var a=new TreeMap<String,String>();a.put("A","120.01");a.put("B",null);a.put("C","5");a.put("Z","3");
        var b=new TreeMap<String,String>();b.put("A","100");b.put("B","2");b.put("D","9");b.put("Z","0");
        var rows=AiReportCompareService.align(a,b,"difference");
        assertEquals(List.of("A","B","C","D","Z"),rows.stream().map(AiReportCompareService.GroupRow::key).toList());
        assertEquals("20.01",rows.getFirst().calculated());
        assertNull(rows.get(1).calculated());assertTrue(rows.get(1).currentPresent());
        assertFalse(rows.get(2).baselinePresent());assertNull(rows.get(2).calculated());
        assertFalse(rows.get(3).currentPresent());assertNull(rows.get(3).calculated());
        assertEquals("220.01",AiReportCompareService.align(a,b,"sum").getFirst().calculated());
        assertEquals("12001",AiReportCompareService.align(a,b,"product").getFirst().calculated());
        assertEquals("1.2001",AiReportCompareService.align(a,b,"ratio").getFirst().calculated());
        assertNull(AiReportCompareService.align(a,b,"ratio").getLast().calculated());
        assertEquals("20.01",AiReportCompareService.align(a,b,"percent").getFirst().calculated());
        assertNull(AiReportCompareService.align(Map.of("a","10"),Map.of("a","-2"),"percent").getFirst().calculated());
        assertThrows(AiErrors.Failure.class,()->AiReportCompareService.align(a,b,"SQL"));
    }
    private static AiReportPreviewService.Preview grouped(String key,String field,List<List<String>> rows,boolean limited){
        return new AiReportPreviewService.Preview("Grouped","bar",List.of(
                new AiReportPreviewService.Column(key,"group","none",false),
                new AiReportPreviewService.Column(field,"metric","sum",true)),rows,limited);
    }
    @Test void groupingRejectsPartialResultsDuplicateKeysMalformedValuesAndForeignColumns(){
        var operand=operand("19","101");
        var rows=List.of(List.of("1.0","10"),List.of("2","20"));
        assertEquals(Map.of("1","10","2","20"),AiReportCompareService.groups(operand,"103",3,grouped("103","101",rows,false)));
        assertEquals(Map.of("1.0","10","2","20"),AiReportCompareService.groups(operand,"103",0,grouped("103","101",rows,false)));
        for(var bad:List.of(
                grouped("103","101",rows,true),grouped("999","101",rows,false),
                grouped("103","999",rows,false),grouped("103","101",Collections.nCopies(50,List.of("A","1")),false),
                grouped("103","101",List.of(List.of("A","1"),List.of("A","2")),false),
                grouped("103","101",List.of(List.of("x".repeat(101),"1")),false),
                grouped("103","101",List.of(List.of("","1")),false),
                grouped("103","101",List.of(List.of("A","NaN")),false)))
            assertThrows(AiErrors.Failure.class,()->AiReportCompareService.groups(operand,"103",0,bad));
        assertThrows(AiErrors.Failure.class,()->AiReportCompareService.groups(operand,"103",3,
                grouped("103","101",List.of(List.of("1.0","1"),List.of("1","2")),false)));
    }
    private static DatasetTableFieldDTO groupField(long id,long dataset,int type,boolean masked){
        var f=field(id,dataset,masked);f.setGroupType("d");f.setDeType(type);return f;
    }
    @Test void groupedQueryPreauthorizesBothSchemasAndRechecksScopeBetweenQueries() throws Exception{
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(OWNER);
        var runtime=mock(AiRuntimeManage.class);when(runtime.usageRevision(OWNER)).thenReturn("1");
        var reports=mock(AiReportCreateScene.class);
        var metadata=mock(DatasetTableFieldManage.class);
        when(metadata.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,19,false),groupField(103,19,0,false)));
        when(metadata.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false),groupField(104,20,0,false)));
        var policy=mock(QueryPolicyGuard.class);
        var snapshot=new QueryPolicyGuard.Snapshot(1,null,null);
        when(policy.capture()).thenReturn(snapshot);
        var previews=mock(AiReportPreviewService.class);
        when(previews.query(any())).thenAnswer(call->{
            ChartViewDTO view=call.getArgument(0);
            assertEquals("bar",view.getType());
            assertEquals("dimension-asc",view.getXAxis().getFirst().getSort().equals("asc")?"dimension-asc":"other");
            return grouped(view.getXAxis().getFirst().getId().toString(),view.getYAxis().getFirst().getId().toString(),
                    List.of(List.of("East",view.getTableId()==19L?"120":"100")),false);
        });
        var service=new AiReportCompareService(access,runtime,reports,metadata,policy,previews,new AiReportQueryAdmission());
        var input=new AiReportCompareService.GroupRequest(operand("19","101"),operand("20","102"),"103","104",true,"ratio",request().appearance());
        var ids=new AtomicLong(1000);
        try(var idMock=mockStatic(IDUtils.class)){
            idMock.when(IDUtils::snowID).thenAnswer(call->ids.incrementAndGet());
            var denied=new AiReportCompareService.GroupRequest(input.current(),input.baseline(),"103","104",false,"ratio",input.appearance());
            assertThrows(AiErrors.Failure.class,()->service.group(denied));
            when(metadata.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false),groupField(104,20,0,true)));
            assertThrows(AiErrors.Failure.class,()->service.group(input));
            when(metadata.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false),groupField(104,20,2,false)));
            assertThrows(AiErrors.Failure.class,()->service.group(input));
            verifyNoInteractions(previews);
            when(metadata.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false),groupField(104,20,0,false)));
            doNothing().doThrow(AiErrors.error("scope_changed")).when(policy).requireCurrentScoped(eq(snapshot),anyCollection());
            assertThrows(AiErrors.Failure.class,()->service.group(input));
            verify(previews,times(1)).query(any());
            doNothing().when(policy).requireCurrentScoped(eq(snapshot),anyCollection());
            var result=service.group(input);
            assertEquals(List.of(new AiReportCompareService.GroupRow("East",true,true,"120","100","1.2")),result.rows());
            verify(previews,times(3)).query(any());
        }
    }
    @Test void combinationAuthorizesEveryOperandBeforeQueryAndRechecksAfterEachQuery() throws Exception{
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(OWNER);
        var runtime=mock(AiRuntimeManage.class);when(runtime.usageRevision(OWNER)).thenReturn("1");
        var reports=mock(AiReportCreateScene.class);
        var metadata=mock(DatasetTableFieldManage.class);
        for(long id=19L;id<=22L;id++)when(metadata.listFieldsWithPermissions(id))
                .thenReturn(List.of(field(100+id,id,false),groupField(200+id,id,0,false)));
        var policy=mock(QueryPolicyGuard.class);
        var snapshot=new QueryPolicyGuard.Snapshot(1,null,null);
        when(policy.capture()).thenReturn(snapshot);
        var previews=mock(AiReportPreviewService.class);
        when(previews.query(any())).thenAnswer(call->{
            ChartViewDTO view=call.getArgument(0);
            String value=switch(view.getTableId().intValue()){case 19->"100";case 20->"40";case 21->"200";default->"2";};
            if("indicator".equals(view.getType()))return indicator(view,value);
            return grouped(view.getXAxis().getFirst().getId().toString(),view.getYAxis().getFirst().getId().toString(),
                    List.of(List.of("East",value)),false);
        });
        var service=new AiReportCompareService(access,runtime,reports,metadata,policy,previews,new AiReportQueryAdmission());
        var operands=new ArrayList<AiReportCompareService.CombinationOperand>();
        for(long id=19;id<=22;id++)operands.add(new AiReportCompareService.CombinationOperand(
                operand(Long.toString(id),Long.toString(100+id)),Long.toString(200+id)));
        var input=new AiReportCompareService.CombinationRequest(List.copyOf(operands),true,true,"(A-B)/C*D",request().appearance());
        var ids=new AtomicLong(1000);
        try(var idMock=mockStatic(IDUtils.class)){
            idMock.when(IDUtils::snowID).thenAnswer(call->ids.incrementAndGet());
            doThrow(AiErrors.error("forbidden")).when(reports).requireDataset(22L);
            assertThrows(AiErrors.Failure.class,()->service.combine(input));
            verifyNoInteractions(previews);
            doNothing().when(reports).requireDataset(22L);
            when(metadata.listFieldsWithPermissions(21L)).thenReturn(List.of(field(121,21,true),groupField(221,21,0,false)));
            assertThrows(IllegalArgumentException.class,()->service.combine(input));
            verifyNoInteractions(previews);
            when(metadata.listFieldsWithPermissions(21L)).thenReturn(List.of(field(121,21,false),groupField(221,21,0,false)));
            var malformed=new AiReportCompareService.CombinationRequest(input.operands(),true,true,"A+B",input.appearance());
            assertThrows(AiErrors.Failure.class,()->service.combine(malformed));
            verifyNoInteractions(previews);
            doNothing().doNothing().doThrow(AiErrors.error("scope_changed")).when(policy).requireCurrentScoped(eq(snapshot),anyCollection());
            assertThrows(AiErrors.Failure.class,()->service.combine(input));
            verify(previews,times(2)).query(any());
            doNothing().when(policy).requireCurrentScoped(eq(snapshot),anyCollection());
            var result=service.combine(input);
            assertEquals(1,result.rows().size());
            assertEquals("East",result.rows().getFirst().key());
            assertEquals("0.6",result.rows().getFirst().calculated());
            assertEquals(4,result.rows().getFirst().values().size());
            var scalarOperands=input.operands().stream().map(item->new AiReportCompareService.CombinationOperand(item.operand(),null)).toList();
            var scalar=service.combine(new AiReportCompareService.CombinationRequest(scalarOperands,false,true,input.formula(),input.appearance()));
            assertNull(scalar.rows().getFirst().key());assertEquals("0.6",scalar.rows().getFirst().calculated());
            verify(previews,times(10)).query(any());
        }
    }
    @Test void savedGroupFilterIsMappedToEachAuthorizedKeyAndRejectsWidenedResults() throws Exception{
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(OWNER);
        var runtime=mock(AiRuntimeManage.class);when(runtime.usageRevision(OWNER)).thenReturn("1");
        var reports=mock(AiReportCreateScene.class);
        var fields=mock(DatasetTableFieldManage.class);
        when(fields.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,19,false),groupField(201,19,0,false)));
        when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false),groupField(202,20,0,false)));
        var guard=mock(QueryPolicyGuard.class);when(guard.capture()).thenReturn(new QueryPolicyGuard.Snapshot(1,null,null));
        var previews=mock(AiReportPreviewService.class);
        var input=new AiReportCompareService.CombinationRequest(List.of(
                new AiReportCompareService.CombinationOperand(operand("19","101"),"201"),
                new AiReportCompareService.CombinationOperand(operand("20","102"),"202")),true,true,"A-B",request().appearance());
        when(previews.query(any())).thenAnswer(call->{
            ChartViewDTO view=call.getArgument(0);
            assertNotNull(view.getCustomFilter());
            return grouped(view.getXAxis().getFirst().getId().toString(),view.getYAxis().getFirst().getId().toString(),
                    List.of(List.of("East",view.getTableId()==19L?"120":"100")),false);
        });
        var service=new AiReportCompareService(access,runtime,reports,fields,guard,previews,new AiReportQueryAdmission());
        var ids=new AtomicLong(1000);
        try(var mockIds=mockStatic(IDUtils.class)){
            mockIds.when(IDUtils::snowID).thenAnswer(call->ids.incrementAndGet());
            assertThrows(IllegalArgumentException.class,()->service.combine(input,"East' OR 1=1"));
            verifyNoInteractions(previews);
            assertEquals("20",service.combine(input,"East").rows().getFirst().calculated());
            verify(previews,times(2)).query(any());
            doAnswer(call->{
                ChartViewDTO view=call.getArgument(0);
                return grouped(view.getXAxis().getFirst().getId().toString(),view.getYAxis().getFirst().getId().toString(),
                        List.of(List.of("east","120")),false);
            }).when(previews).query(any());
            assertThrows(AiErrors.Failure.class,()->service.combine(input,"East"));
            verify(previews,times(3)).query(any());
        }
    }
    @Test void drillOnlyQueriesChosenPhysicalOperandAndExactSavedGroup() throws Exception{
        var access=mock(AiAccess.class);when(access.capture()).thenReturn(OWNER);
        var runtime=mock(AiRuntimeManage.class);when(runtime.usageRevision(OWNER)).thenReturn("1");
        var reports=mock(AiReportCreateScene.class);var fields=mock(DatasetTableFieldManage.class);
        when(fields.listFieldsWithPermissions(19L)).thenReturn(List.of(field(101,19,false),groupField(201,19,0,false)));
        when(fields.listFieldsWithPermissions(20L)).thenReturn(List.of(field(102,20,false),groupField(202,20,0,false)));
        var guard=mock(QueryPolicyGuard.class);when(guard.capture()).thenReturn(new QueryPolicyGuard.Snapshot(1,null,null));
        var previews=mock(AiReportPreviewService.class);
        var input=new AiReportCompareService.CombinationRequest(List.of(
                new AiReportCompareService.CombinationOperand(operand("19","101"),"201"),
                new AiReportCompareService.CombinationOperand(operand("20","102"),"202")),true,true,"A-B",request().appearance());
        when(previews.query(any())).thenAnswer(call->{
            ChartViewDTO view=call.getArgument(0);
            assertEquals(20L,view.getTableId());assertEquals("table-info",view.getType());
            assertEquals(List.of(202L,102L),view.getXAxis().stream().map(f->f.getId()).toList());
            return new AiReportPreviewService.Preview("detail","table-info",
                    List.of(new AiReportPreviewService.Column("202","key","none",false),
                            new AiReportPreviewService.Column("102","metric","none",false)),
                    List.of(List.of("East","123.01")),false);
        });
        var service=new AiReportCompareService(access,runtime,reports,fields,guard,previews,new AiReportQueryAdmission());
        var ids=new AtomicLong(1000);
        try(var mockIds=mockStatic(IDUtils.class)){
            mockIds.when(IDUtils::snowID).thenAnswer(call->ids.incrementAndGet());
            doThrow(AiErrors.error("forbidden")).when(reports).requireDataset(19L);
            assertThrows(AiErrors.Failure.class,()->service.drill(input,"East",1));
            verifyNoInteractions(previews);
            doNothing().when(reports).requireDataset(19L);
            assertEquals("123.01",service.drill(input,"East",1).rows().getFirst().getLast());
            verify(previews,times(1)).query(any());
            doReturn(new AiReportPreviewService.Preview("detail","table-info",
                    List.of(new AiReportPreviewService.Column("202","key","none",false),
                            new AiReportPreviewService.Column("102","metric","none",false)),
                    List.of(List.of("east","100")),false)).when(previews).query(any());
            assertThrows(AiErrors.Failure.class,()->service.drill(input,"East",1));
        }
    }
}
