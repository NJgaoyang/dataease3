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
}
