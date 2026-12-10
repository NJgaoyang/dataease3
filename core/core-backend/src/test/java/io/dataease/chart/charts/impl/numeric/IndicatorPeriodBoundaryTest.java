package io.dataease.chart.charts.impl.numeric;

import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.*;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class IndicatorPeriodBoundaryTest extends MessageSourceTestSupport {
    private static ChartViewFieldDTO field(long id,int type){
        var f=new ChartViewFieldDTO();f.setId(id);f.setDeType(type);f.setDataeaseName("f"+id);f.setDateStyle("y_M_d");
        f.setDatePattern("date_sub");f.setGroupType("d");return f;
    }
    private static ChartViewFieldDTO metric(long date){
        var f=field(100,3);f.setGroupType("q");f.setSummary("sum");
        var compare=new ChartFieldCompareDTO();compare.setField(date);compare.setType("year_yoy");compare.setResultData("percent");
        var custom=new ChartFieldCompareCustomDTO();custom.setTimeType("y_M");compare.setCustom(custom);
        f.setCompareCalc(compare);return f;
    }
    @Test void comparisonAxisUsesExactAuthorizedIdAndDoesNotMutateDatasetMetadata(){
        var date=field(20,1);var collision=field(120,1);
        var view=new ChartViewDTO();view.setYAxis(List.of(metric(20)));
        var handler=new IndicatorHandler();var format=handler.formatAxis(view);
        format.getContext().put("allFields",List.of(collision,date));
        format.getContext().put("filterableFieldIds",Set.of(20L));
        handler.setIndicatorHandlerXAxis(format,new CustomFilterResult(List.of(),format.getContext()));
        var axis=format.getAxisMap().get(ChartAxis.xAxis).getFirst();
        assertEquals(20L,axis.getId());assertEquals("y_M",axis.getDateStyle());assertEquals("desc",axis.getSort());
        assertEquals("y_M_d",date.getDateStyle());assertNotSame(date,axis);
        assertEquals(1,format.getAxisMap().get(ChartAxis.xAxis).size());
    }
    @Test void missingMaskedNonDateOrSuffixOnlyFieldCannotEnterNativeSql(){
        var date=field(20,1);var collision=field(120,1);var metric=metric(20);
        assertThrows(DEException.class,()->IndicatorHandler.requireComparisonDate(List.of(metric),List.of(collision),Set.of(120L)));
        assertThrows(DEException.class,()->IndicatorHandler.requireComparisonDate(List.of(metric),List.of(date),Set.of()));
        assertThrows(DEException.class,()->IndicatorHandler.requireComparisonDate(List.of(metric),List.of(field(20,0)),Set.of(20L)));
        assertDoesNotThrow(()->IndicatorHandler.requireComparisonDate(List.of(metric),List.of(date),Set.of(20L)));
        metric.setCompareCalc(null);
        assertDoesNotThrow(()->IndicatorHandler.requireComparisonDate(List.of(metric),List.of(),Set.of()));
    }
}
