package io.dataease.ai.scene.report;

import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AiReportQueryBoundaryTest extends MessageSourceTestSupport {
    private ChartViewFieldDTO field(long id,String alias,boolean metric) {
        var field=new ChartViewFieldDTO();
        field.setId(id);field.setName(alias);field.setDataeaseName(alias);
        field.setGroupType(metric?"q":"d");field.setSummary(metric?"sum":null);
        return field;
    }
    private ChartViewDTO response(List<ChartViewFieldDTO> fields,List<?> rows) {
        var view=new ChartViewDTO();
        view.setData(new HashMap<>(Map.of("fields",fields,"tableRow",rows,"sql","must not be delivered")));
        return view;
    }
    @Test void projectsOnlyAuthorizedCellsAndPreservesDecimalPrecision() {
        var region=field(10,"region",false);var sales=field(11,"sales",true);
        var result=response(List.of(region,sales),List.of(Map.of("region","East","sales",new BigDecimal("123456789012345.6700"),"hidden","secret")));
        var preview=AiReportPreviewService.project("Sales","bar",List.of(region,sales),result);
        assertEquals(List.of(List.of("East","123456789012345.67")),preview.rows());
        assertFalse(preview.toString().contains("secret"));
        assertFalse(preview.toString().contains("must not be delivered"));
        assertTrue(preview.columns().get(1).metric());
        assertFalse(preview.limitReached());
    }
    @Test void rejectsChangedFieldAndMaskedResult() {
        var expected=field(10,"sales",true);var replaced=field(11,"sales",true);
        assertEquals("scope_changed",assertThrows(AiErrors.Failure.class,()->AiReportPreviewService.project(
                "Sales","indicator",List.of(expected),response(List.of(replaced),List.of(Map.of("sales",3))))).safeCode());
        var masked=field(10,"sales",true);masked.setDesensitized(true);
        assertThrows(AiErrors.Failure.class,()->AiReportPreviewService.project("Sales","indicator",List.of(expected),
                response(List.of(masked),List.of(Map.of("sales",3)))));
    }
    @Test void rejectsOversizedAndMalformedRows() {
        var expected=field(10,"sales",true);
        for(var rows:List.of(Collections.nCopies(51,Map.of("sales",1)),List.of(Map.of("sales",List.of(1))),List.of(Map.of("other",1)))) {
            assertThrows(AiErrors.Failure.class,()->AiReportPreviewService.project("Sales","indicator",List.of(expected),response(List.of(expected),rows)));
        }
    }
    @Test void capsAnalysisEvidenceAndBindsOneUseToOwnerAndDataset() {
        var registry=new AiReportAnalysisRegistry();
        var owner=new AiAccess.Identity(1L,2L,null,null,"session-a");
        var other=new AiAccess.Identity(2L,2L,null,null,"session-b");
        var differentOrg=new AiAccess.Identity(1L,3L,null,null,"session-a");
        var preview=new AiReportPreviewService.Preview("Sales","bar",
                List.of(new AiReportPreviewService.Column("10","Region","",false),new AiReportPreviewService.Column("11","Sales","sum",true)),
                Collections.nCopies(25,List.of("East","4")),false);
        String id=registry.register(owner,"19","revision",preview);
        for(var foreign:List.of(other,differentOrg,new AiAccess.Identity(1L,2L,null,null,"session-c"))) {
            assertThrows(AiErrors.Failure.class,()->registry.claim(id,foreign,"19"));
        }
        assertThrows(AiErrors.Failure.class,()->registry.claim(id,owner,"20"));
        var evidence=registry.claim(id,owner,"19").evidence();
        assertEquals(20,evidence.rows().size());assertTrue(evidence.limitReached());
        assertThrows(AiErrors.Failure.class,()->registry.claim(id,owner,"19"));
    }
    @Test void refusesRawTableEvidence() {
        var preview=new AiReportPreviewService.Preview("Details","table-info",
                List.of(new AiReportPreviewService.Column("10","Sales","",false)),List.of(List.of("4")),false);
        assertThrows(AiErrors.Failure.class,()->AiReportAnalysisRegistry.aggregate(preview));
    }
    @Test void periodEvidenceLabelsGrowthAsFractionInsteadOfRawAggregate(){
        var date=field(10,"month",false);var metric=field(11,"sales",true);
        var compare=new io.dataease.extensions.view.dto.ChartFieldCompareDTO();
        compare.setField(10L);compare.setType("year_yoy");compare.setResultData("percent");
        metric.setCompareCalc(compare);
        var preview=AiReportPreviewService.project("同比","line",List.of(date,metric),
                response(List.of(date,metric),List.of(Map.of("month","2026-01","sales","0.125"))));
        assertEquals("sum / year_yoy / percent (fraction)",preview.columns().get(1).aggregation());
        assertEquals("0.125",preview.rows().getFirst().getLast());
    }
    @Test void indicatorPeriodProjectionAcceptsOnlyTheExpectedAuthorizedDateAndSingleRow() throws Exception {
        var chartApi=org.mockito.Mockito.mock(io.dataease.api.chart.ChartDataApi.class);
        var service=new AiReportPreviewService(null,chartApi,null,null,null);
        var view=new ChartViewDTO();view.setType("indicator");view.setTitle("同比");view.setTableId(19L);
        var date=field(10,"month",false);date.setDeType(1);date.setDatasetGroupId(19L);date.setExtField(0);
        var metric=field(11,"sales",true);metric.setExtField(0);
        var compare=new io.dataease.extensions.view.dto.ChartFieldCompareDTO();
        compare.setField(10L);compare.setType("year_yoy");compare.setResultData("percent");
        metric.setCompareCalc(compare);view.setXAxis(List.of());view.setYAxis(List.of(metric));
        var missing=new HashMap<String,Object>();missing.put("month","2026-02");missing.put("sales",null);
        org.mockito.Mockito.when(chartApi.getData(org.mockito.ArgumentMatchers.any())).thenReturn(
                response(List.of(date,metric),List.of(missing)));
        var preview=service.query(view);
        assertEquals("2026-02",preview.rows().getFirst().getFirst());
        assertNull(preview.rows().getFirst().getLast());
        assertEquals("sum / year_yoy / percent (fraction)",preview.columns().getLast().aggregation());
        date.setId(110L);
        assertThrows(AiErrors.Failure.class,()->service.query(view));
        date.setId(10L);date.setDesensitized(true);
        assertThrows(AiErrors.Failure.class,()->service.query(view));
        date.setDesensitized(false);date.setDatasetGroupId(20L);
        assertThrows(AiErrors.Failure.class,()->service.query(view));
        date.setDatasetGroupId(19L);
        org.mockito.Mockito.when(chartApi.getData(org.mockito.ArgumentMatchers.any())).thenReturn(
                response(List.of(date,metric),List.of(missing,Map.of("month","2026-03","sales","0.2"))));
        assertThrows(AiErrors.Failure.class,()->service.query(view));
    }
}
